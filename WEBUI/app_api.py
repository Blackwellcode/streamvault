"""JSON interface of the native apps (``/api/app/*``) and the "app mode" of the
existing routes.

The Android and desktop apps sign in through the normal login form and use the
session cookie. They send ``X-StreamVault-App: 1``; responses that the website
delivers as redirects or HTML error pages then become JSON.

``host`` is the webui module. It is passed in instead of imported, because
webui.py registers this blueprint while it is still loading. All permission
checks go through the helpers there, so the apps see exactly what the website
shows to the same account.
"""

from __future__ import annotations

import logging
import math
import os
import re
import time
from datetime import datetime
from functools import wraps
from urllib.parse import parse_qs, urlsplit

from flask import g, get_flashed_messages, jsonify, request, session, url_for

from core import app_state, database, twitch_api

APP_HEADER = "X-StreamVault-App"
API_PREFIX = "/api/app/"

PAGE_SIZE = 50
MAX_CLIPS = 300
DEFAULT_CLIPS = 100
# A position this close to the end counts as watched to the end.
DONE_REMAINING_SEC = 60
MAX_DURATION_SEC = 7 * 24 * 3600
LOGIN_LOG_ROWS = 100
# Recordings per channel considered for the live watch time.
LIVE_WATCH_VODS = 100

GET_LIMIT = "120 per minute"
PROGRESS_LIMIT = "240 per minute"

_LOGIN_RE = re.compile(r"[a-z0-9_]{1,25}")
_ID_RE = re.compile(r"[0-9]{1,20}")
_LANGUAGE_RE = re.compile(r"[a-z]{2,5}(?:-[a-z]{2})?")
_CURSOR_RE = re.compile(r"[A-Za-z0-9+/=_-]{1,500}")
_SECTION_ERRORS = (*database.DB_ACCESS_ERRORS, AttributeError, KeyError, TypeError)


def error_response(code, status):
    return jsonify({"ok": False, "error": code}), status


def _is_app_request():
    return request.headers.get(APP_HEADER) == "1" or request.path.startswith(API_PREFIX)


# ---- App mode --------------------------------------------------------------


def _redirect_payload(location):
    """Outcome of an action that the website reports through its redirect."""
    query = parse_qs(urlsplit(location).query)

    def first(*names):
        return next((query[name][0] for name in names if query.get(name)), None)

    error = first("error")
    msg = first("msg", "channels_msg", "live_msg", "share_link")
    for category, text in get_flashed_messages(with_categories=True):
        if category == "error":
            error = error or str(text)
        else:
            msg = msg or str(text)
    if getattr(g, "action_failed", False):
        error, msg = error or msg or "action_failed", None
    return {"ok": error is None, "msg": msg, "error": error}


def _replace_with_json(response, payload, status):
    """Swap body and status but keep cookies, Retry-After and security headers."""
    body = jsonify(payload)
    response.status_code = status
    response.direct_passthrough = False
    response.set_data(body.get_data())
    response.mimetype = "application/json"
    for name in ("Location", "Content-Disposition", "Content-Encoding", "ETag"):
        response.headers.pop(name, None)
    response.headers["Cache-Control"] = "private, no-store"
    return response


def app_mode_response(response):
    """``after_request`` hook: JSON instead of redirects and error pages for the apps."""
    # The apps read the login form and its redirect themselves.
    if not _is_app_request() or request.endpoint in ("login", "logout"):
        return response
    status = response.status_code
    location = response.headers.get("Location")
    if location and status in (301, 302, 303, 307, 308):
        if urlsplit(location).path == url_for("login"):
            return _replace_with_json(response, {"ok": False, "error": "login_required"}, 401)
        if request.method not in ("GET", "HEAD") or request.path.startswith("/api/"):
            return _replace_with_json(response, _redirect_payload(location), 200)
        return response
    if status == 401:
        return _replace_with_json(response, {"ok": False, "error": "login_required"}, 401)
    if status >= 400 and response.mimetype != "application/json":
        code = f"http_{status}"
        # A stale CSRF token is worth a retry, a missing role is not.
        if status == 403 and session.get("user_role") != "admin" and not getattr(g, "csrf_failed", False):
            code = "forbidden"
        return _replace_with_json(response, {"ok": False, "error": code}, status)
    if request.path.startswith(API_PREFIX):
        response.headers["Cache-Control"] = "private, no-store"
    return response


