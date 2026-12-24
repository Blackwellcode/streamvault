#!/usr/bin/env python3
"""Live-watch diagnostics shared by CLI, health audit, and admin API.

Never includes tokens, cookies, or env secrets.
"""

from __future__ import annotations

import json
import logging
import math
import os
import re
import subprocess
import time
from pathlib import Path
from typing import Any

from core import config

logger = logging.getLogger(__name__)

LIVE_HLS_TTL_SEC = int(os.environ.get("LIVE_HLS_TTL_SEC", "24"))
LIVE_WATCH_DEMAND_SEC = int(os.environ.get("LIVE_WATCH_DEMAND_SEC", "120"))
LIVE_STALL_RESTART_SEC = int(os.environ.get("LIVE_STALL_RESTART_SEC", "12"))
CLIENT_DEBUG_PATH = Path(config.META_DIR) / "live_watch_client.jsonl"
CLIENT_DEBUG_KEEP = 500
CLIENT_DEBUG_MAX_BYTES = 1024 * 1024
CLIENT_DEBUG_MAX_WAITED_SEC = 86400.0
CLIENT_DEBUG_MAX_RECONNECTS = 100000.0


def _age(path: str | Path, now: float | None = None) -> float | None:
    now = time.time() if now is None else now
    try:
        return round(now - os.path.getmtime(path), 2)
    except OSError:
        return None


def _tail_text(path: str | Path, max_lines: int = 40, max_bytes: int = 12000) -> str:
    try:
        data = Path(path).read_bytes()[-max_bytes:]
    except OSError:
        return ""
    text = data.decode("utf-8", errors="replace")
    lines = text.splitlines()
    return "\n".join(lines[-max_lines:])


def _scan_log_issues(text: str) -> list[str]:
    if not text:
        return []
    patterns = (
        r"(?i)error",
        r"(?i)failed",
        r"(?i)unable",
        r"(?i)403",
        r"(?i)404",
        r"(?i)429",
        r"(?i)offline",
        r"(?i)no playable streams",
        r"(?i)broken pipe",
        r"(?i)connection reset",
        r"(?i)Invalid data",
        r"(?i)Non-monotonous",
    )
    hits = []
    for line in text.splitlines():
        if any(re.search(p, line) for p in patterns):
            hits.append(line.strip()[:240])
    return hits[-12:]


def list_candidate_channels(extra: list[str] | None = None) -> list[str]:
    found: set[str] = set()
    live_root = Path(config.LIVE_HLS_ROOT)
    if live_root.is_dir():
        for child in live_root.iterdir():
            if child.is_dir() and not child.name.startswith("."):
                found.add(child.name.lower())
    demand_dir = Path(config.META_DIR) / "live_watch_demand"
    if demand_dir.is_dir():
        for child in demand_dir.glob("*.ts"):
            found.add(child.stem.lower())
    try:
        from core import database

        for conf in database.list_channel_configs(mode="record") or []:
            name = str(conf.get("name") or "").strip().lower()
            if name:
                found.add(name)
            if int(conf.get("live") or 0) == 1 and name:
                found.add(name)
    except database.DB_ACCESS_ERRORS as exc:
        logger.warning("live diag: channel configs unavailable: %s", exc)
    for name in extra or []:
        if name:
            found.add(str(name).strip().lower())
    return sorted(found)


def streamlink_counts() -> dict[str, int]:
    counts: dict[str, int] = {}
    try:
        out = subprocess.check_output(["ps", "aux"], text=True, timeout=8)
    except Exception:
        return counts
    for line in out.splitlines():
        if "streamlink" not in line or "twitch.tv/" not in line:
            continue
        for part in line.split():
            if "twitch.tv/" in part:
                ch = part.rstrip("/").split("/")[-1].lower()
                counts[ch] = counts.get(ch, 0) + 1
    return counts


def ffmpeg_hls_pids() -> dict[str, int]:
    """channel -> ffmpeg pid writing live HLS index."""
    found: dict[str, int] = {}
    try:
        out = subprocess.check_output(["ps", "aux"], text=True, timeout=8)
    except Exception:
        return found
    hls_root = str(config.LIVE_HLS_ROOT).rstrip("/")
    pattern = re.compile(re.escape(hls_root) + r"/([^/\s]+)/(?:stream|index)\.m3u8")
    for line in out.splitlines():
        if "ffmpeg" not in line or hls_root not in line:
            continue
        m = pattern.search(line)
        if not m:
            continue
        parts = line.split()
        try:
            pid = int(parts[1])
        except (IndexError, ValueError):
            continue
        found[m.group(1).lower()] = pid
    return found


