"""Per-account state of the native apps: playback positions, live watch time,
Twitch pins and alert switches.

Every function takes the account name first and only touches rows of that
account. The tables are created in ``database.init_db``.
"""

from __future__ import annotations

import threading
import time

from core import database

MAX_PROGRESS_PER_USER = 1000
MAX_PINS_PER_USER = 100
MAX_ALERTS_PER_USER = 500
LIVE_WATCH_RETENTION_DAYS = 60

_MINUTE = 60
_live_lock = threading.Lock()
# (username, channel) -> last minute written by this process.
_live_seen: dict[tuple[str, str], int] = {}


class LimitReached(Exception):
    """The account already stores the maximum number of entries."""


def save_progress(
    username: str,
    channel: str,
    filename: str,
    position_sec: float,
    duration_sec: float,
    done: bool,
    now: float | None = None,
) -> int:
    """Store a playback position and return its timestamp in whole seconds."""
    stamp = int(time.time() if now is None else now)
    with database.db_transaction() as conn:
        conn.execute(
            """
            INSERT INTO watch_progress
                (username, channel, filename, position_sec, duration_sec, done, updated_ts)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(username, channel, filename) DO UPDATE SET
                position_sec=excluded.position_sec,
                duration_sec=excluded.duration_sec,
                done=excluded.done,
                updated_ts=excluded.updated_ts
            """,
            (username, channel, filename, float(position_sec), float(duration_sec), int(bool(done)), stamp),
        )
        conn.execute(
            """
            DELETE FROM watch_progress WHERE username=? AND rowid NOT IN (
                SELECT rowid FROM watch_progress WHERE username=?
                ORDER BY updated_ts DESC, rowid DESC LIMIT ?
            )
            """,
            (username, username, MAX_PROGRESS_PER_USER),
        )
    return stamp


def rename_progress(channels, old_filename: str, new_filename: str) -> None:
    """Keep every account's position when a recording gets a new file name."""
    names = sorted({str(name or "").strip() for name in channels} - {""})
    if not names:
        return
    marks = ",".join("?" for _ in names)
    with database.db_transaction() as conn:
        # REPLACE: leftovers of an earlier file with the new name must not block the move.
        conn.execute(
            f"UPDATE OR REPLACE watch_progress SET filename=? WHERE filename=? AND channel IN ({marks})",
            (new_filename, old_filename, *names),
        )


def list_progress(username: str, channel: str | None = None, filename: str | None = None) -> list[dict]:
    """Stored positions, newest first; optionally only one channel and/or file."""
    query = (
        "SELECT channel, filename, position_sec, duration_sec, done, updated_ts "
        "FROM watch_progress WHERE username=?"
    )
    params: list[str] = [username]
    if channel is not None:
        query += " AND channel=?"
        params.append(channel)
    if filename is not None:
        query += " AND filename=?"
        params.append(filename)
    conn = database.get_db()
    try:
        rows = conn.execute(query + " ORDER BY updated_ts DESC, rowid DESC", params).fetchall()
    finally:
        conn.close()
    return [{**dict(row), "done": bool(row["done"])} for row in rows]


def record_live_minute(username: str, channel: str, now: float | None = None) -> bool:
    """Count the current minute as watched live. Returns False when already counted.

    Players call this every second or so; the in-memory check keeps it to one
    write per minute and process, the primary key makes the rest harmless.
    """
    if not username or not channel:
        return False
    minute = int((time.time() if now is None else now) // _MINUTE)
    key = (username.lower(), channel)
    with _live_lock:
        if _live_seen.get(key) == minute:
            return False
        if len(_live_seen) > 5000:
            _live_seen.clear()
        _live_seen[key] = minute
    with database.db_transaction() as conn:
        conn.execute(
            "INSERT OR IGNORE INTO live_watch_minutes(username, channel, minute) VALUES (?, ?, ?)",
            (username, channel, minute),
        )
        conn.execute(
            "DELETE FROM live_watch_minutes WHERE username=? AND minute < ?",
            (username, minute - LIVE_WATCH_RETENTION_DAYS * 24 * 60),
        )
    return True


def live_minutes(username: str) -> dict[str, list[int]]:
    """Watched minutes (Unix time // 60, ascending) per live channel."""
    conn = database.get_db()
    try:
        rows = conn.execute(
            "SELECT channel, minute FROM live_watch_minutes WHERE username=? ORDER BY channel, minute",
            (username,),
        ).fetchall()
    finally:
        conn.close()
    result: dict[str, list[int]] = {}
    for row in rows:
        result.setdefault(row["channel"], []).append(int(row["minute"]))
    return result


def watched_ranges(minutes: list[int], start_ts: float, duration_sec: float) -> list[list[float]]:
    """Map watched minutes to [from, to] positions within a recording, merged."""
    ranges: list[list[float]] = []
    for minute in minutes:
        begin = max(0.0, minute * _MINUTE - start_ts)
        end = min(float(duration_sec), (minute + 1) * _MINUTE - start_ts)
        if end <= begin:
            continue
        if ranges and begin <= ranges[-1][1]:
            ranges[-1][1] = max(ranges[-1][1], end)
        else:
            ranges.append([begin, end])
    return ranges


def list_pins(username: str) -> list[str]:
    conn = database.get_db()
    try:
        rows = conn.execute(
            "SELECT login FROM app_twitch_pins WHERE username=? ORDER BY added_ts, rowid", (username,)
        ).fetchall()
    finally:
        conn.close()
    return [row["login"] for row in rows]


def set_pin(username: str, login: str, pinned: bool) -> None:
    """Pin or unpin a Twitch channel; raises LimitReached for one pin too many."""
    with database.db_transaction() as conn:
        if not pinned:
            conn.execute("DELETE FROM app_twitch_pins WHERE username=? AND login=?", (username, login))
            return
        logins = {
            row["login"]
            for row in conn.execute("SELECT login FROM app_twitch_pins WHERE username=?", (username,))
        }
        if login in logins:
            return
        if len(logins) >= MAX_PINS_PER_USER:
            raise LimitReached
        conn.execute(
            "INSERT INTO app_twitch_pins(username, login, added_ts) VALUES (?, ?, ?)",
            (username, login, time.time()),
        )


def list_alerts(username: str) -> dict[str, bool]:
    conn = database.get_db()
    try:
        rows = conn.execute(
            "SELECT login, enabled FROM app_twitch_alerts WHERE username=? ORDER BY login", (username,)
        ).fetchall()
    finally:
        conn.close()
    return {row["login"]: bool(row["enabled"]) for row in rows}


def set_alert(username: str, login: str, enabled: bool) -> None:
    """Store an alert switch; raises LimitReached when the account has too many."""
    with database.db_transaction() as conn:
        cur = conn.execute(
            "UPDATE app_twitch_alerts SET enabled=? WHERE username=? AND login=?",
            (int(bool(enabled)), username, login),
        )
        if cur.rowcount:
            return
        count = conn.execute(
            "SELECT COUNT(*) AS n FROM app_twitch_alerts WHERE username=?", (username,)
        ).fetchone()["n"]
        if count >= MAX_ALERTS_PER_USER:
            raise LimitReached
        conn.execute(
            "INSERT INTO app_twitch_alerts(username, login, enabled) VALUES (?, ?, ?)",
            (username, login, int(bool(enabled))),
        )