# ---- Input checks ----------------------------------------------------------


def _int_arg(name, default, low, high):
    try:
        value = int(request.args.get(name, default))
    except ValueError:
        value = default
    return max(low, min(high, value))


def _number(value):
    """A finite, non-negative JSON number or None (bool is not a number here)."""
    if isinstance(value, bool) or not isinstance(value, (int, float)):
        return None
    try:
        number = float(value)
    except OverflowError:
        return None
    return number if math.isfinite(number) and number >= 0 else None


def _valid_filename(value):
    return (
        isinstance(value, str)
        and 4 < len(value) <= 255
        and value.endswith(".mp4")
        and not any(ch in value for ch in "/\\\0")
    )


def _optional_match(name, pattern):
    """Query value; "" when missing, None when it does not have the expected form."""
    value = (request.args.get(name) or "").strip()
    return value if not value or pattern.fullmatch(value) else None


def _local_ts(text):
    """``2026-01-31 20:15:00`` (server time) as Unix time, 0 without a recording."""
    try:
        return int(datetime.strptime(str(text or ""), "%Y-%m-%d %H:%M:%S").timestamp())
    except ValueError:
        return 0


def _https(url):
    url = str(url or "")
    return url if url.startswith("https://") else None


def create_blueprint(blueprint, host):  # noqa: C901 - one closure per route
    """Attach the app routes to ``blueprint``; ``host`` is the webui module."""
    limiter = host.limiter

    def account_key():
        return f"app-user:{host.current_username()}"

    def vod_access_required(func):
        @wraps(func)
        def wrapper(*args, **kwargs):
            if not host.current_user_can_access_vods():
                return error_response("vods_not_allowed", 403)
            return func(*args, **kwargs)
        return wrapper

    def visible_archive(channel):
        """Archive name of a channel this account may open, else None."""
        if not isinstance(channel, str) or not 0 < len(channel) <= 64:
            return None
        archive = host.archive_name_for(channel)
        return archive if archive and host.can_view_streamer(archive) else None

    # ---- Channels and recordings -------------------------------------------

    @blueprint.route("/api/app/channels")
    @host.login_required
    @limiter.limit(GET_LIMIT)
    def app_channels():
        rows = [dict(row) for row in host.visible_streamers()]
        rows = host.enrich_streamers_with_twitch_live(rows)
        vods_allowed = host.current_user_can_access_vods()
        channels = []
        for row in rows:
            channels.append({
                "name": row["name"],
                "display_name": row.get("display_name") or row["name"],
                "avatar_url": row.get("avatar_url") or None,
                "banner_url": row.get("banner_url") or None,
                "live": bool(row.get("online") or row.get("twitch_live")),
                "vod_count": int(row.get("count") or 0) if vods_allowed else 0,
                "latest_ts": _local_ts(row.get("latest")) if vods_allowed else 0,
                "twitch_login": row.get("twitch_login") or None,
                "twitch_live": bool(row.get("twitch_live")),
                "viewers": int(row.get("viewers") or 0),
                "twitch_title": row.get("twitch_title") or None,
                "twitch_game": row.get("twitch_game") or None,
            })
        channels.sort(key=lambda c: (not c["live"], -c["latest_ts"], c["name"]))
        return jsonify({
            "ok": True,
            "role": host.current_user_role(),
            "vods_allowed": vods_allowed,
            "twitch_browser": host.current_user_is_admin(),
            "csrf_token": host.generate_csrf_token(),
            "channels": channels,
        })

    @blueprint.route("/api/app/channels/<channel>/vods")
    @host.login_required
    @limiter.limit(GET_LIMIT)
    @vod_access_required
    def app_channel_vods(channel):
        archive = visible_archive(channel)
        if not archive:
            return error_response("not_found", 404)
        items, total, total_pages, page, _vods, _clips = host.list_vods(
            archive,
            sort="oldest" if request.args.get("sort") == "old" else "newest",
            page=_int_arg("page", 1, 1, 100_000),
            page_size=PAGE_SIZE,
            filter_type="vod",
        )
        return jsonify({
            "ok": True,
            "channel": archive,
            "page": page,
            "page_size": PAGE_SIZE,
            "total_pages": total_pages,
            "total_count": total,
            "vods": [
                {
                    **media_fields(archive, item, "media"),
                    "category": item.get("category") or "",
                    "chat_url": url_for("chat_vod", streamer=archive, filename=item["name"]),
                    "has_chat": bool(host.ensure_vod_chat_path(archive, item["name"])),
                }
                for item in items
            ],
        })

    def media_fields(archive, item, endpoint):
        return {
            "name": item["name"],
            "title": item.get("title") or "",
            "duration_sec": float(item.get("duration_sec") or 0),
            "recorded_ts": int(item.get("recorded_ts") or item.get("mtime") or 0),
            "size_bytes": int(item.get("size_bytes") or 0),
            "thumb_url": item.get("thumb_url") or None,
            "media_url": url_for(endpoint, streamer=archive, filename=item["name"]),
        }

    @blueprint.route("/api/app/clips")
    @host.login_required
    @limiter.limit(GET_LIMIT)
    @vod_access_required
    def app_clips():
        limit = _int_arg("limit", DEFAULT_CLIPS, 1, MAX_CLIPS)
        names = {row["name"]: row.get("display_name") or row["name"] for row in host.visible_streamers()}
        newest = []
        for archive in names:
            for item in host.collect_streamer_media_items(archive):
                if item["route"] == "clip" and item.get("size_bytes", 0) > 0:
                    newest.append((float(item.get("recorded_ts") or item.get("mtime") or 0), archive))
        newest.sort(reverse=True)
        wanted = {}
        for _ts, archive in newest[:limit]:
            wanted[archive] = wanted.get(archive, 0) + 1
        clips = []
        # list_vods() sorts the same way, so its first page holds exactly the
        # clips selected above, now with title, duration and thumbnail.
        for archive, count in wanted.items():
            for item in host.list_vods(archive, page=1, page_size=count, filter_type="clip")[0]:
                clips.append({
                    "channel": archive,
                    "display_name": names[archive],
                    **media_fields(archive, item, "clip_media"),
                })
        clips.sort(key=lambda c: (-c["recorded_ts"], c["name"]))
        return jsonify({
            "ok": True,
            "can_delete": host.current_user_is_admin(),
            "csrf_token": host.generate_csrf_token(),
            "clips": clips,
        })

    # ---- Playback position and live watch time -----------------------------

    @blueprint.route("/api/app/progress")
    @host.login_required
    @limiter.limit(GET_LIMIT)
    @vod_access_required
    def app_progress():
        channel = request.args.get("channel")
        filename = request.args.get("filename")
        if channel is not None:
            channel = visible_archive(channel)
            if not channel:
                return error_response("not_found", 404)
        items = app_state.list_progress(host.current_username(), channel, filename)
        visible = {name: host.can_view_streamer(name) for name in {item["channel"] for item in items}}
        return jsonify({"ok": True, "items": [item for item in items if visible[item["channel"]]]})

    @blueprint.route("/api/app/progress", methods=["POST"])
    @host.login_required
    @limiter.limit(PROGRESS_LIMIT, key_func=account_key)
    @vod_access_required
    def app_progress_save():
        body = request.get_json(silent=True)
        if not isinstance(body, dict):
            return error_response("invalid", 400)
        filename = body.get("filename")
        position = _number(body.get("position_sec"))
        duration = _number(body.get("duration_sec"))
        done = body.get("done", False)
        if (
            not _valid_filename(filename)
            or position is None
            or duration is None
            or duration <= 0
            or duration > MAX_DURATION_SEC
            or position > duration + 5
            or not isinstance(done, bool)
        ):
            return error_response("invalid", 400)
        channel = visible_archive(body.get("channel"))
        if not channel or not host.resolve_media_path(channel, filename, "vod"):
            return error_response("not_found", 404)
        done = done or duration - position < DONE_REMAINING_SEC
        stamp = app_state.save_progress(
            host.current_username(), channel, filename, 0.0 if done else position, duration, done
        )
        return jsonify({"ok": True, "updated_ts": stamp})

    @blueprint.route("/api/app/live-watch")
    @host.login_required
    @limiter.limit(GET_LIMIT)
    def app_live_watch():
        per_archive = {}
        channels = []
        for live_name, minutes in app_state.live_minutes(host.current_username()).items():
            if not host.can_view_streamer(live_name):
                continue
            channels.append({"channel": live_name, "watched_sec": len(minutes) * 60})
            per_archive.setdefault(host.archive_name_for(live_name) or live_name, set()).update(minutes)
        items = []
        if host.current_user_can_access_vods():
            for archive, minutes in per_archive.items():
                items.extend(watched_recordings(archive, sorted(minutes)))
        return jsonify({"ok": True, "channels": channels, "items": items})

    def watched_recordings(archive, minutes):
        if not host.can_view_streamer(archive):
            return
        for item in host.list_vods(archive, page=1, page_size=LIVE_WATCH_VODS, filter_type="vod")[0]:
            duration = float(item.get("duration_sec") or 0)
            ranges = app_state.watched_ranges(minutes, float(item.get("recorded_ts") or 0), duration)
            if ranges:
                yield {
                    "channel": archive,
                    "filename": item["name"],
                    "duration_sec": duration,
                    "watched_sec": round(sum(end - begin for begin, end in ranges)),
                    "ranges": ranges,
                }

    # ---- Twitch browser (administrators) -----------------------------------

    def twitch_route(rule, methods=("GET",)):
        """Route for administrators; the role check answers 403 ``forbidden``."""
        def decorate(func):
            checked = host.admin_required(func)
            limited = limiter.limit(GET_LIMIT)(checked)
            return blueprint.route(f"/api/app/twitch/{rule}", methods=list(methods))(limited)
        return decorate

    def twitch_channel(info):
        login = info["login"]
        return {
            "login": login,
            "display_name": info.get("display_name") or login,
            "is_live": bool(info.get("is_live")),
            "title": info.get("title") or "",
            "game_name": info.get("game_name") or "",
            "viewer_count": int(info.get("viewer_count") or 0) if info.get("is_live") else None,
            "avatar_url": _https(info.get("avatar_url")),
            "thumbnail_url": _https(info.get("thumbnail_url")) if info.get("is_live") else None,
        }

    def twitch_page(page):
        if page is None:
            return error_response("twitch_unavailable", 502)
        return jsonify({"ok": True, "items": page["items"], "cursor": page["cursor"] or None})

    @twitch_route("streams")
    def app_twitch_streams():
        game_id = _optional_match("game_id", _ID_RE)
        language = _optional_match("language", _LANGUAGE_RE)
        after = _optional_match("after", _CURSOR_RE)
        if game_id is None or language is None or after is None:
            return error_response("invalid", 400)
        if not twitch_api.has_helix_auth():
            return error_response("twitch_not_configured", 503)
        return twitch_page(twitch_api.browse_streams(game_id=game_id, language=language, after=after))

    @twitch_route("categories")
    def app_twitch_categories():
        after = _optional_match("after", _CURSOR_RE)
        if after is None:
            return error_response("invalid", 400)
        if not twitch_api.has_helix_auth():
            return error_response("twitch_not_configured", 503)
        query = (request.args.get("q") or "").strip()[:100]
        return twitch_page(twitch_api.browse_categories(query=query, after=after))

    @twitch_route("search")
    def app_twitch_search():
        query = (request.args.get("q") or "").strip()[:100]
        if not query:
            return jsonify({"ok": True, "channels": [], "categories": []})
        found = twitch_api.search_channels(query)
        categories = twitch_api.search_categories(query)
        if not found.get("ok") and not categories.get("ok"):
            return error_response("twitch_unavailable", 502)
        return jsonify({
            "ok": True,
            "channels": [twitch_channel(c) for c in found["channels"] if _LOGIN_RE.fullmatch(c["login"])],
            "categories": [
                {"id": c["id"], "name": c["name"], "box_art_url": _https(c["box_art_url"])}
                for c in categories["categories"]
            ],
        })

    @twitch_route("pins")
    def app_twitch_pins():
        logins = app_state.list_pins(host.current_username())
        live = twitch_api.get_streams_by_logins(logins) if logins else {}
        return jsonify({
            "ok": True,
            # False: Twitch did not answer for every channel, "offline" may be wrong.
            "status_ok": all(entry.get("status_known", True) for entry in live.values()),
            "items": [twitch_channel(live.get(login) or {"login": login}) for login in logins],
        })

    @twitch_route("pins/<login>", methods=("PUT", "DELETE"))
    def app_twitch_pin(login):
        login = login.lower()
        if not _LOGIN_RE.fullmatch(login):
            return error_response("invalid", 400)
        try:
            app_state.set_pin(host.current_username(), login, request.method == "PUT")
        except app_state.LimitReached:
            return error_response("too_many_pins", 409)
        return jsonify({"ok": True})

    @twitch_route("alerts")
    def app_twitch_alerts():
        username = host.current_username()
        return jsonify({"ok": True, "user": username, "alerts": app_state.list_alerts(username)})

    @twitch_route("alerts/<login>", methods=("PUT",))
    def app_twitch_alert(login):
        login = login.lower()
        state = request.args.get("on")
        if not _LOGIN_RE.fullmatch(login) or state not in ("0", "1"):
            return error_response("invalid", 400)
        try:
            app_state.set_alert(host.current_username(), login, state == "1")
        except app_state.LimitReached:
            return error_response("too_many_alerts", 409)
        return jsonify({"ok": True})

    # ---- Admin overview ----------------------------------------------------

    def channel_archives():
        archives = {}
        for conf in database.list_channel_configs():
            archive = host.archive_name_for(conf["name"]) or conf["name"]
            archives.setdefault(archive, []).append({
                "name": conf["name"],
                "platform": conf["platform"],
                "record": conf["record"],
                "live": conf["live"],
                "recording": host.current_recording_info(conf["name"]) is not None,
                "source_url": conf["source_url"],
            })
        return {"archives": [{"archive": name, "sources": archives[name]} for name in sorted(archives)]}

    def login_logs():
        return [
            {
                "ip": row.get("ip") or "",
                "username": row.get("username") or "",
                "success": bool(row.get("success")),
                "ts": float(row.get("ts") or 0),
            }
            for row in host.get_login_logs(LOGIN_LOG_ROWS)
        ]

    def vod_access():
        from core import tube_auth

        return {
            "defaults": sorted(tube_auth.list_default_vod_access_slugs()),
            "candidates": sorted(host._vod_access_candidate_slugs()),
        }

    overview_sections = {
        "sys_load": lambda: [round(value, 2) for value in os.getloadavg()],
        "sys_stats": lambda: host.get_sys_stats(),
        "storage": lambda: {key: host.storage_info()[key] for key in ("total_str", "free_str", "pct")},
        "task_queue": lambda: host.task_queue_summary(),
        "recording_health": lambda: host.recording_health_rows(),
        "recent_task_errors": lambda: host.recent_task_error_rows(),
        "bans": lambda: host.load_bans(),
        "login_logs": login_logs,
        "clip_settings": lambda: host.clip_engine.public_settings(),
        "backups": lambda: host.list_system_backups(),
        "vod_access": vod_access,
        "channels": channel_archives,
    }

    @blueprint.route("/api/app/admin/overview")
    @host.admin_required
    @limiter.limit("300 per hour")
    def app_admin_overview():
        payload = {"ok": True, "csrf_token": host.generate_csrf_token(), "failed": [], "server_ts": int(time.time())}
        for name, load in overview_sections.items():
            try:
                payload[name] = load()
            except _SECTION_ERRORS as exc:
                # One broken section must not hide the others; the app names it.
                logging.error("App overview: section %s failed: %s", name, exc, exc_info=True)
                payload[name] = None
                payload["failed"].append(name)
        return jsonify(payload)

    return blueprint