def diagnose_channel(channel: str, *, logs: int = 30, helix: dict | None = None) -> dict[str, Any]:
    channel = str(channel or "").strip().lower()
    now = time.time()
    live_dir = Path(config.LIVE_HLS_ROOT) / channel
    # The livebot writes stream.m3u8; index.m3u8 is only a link to it.
    playlist = next((p for p in (live_dir / "stream.m3u8", live_dir / "index.m3u8") if p.is_file()),
                    live_dir / "stream.m3u8")
    heartbeat = live_dir / ".heartbeat"
    demand = Path(config.META_DIR) / "live_watch_demand" / f"{channel}.ts"
    ffmpeg_log = live_dir / "ffmpeg.log"
    streamlink_log = live_dir / "streamlink.log"

    segs = []
    newest_seg_age = None
    seg_bytes = []
    if live_dir.is_dir():
        for name in sorted(live_dir.glob("seg_*.ts")):
            try:
                st = name.stat()
            except OSError:
                continue
            segs.append(name.name)
            seg_bytes.append(st.st_size)
            age = now - st.st_mtime
            if newest_seg_age is None or age < newest_seg_age:
                newest_seg_age = age

    playlist_age = _age(playlist, now) if playlist.is_file() else None
    fresh = False
    if playlist_age is not None and playlist_age <= LIVE_HLS_TTL_SEC or newest_seg_age is not None and newest_seg_age <= LIVE_HLS_TTL_SEC:
        fresh = True

    db_live = None
    db_record = None
    try:
        from core import database

        conf = database.get_channel_config(channel) or {}
        if conf:
            db_live = int(conf.get("live") or 0)
            db_record = int(conf.get("record") or 0)
    except database.DB_ACCESS_ERRORS as exc:
        logger.warning("live diag %s: channel config unavailable: %s", channel, exc)

    helix_info = (helix or {}).get(channel) if helix is not None else None
    if helix_info is None:
        try:
            from core import twitch_api

            helix_info = twitch_api.get_stream(channel, monitored=True)
        except Exception as exc:
            helix_info = {"error": str(exc)[:200]}

    hb_age = _age(heartbeat, now) if heartbeat.is_file() else None
    demand_age = _age(demand, now) if demand.is_file() else None
    has_demand = any(
        age is not None and age <= LIVE_WATCH_DEMAND_SEC for age in (hb_age, demand_age)
    )

    sl_counts = streamlink_counts()
    ff_pids = ffmpeg_hls_pids()
    ff_tail = _tail_text(ffmpeg_log, max_lines=logs)
    sl_tail = _tail_text(streamlink_log, max_lines=max(8, logs // 2))

    issues = []
    if has_demand and not fresh:
        issues.append("demand_without_fresh_hls")
    if helix_info and helix_info.get("is_live") and has_demand and not fresh:
        issues.append("helix_live_and_demand_but_hls_stale")
    if playlist_age is not None and playlist_age > LIVE_STALL_RESTART_SEC:
        issues.append("playlist_older_than_stall_window")
    if sl_counts.get(channel, 0) >= 2:
        issues.append("dual_streamlink_ingest")
    if has_demand and channel not in ff_pids and not fresh:
        issues.append("no_ffmpeg_hls_worker")
    if db_live == 1 and not has_demand and not fresh:
        issues.append("sticky_live_flag_without_demand")

    avg_seg = round(sum(seg_bytes) / len(seg_bytes)) if seg_bytes else None
    return {
        "channel": channel,
        "fresh": fresh,
        "issues": issues,
        "paths": {
            "live_dir": str(live_dir),
            "playlist": str(playlist) if playlist.is_file() else None,
            "heartbeat": str(heartbeat) if heartbeat.is_file() else None,
            "demand": str(demand) if demand.is_file() else None,
        },
        "ages_sec": {
            "playlist": playlist_age,
            "newest_seg": round(newest_seg_age, 2) if newest_seg_age is not None else None,
            "heartbeat": hb_age,
            "demand": demand_age,
        },
        "segments": {
            "count": len(segs),
            "newest": segs[-1] if segs else None,
            "avg_bytes": avg_seg,
            "approx_kbps": round((avg_seg or 0) * 8 / max(int(os.environ.get("LIVE_HLS_TIME", "2")), 1) / 1000, 1)
            if avg_seg
            else None,
        },
        "db": {"live": db_live, "record": db_record},
        "demand_active": has_demand,
        "helix": {
            "is_live": bool((helix_info or {}).get("is_live")),
            "title": ((helix_info or {}).get("title") or "")[:120],
            "viewer_count": (helix_info or {}).get("viewer_count"),
            "error": (helix_info or {}).get("error"),
        },
        "procs": {
            "streamlink": sl_counts.get(channel, 0),
            "ffmpeg_hls_pid": ff_pids.get(channel),
        },
        "logs": {
            "ffmpeg_issues": _scan_log_issues(ff_tail),
            "streamlink_issues": _scan_log_issues(sl_tail),
            "ffmpeg_tail": ff_tail[-2000:],
            "streamlink_tail": sl_tail[-1200:],
        },
        "thresholds": {
            "LIVE_HLS_TTL_SEC": LIVE_HLS_TTL_SEC,
            "LIVE_WATCH_DEMAND_SEC": LIVE_WATCH_DEMAND_SEC,
            "LIVE_STALL_RESTART_SEC": LIVE_STALL_RESTART_SEC,
        },
    }


def collect_report(
    channels: list[str] | None = None,
    *,
    logs: int = 24,
    include_supervisor: bool = True,
) -> dict[str, Any]:
    now = time.time()
    selected = list_candidate_channels(channels)
    if channels:
        wanted = {str(c).strip().lower() for c in channels if c}
        selected = [c for c in selected if c in wanted] or sorted(wanted)

    helix_batch = {}
    try:
        from core import twitch_api

        helix_batch = twitch_api.get_streams_by_logins(selected, monitored=True) if selected else {}
    except Exception as exc:
        helix_batch = {"_error": str(exc)[:200]}

    channel_reports = []
    for ch in selected:
        hx = helix_batch if "_error" not in helix_batch else None
        channel_reports.append(diagnose_channel(ch, logs=logs, helix=hx if isinstance(hx, dict) else None))

    supervisor = []
    if include_supervisor:
        try:
            out = subprocess.check_output(["supervisorctl", "status"], text=True, timeout=10)
            for line in out.splitlines():
                if "livebot" in line or "webui" in line or "recorder" in line or "healthmon" in line:
                    supervisor.append(line.strip())
        except Exception as exc:
            supervisor.append(f"supervisorctl failed: {exc}")

    issue_count = sum(len(c.get("issues") or []) for c in channel_reports)
    fresh_count = sum(1 for c in channel_reports if c.get("fresh"))
    demand_count = sum(1 for c in channel_reports if c.get("demand_active"))

    return {
        "ts": time.strftime("%Y-%m-%dT%H:%M:%S"),
        "epoch": int(now),
        "summary": {
            "channels": len(channel_reports),
            "fresh_hls": fresh_count,
            "active_demand": demand_count,
            "issue_flags": issue_count,
            "dual_ingest": [
                c["channel"] for c in channel_reports if "dual_streamlink_ingest" in (c.get("issues") or [])
            ],
        },
        "supervisor": supervisor,
        "streamlink_procs": streamlink_counts(),
        "channels": channel_reports,
        "client_debug_tail": read_client_debug_tail(12),
    }


def _clean_text(value: Any, limit: int) -> str:
    """Printable text of at most `limit` characters.

    Control characters, line separators and bidi marks become spaces, so a
    client cannot forge lines or send terminal escapes to whoever reads the log.
    """
    return "".join(ch if ch.isprintable() else " " for ch in str(value or "")[:limit])


def _bounded_number(value: Any, upper: float, field: str) -> float | None:
    """`value` as a finite number within 0..upper; None if it is not a number."""
    if value is None:
        return None
    try:
        if isinstance(value, bool) or not isinstance(value, (int, float, str)):
            raise TypeError(type(value).__name__)
        number = float(value)
    except (TypeError, ValueError, OverflowError) as exc:
        # Only the error class: the message would quote the client's value.
        logger.warning("client debug: %s is not a number (%s)", field, type(exc).__name__)
        return None
    if not math.isfinite(number):
        logger.warning("client debug: %s is not finite", field)
        return None
    return min(max(number, 0.0), upper)


def _client_debug_lines() -> list[str]:
    """Lines of the newest CLIENT_DEBUG_MAX_BYTES of the log, oldest first."""
    with open(CLIENT_DEBUG_PATH, "rb") as handle:
        start = max(0, handle.seek(0, 2) - CLIENT_DEBUG_MAX_BYTES)
        handle.seek(start)
        data = handle.read(CLIENT_DEBUG_MAX_BYTES)
    if start:
        # The cut usually falls inside a line: drop the fragment.
        data = data.partition(b"\n")[2]
    # Not splitlines(): it also splits at U+2028, U+0085 and others inside a record.
    lines = data.decode("utf-8", errors="replace").split("\n")
    return [line.rstrip("\r") for line in lines if line.strip()]


def append_client_debug(event: dict[str, Any]) -> None:
    """Append a sanitized client debug event (proxy player telemetry)."""
    waited = _bounded_number(event.get("waited_sec"), CLIENT_DEBUG_MAX_WAITED_SEC, "waited_sec")
    attempt = _bounded_number(
        event.get("reconnect_attempt"), CLIENT_DEBUG_MAX_RECONNECTS, "reconnect_attempt"
    )
    Path(config.META_DIR).mkdir(parents=True, exist_ok=True)
    payload = {
        "ts": time.strftime("%Y-%m-%dT%H:%M:%S"),
        "epoch": time.time(),
        "channel": _clean_text(event.get("channel"), 64),
        "mode": _clean_text(event.get("mode"), 32),
        "level": _clean_text(event.get("level") or "info", 16),
        "event": _clean_text(event.get("event"), 64),
        "detail": _clean_text(event.get("detail"), 500),
        "ready": bool(event.get("ready")),
        "waited_sec": waited,
        "fatal_type": _clean_text(event.get("fatal_type"), 64),
        "fatal_details": _clean_text(event.get("fatal_details"), 240),
        "reconnect_attempt": None if attempt is None else int(attempt),
        "user_agent": _clean_text(event.get("user_agent"), 160),
    }
    with open(CLIENT_DEBUG_PATH, "a", encoding="utf-8", newline="\n") as handle:
        handle.write(json.dumps(payload, ensure_ascii=True, allow_nan=False) + "\n")
    try:
        lines = _client_debug_lines()
        if len(lines) > CLIENT_DEBUG_KEEP or CLIENT_DEBUG_PATH.stat().st_size > CLIENT_DEBUG_MAX_BYTES:
            kept = "\n".join(lines[-CLIENT_DEBUG_KEEP:]) + "\n"
            CLIENT_DEBUG_PATH.write_bytes(kept.encode("utf-8"))
        st = Path(config.META_DIR).stat()
        # os.chown only exists on POSIX; on Windows the file keeps its owner.
        if hasattr(os, "chown"):
            os.chown(CLIENT_DEBUG_PATH, st.st_uid, st.st_gid)
        os.chmod(CLIENT_DEBUG_PATH, 0o640)
    except OSError as exc:
        logger.warning("client debug: %s not trimmed or chmodded: %s", CLIENT_DEBUG_PATH, exc)


def read_client_debug_tail(n: int = 20) -> list[dict]:
    if not CLIENT_DEBUG_PATH.is_file():
        return []
    try:
        lines = _client_debug_lines()[-max(1, n) :]
    except OSError as exc:
        logger.warning("client debug: %s unreadable: %s", CLIENT_DEBUG_PATH, exc)
        return []
    out = []
    skipped = 0
    for line in lines:
        try:
            record = json.loads(line)
        except (ValueError, RecursionError):
            # Not JSON, an oversized integer literal, or nested beyond the parser.
            skipped += 1
            continue
        if isinstance(record, dict):
            out.append(record)
        else:
            skipped += 1
    if skipped:
        logger.warning("client debug: skipped %d malformed line(s) in %s", skipped, CLIENT_DEBUG_PATH)
    return out


def human_print(report: dict[str, Any]) -> str:
    lines = []
    s = report.get("summary") or {}
    lines.append(
        f"Live-watch debug @ {report.get('ts')} | channels={s.get('channels')} "
        f"fresh={s.get('fresh_hls')} demand={s.get('active_demand')} issues={s.get('issue_flags')}"
    )
    if s.get("dual_ingest"):
        lines.append(f"Dual ingest: {', '.join(s['dual_ingest'])}")
    for line in report.get("supervisor") or []:
        lines.append(f"  {line}")
    for ch in report.get("channels") or []:
        ages = ch.get("ages_sec") or {}
        lines.append(
            f"- {ch.get('channel')}: fresh={ch.get('fresh')} demand={ch.get('demand_active')} "
            f"helix_live={(ch.get('helix') or {}).get('is_live')} "
            f"segs={(ch.get('segments') or {}).get('count')} "
            f"pl_age={ages.get('playlist')} seg_age={ages.get('newest_seg')} "
            f"sl={(ch.get('procs') or {}).get('streamlink')} "
            f"issues={','.join(ch.get('issues') or []) or '-'}"
        )
        for issue in (ch.get("logs") or {}).get("ffmpeg_issues") or []:
            lines.append(f"    ffmpeg: {issue}")
        for issue in (ch.get("logs") or {}).get("streamlink_issues") or []:
            lines.append(f"    streamlink: {issue}")
    clients = report.get("client_debug_tail") or []
    if clients:
        lines.append("Client debug (tail):")
        for ev in clients[-8:]:
            # Entries written by older versions may still hold control characters.
            lines.append(
                f"  {_clean_text(ev.get('ts'), 32)} {_clean_text(ev.get('channel'), 64)} "
                f"{_clean_text(ev.get('event'), 64)} "
                f"{_clean_text(ev.get('detail') or ev.get('fatal_type'), 500)}"
            )
    return "\n".join(lines)
