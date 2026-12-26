"""JSON interface of the native apps: roles, account separation, CSRF, app mode."""

from __future__ import annotations

import os
import time
import unittest
import urllib.error
from pathlib import Path
from unittest import mock

try:
    from test_recorder_reliability import IsolatedBaseTest
except ImportError:  # run as tests.test_app_api
    from tests.test_recorder_reliability import IsolatedBaseTest

from werkzeug.security import generate_password_hash  # noqa: E402

from core import app_state, config, database, tube_terms, twitch_api  # noqa: E402
from core.cache import MemoryCache  # noqa: E402

REPO_ROOT = str(Path(__file__).resolve().parents[1])
APP = {"X-StreamVault-App": "1"}
ACCOUNTS = (("anna", "viewer"), ("ben", "viewer"), ("liveonly", "live_only"), ("member1", "member"))


class AppApiBase(IsolatedBaseTest):
    def setUp(self):
        super().setUp()
        from WEBUI import webui

        self.webui = webui
        webui.ensure_admin_user()
        for name, role in ACCOUNTS:
            webui.save_user(name, generate_password_hash("App-Test-Pass-1"), role=role)
            tube_terms.record_terms_acceptance(name, source="test")
        for channel in ("lunarlab", "pixelharbor"):
            folder = self.base / channel
            (folder / "clips").mkdir(parents=True)
            (folder / "vod.mp4").write_bytes(b"\0" * 64)
        app_state._live_seen.clear()
        patches = [
            mock.patch.object(config, "APP_DIR", REPO_ROOT),
            mock.patch.object(webui, "BASE_DIR", str(self.base)),
            mock.patch.object(webui.limiter, "enabled", False),
            mock.patch("urllib.request.urlopen", side_effect=urllib.error.URLError("offline")),
            mock.patch("subprocess.run", side_effect=FileNotFoundError("no processes")),
            mock.patch("subprocess.Popen", side_effect=FileNotFoundError("no processes")),
            mock.patch.object(webui.threading, "Thread"),
            mock.patch.object(webui, "SHARED_CACHE", MemoryCache()),
        ]
        for patcher in patches:
            patcher.start()
            self.addCleanup(patcher.stop)

    def client(self, username=None, role="viewer"):
        client = self.webui.app.test_client()
        if username:
            with client.session_transaction() as sess:
                now = time.time()
                sess.update(logged_in=True, user_role=role, username=username,
                            login_time=now, last_active=now, _csrf_token="t")
        return client

    def admin(self):
        return self.client(config.VOD_USER, "admin")

    def assert_json(self, response, status, **expected):
        body = response.get_json(silent=True)
        self.assertEqual(response.status_code, status, response.get_data(as_text=True)[:300])
        self.assertIsInstance(body, dict)
        self.assertEqual({key: body.get(key) for key in expected}, expected)
        return body

    def save(self, client, **changes):
        body = {"channel": "lunarlab", "filename": "vod.mp4", "position_sec": 100, "duration_sec": 1000,
                "done": False, **changes}
        return client.post("/api/app/progress", json=body, headers={"X-CSRFToken": "t"})


class AccessTests(AppApiBase):
    def routes(self):
        for rule in self.webui.app.url_map.iter_rules():
            if rule.rule.startswith("/api/app/"):
                url = rule.rule.replace("<channel>", "lunarlab").replace("<login>", "lunarlab")
                for method in sorted(rule.methods - {"HEAD", "OPTIONS"}):
                    yield method, url

    def test_every_route_needs_a_login(self):
        routes = list(self.routes())
        self.assertGreaterEqual(len(routes), 15)
        for method, url in routes:
            with self.subTest(route=f"{method} {url}"):
                client = self.client()
                with client.session_transaction() as sess:
                    sess["_csrf_token"] = "t"
                response = client.open(url, method=method, headers={"X-CSRFToken": "t"})
                self.assert_json(response, 401, ok=False, error="login_required")

    def test_twitch_and_overview_are_closed_to_other_roles(self):
        for username, role in ACCOUNTS:
            for method, url in self.routes():
                if "/twitch/" not in url and "/admin/" not in url:
                    continue
                with self.subTest(role=role, route=f"{method} {url}"):
                    response = self.client(username, role).open(url, method=method, headers={"X-CSRFToken": "t"})
                    self.assert_json(response, 403, error="forbidden")

    def test_live_only_sees_channels_but_no_recordings(self):
        client = self.client("liveonly", "live_only")
        body = self.assert_json(client.get("/api/app/channels"), 200, vods_allowed=False, twitch_browser=False)
        self.assertTrue(all(c["vod_count"] == 0 and c["latest_ts"] == 0 for c in body["channels"]))
        for url in ("/api/app/channels/lunarlab/vods", "/api/app/clips", "/api/app/progress"):
            with self.subTest(url=url):
                self.assert_json(client.get(url), 403, error="vods_not_allowed")
        self.assert_json(self.save(client), 403, error="vods_not_allowed")

    def test_member_only_reaches_granted_channels(self):
        database.add_role_vod_access("member", "lunarlab")
        client = self.client("member1", "member")
        names = [c["name"] for c in client.get("/api/app/channels").get_json()["channels"]]
        self.assertEqual(names, ["lunarlab"])
        self.assert_json(client.get("/api/app/channels/lunarlab/vods"), 200, total_count=1)
        self.assert_json(client.get("/api/app/channels/pixelharbor/vods"), 404, error="not_found")
        self.assert_json(self.save(client, channel="pixelharbor"), 404, error="not_found")

    def test_writes_need_the_csrf_token(self):
        for username, role in (("anna", "viewer"), (config.VOD_USER, "admin")):
            with self.subTest(role=role):
                response = self.client(username, role).post("/api/app/progress", json={}, headers=APP)
                self.assertEqual(response.status_code, 403)
                # Not "forbidden": the apps then fetch a new token and retry once.
                self.assertNotEqual(response.get_json()["error"], "forbidden")


class ContentTests(AppApiBase):
    def test_channels_and_recordings(self):
        client = self.admin()
        body = self.assert_json(client.get("/api/app/channels"), 200, ok=True, role="admin",
                                vods_allowed=True, twitch_browser=True, csrf_token="t")
        self.assertEqual({c["name"] for c in body["channels"]}, {"lunarlab", "pixelharbor"})
        self.assertGreater(body["channels"][0]["latest_ts"], 0)
        response = client.get("/api/app/channels/lunarlab/vods?page=abc&sort=old")
        body = self.assert_json(response, 200, channel="lunarlab", page=1, page_size=50, total_count=1)
        vod = body["vods"][0]
        self.assertEqual((vod["name"], vod["size_bytes"], vod["has_chat"]), ("vod.mp4", 64, False))
        self.assertEqual(vod["media_url"], "/media/lunarlab/vod.mp4")
        self.assertEqual(vod["chat_url"], "/chat/vod/lunarlab/vod.mp4")
        self.assertEqual(response.headers["Cache-Control"], "private, no-store")

    def test_clips_are_the_newest_across_channels(self):
        for index, (channel, name) in enumerate((("lunarlab", "a"), ("pixelharbor", "b"), ("lunarlab", "c"))):
            path = self.base / channel / "clips" / f"{name}.mp4"
            path.write_bytes(b"\0" * 10)
            os.utime(path, (1_700_000_000 + index * 100,) * 2)
        body = self.assert_json(self.client("anna").get("/api/app/clips?limit=2"), 200, can_delete=False)
        self.assertEqual([(c["channel"], c["name"]) for c in body["clips"]],
                         [("lunarlab", "c.mp4"), ("pixelharbor", "b.mp4")])
        self.assertEqual(body["clips"][0]["media_url"], "/clip/media/lunarlab/c.mp4")

    def test_new_files_appear_at_once(self):
        """Clips and remuxed recordings come from other processes that cannot clear this cache."""
        client = self.client("anna")
        client.get("/api/app/clips")
        client.get("/api/app/channels/lunarlab/vods")
        (self.base / "lunarlab" / "clips" / "fresh.mp4").write_bytes(b"\0" * 10)
        (self.base / "lunarlab" / "fresh-vod.mp4").write_bytes(b"\0" * 10)
        clips = client.get("/api/app/clips").get_json()["clips"]
        self.assertIn("fresh.mp4", [clip["name"] for clip in clips])
        vods = client.get("/api/app/channels/lunarlab/vods").get_json()["vods"]
        self.assertIn("fresh-vod.mp4", [vod["name"] for vod in vods])

    def test_a_finished_clip_job_names_its_file_for_the_apps(self):
        jobs = {
            "a1": {"id": "a1", "status": "done", "streamer": "lunarlab", "clip_filename": "new clip.mp4"},
            "b2": {"id": "b2", "status": "running", "streamer": "lunarlab", "clip_filename": None},
        }
        with mock.patch.object(self.webui.clip_engine, "get_job", side_effect=jobs.get):
            done = self.admin().get("/clip/job/a1").get_json()
            running = self.admin().get("/clip/job/b2").get_json()
        self.assertEqual(done["media_url"], "/clip/media/lunarlab/new%20clip.mp4")
        self.assertNotIn("media_url", running)

    def test_admins_may_delete_clips(self):
        self.assertTrue(self.admin().get("/api/app/clips").get_json()["can_delete"])


class ProgressTests(AppApiBase):
    def test_accounts_are_separate(self):
        anna, ben = self.client("anna"), self.client("ben")
        stamp = self.assert_json(self.save(anna), 200, ok=True)["updated_ts"]
        self.assertAlmostEqual(stamp, time.time(), delta=5)
        self.assertEqual(ben.get("/api/app/progress").get_json()["items"], [])
        self.save(ben, position_sec=500)
        self.assertEqual(anna.get("/api/app/progress?channel=lunarlab&filename=vod.mp4").get_json()["items"], [
            {"channel": "lunarlab", "filename": "vod.mp4", "position_sec": 100.0, "duration_sec": 1000.0,
             "done": False, "updated_ts": stamp}])

    def test_the_last_minute_counts_as_done(self):
        client = self.client("anna")
        self.save(client, position_sec=950)
        item = client.get("/api/app/progress").get_json()["items"][0]
        self.assertEqual((item["done"], item["position_sec"]), (True, 0.0))

    def test_invalid_positions_are_refused(self):
        client = self.client("anna")
        for change in ({"filename": "../vod.mp4"}, {"filename": "..\\vod.mp4"}, {"filename": "vod.txt"},
                       {"filename": 5}, {"position_sec": -1}, {"position_sec": "10"}, {"position_sec": True},
                       {"position_sec": float("nan")}, {"duration_sec": float("inf")}, {"position_sec": 1006},
                       {"done": "yes"}, {"duration_sec": 10**400}):
            with self.subTest(change=change):
                self.assert_json(self.save(client, **change), 400, error="invalid")
        self.assert_json(client.post("/api/app/progress", json=[1], headers={"X-CSRFToken": "t"}), 400)
        self.assert_json(self.save(client, filename="missing.mp4"), 404, error="not_found")
        self.assert_json(self.save(client, channel=["lunarlab"]), 404, error="not_found")
        self.assertEqual(app_state.list_progress("anna"), [])

    def test_hidden_channels_disappear_from_the_list(self):
        database.add_role_vod_access("member", "lunarlab")
        app_state.save_progress("member1", "lunarlab", "vod.mp4", 1, 100, False)
        app_state.save_progress("member1", "pixelharbor", "vod.mp4", 1, 100, False)
        items = self.client("member1", "member").get("/api/app/progress").get_json()["items"]
        self.assertEqual([item["channel"] for item in items], ["lunarlab"])

    def test_oldest_entries_are_dropped_per_account(self):
        app_state.save_progress("ben", "lunarlab", "old.mp4", 1, 100, False, now=1)
        with mock.patch.object(app_state, "MAX_PROGRESS_PER_USER", 2):
            for number in range(4):
                app_state.save_progress("anna", "lunarlab", f"{number}.mp4", 1, 100, False, now=10 + number)
        self.assertEqual([i["filename"] for i in app_state.list_progress("anna")], ["3.mp4", "2.mp4"])
        self.assertEqual(len(app_state.list_progress("ben")), 1)

    def test_deleting_an_account_removes_its_state(self):
        app_state.save_progress("anna", "lunarlab", "vod.mp4", 1, 100, False)
        app_state.record_live_minute("anna", "lunarlab")
        app_state.set_pin("anna", "lunarlab", True)
        app_state.set_alert("anna", "lunarlab", True)
        database.delete_user("Anna")
        self.assertEqual(app_state.list_progress("anna"), [])
        self.assertEqual(app_state.live_minutes("anna"), {})
        self.assertEqual(app_state.list_pins("anna"), [])
        self.assertEqual(app_state.list_alerts("anna"), {})


class LiveWatchTests(AppApiBase):
    def test_minutes_count_once_and_expire(self):
        self.assertTrue(app_state.record_live_minute("anna", "lunarlab", now=6000))
        self.assertFalse(app_state.record_live_minute("Anna", "lunarlab", now=6030))
        app_state._live_seen.clear()  # a second worker process
        app_state.record_live_minute("anna", "lunarlab", now=6059)
        self.assertEqual(app_state.live_minutes("anna"), {"lunarlab": [100]})
        later = 6000 + (app_state.LIVE_WATCH_RETENTION_DAYS + 1) * 86400
        app_state.record_live_minute("anna", "lunarlab", now=later)
        self.assertEqual(app_state.live_minutes("anna"), {"lunarlab": [later // 60]})

    def test_ranges_are_clipped_and_merged(self):
        self.assertEqual(app_state.watched_ranges([10, 11, 13, 20], 630, 200), [[0.0, 90.0], [150.0, 200.0]])
        self.assertEqual(app_state.watched_ranges([10], 0, 0), [])

    def test_playlist_requests_count_for_the_signed_in_account(self):
        with mock.patch.object(self.webui, "live_channel_or_404", side_effect=lambda name: name, create=True), \
                mock.patch.object(self.webui, "live_playlist", return_value="#EXTM3U"):
            self.assertEqual(self.client("anna").get("/live/lunarlab/stream.m3u8").status_code, 200)
            self.assertEqual(self.client().get("/live/lunarlab/stream.m3u8").status_code, 401)
        with self.webui.app.test_request_context():
            from flask import session
            session["username"] = "anna"
            self.webui.count_live_watch("lunarlab")
        body = self.client("anna").get("/api/app/live-watch").get_json()
        self.assertEqual(body["channels"], [{"channel": "lunarlab", "watched_sec": 60}])
        self.assertEqual(self.client("ben").get("/api/app/live-watch").get_json()["channels"], [])

    def test_watched_part_of_a_recording(self):
        minute = 28_000_000
        app_state.record_live_minute("anna", "lunarlab", now=minute * 60)
        item = {"name": "vod.mp4", "duration_sec": 300, "recorded_ts": minute * 60 - 30}
        with mock.patch.object(self.webui, "list_vods", return_value=([item], 1, 1, 1, 1, 0)):
            items = self.client("anna").get("/api/app/live-watch").get_json()["items"]
            hidden = self.client("liveonly", "live_only").get("/api/app/live-watch").get_json()["items"]
        self.assertEqual(items, [{"channel": "lunarlab", "filename": "vod.mp4", "duration_sec": 300.0,
                                  "watched_sec": 60, "ranges": [[30.0, 90.0]]}])
        self.assertEqual(hidden, [])

    def test_database_errors_do_not_stop_playback(self):
        with self.webui.app.test_request_context(), \
                mock.patch.object(app_state, "record_live_minute", side_effect=OSError("disk full")):
            self.webui.count_live_watch("lunarlab")


class TwitchTests(AppApiBase):
    def test_browsing_without_twitch_access(self):
        with mock.patch.object(twitch_api, "has_helix_auth", return_value=False):
            for path in ("streams", "categories"):
                self.assert_json(self.admin().get(f"/api/app/twitch/{path}"), 503, error="twitch_not_configured")

    def test_streams_pass_filters_and_cursor(self):
        data = {"data": [{"user_login": "lunarlab", "user_name": "LunarLab", "title": "T", "game_name": "G",
                          "viewer_count": 7, "thumbnail_url": "https://img.example/{width}x{height}.jpg"}],
                "pagination": {"cursor": "next"}}
        with mock.patch.object(twitch_api, "has_helix_auth", return_value=True), \
                mock.patch.object(twitch_api, "helix_get", return_value=data) as helix:
            body = self.admin().get("/api/app/twitch/streams?game_id=42&language=de&after=abc").get_json()
        self.assertEqual(helix.call_args.args, ("streams", [("first", "40"), ("game_id", "42"),
                                                            ("language", "de"), ("after", "abc")]))
        self.assertEqual((body["cursor"], body["items"][0]["login"], body["items"][0]["viewer_count"]),
                         ("next", "lunarlab", 7))

    def test_failed_and_invalid_requests(self):
        with mock.patch.object(twitch_api, "has_helix_auth", return_value=True), \
                mock.patch.object(twitch_api, "helix_get", return_value=None) as helix:
            self.assert_json(self.admin().get("/api/app/twitch/streams?game_id=77"), 502, error="twitch_unavailable")
            helix.reset_mock()
            for query in ("streams?game_id=1%26x", "streams?language=../", "categories?after=%22"):
                self.assert_json(self.admin().get(f"/api/app/twitch/{query}"), 400, error="invalid")
            helix.assert_not_called()

    def test_pins(self):
        client, token = self.admin(), {"X-CSRFToken": "t"}
        self.assert_json(client.put("/api/app/twitch/pins/LunarLab", headers=token), 200, ok=True)
        self.assert_json(client.put("/api/app/twitch/pins/bad-name", headers=token), 400, error="invalid")
        self.assertEqual(client.put("/api/app/twitch/pins/tidecraft").status_code, 403)
        with mock.patch.object(twitch_api, "get_streams_by_logins", return_value={}):
            body = client.get("/api/app/twitch/pins").get_json()
        self.assertEqual([(i["login"], i["is_live"], i["viewer_count"]) for i in body["items"]],
                         [("lunarlab", False, None)])
        with mock.patch.object(app_state, "MAX_PINS_PER_USER", 1):
            self.assert_json(client.put("/api/app/twitch/pins/tidecraft", headers=token), 409, error="too_many_pins")
        client.delete("/api/app/twitch/pins/lunarlab", headers=token)
        self.assertEqual(app_state.list_pins(config.VOD_USER), [])

    def test_alerts(self):
        client, token = self.admin(), {"X-CSRFToken": "t"}
        client.put("/api/app/twitch/alerts/lunarlab?on=1", headers=token)
        client.put("/api/app/twitch/alerts/tidecraft?on=0", headers=token)
        self.assert_json(client.put("/api/app/twitch/alerts/tidecraft", headers=token), 400, error="invalid")
        self.assert_json(client.get("/api/app/twitch/alerts"), 200, user=config.VOD_USER,
                         alerts={"lunarlab": True, "tidecraft": False})


class OverviewTests(AppApiBase):
    def test_overview_has_every_section_and_no_password_hash(self):
        with mock.patch("os.getloadavg", return_value=(0.123, 1, 2), create=True):
            response = self.admin().get("/api/app/admin/overview")
        body = self.assert_json(response, 200, ok=True, failed=[], sys_load=[0.12, 1, 2])
        for name in ("sys_stats", "storage", "task_queue", "recording_health", "recent_task_errors", "bans",
                     "login_logs", "clip_settings", "backups", "vod_access", "channels"):
            self.assertIsNotNone(body[name], name)
        self.assertNotIn("pbkdf2", response.get_data(as_text=True))
        self.assertNotIn("scrypt", response.get_data(as_text=True))

    def test_a_broken_section_is_named(self):
        with mock.patch("os.getloadavg", return_value=(0, 0, 0), create=True), \
                mock.patch.object(self.webui, "load_bans", side_effect=OSError("db")), \
                self.assertLogs(level="ERROR"):
            body = self.admin().get("/api/app/admin/overview").get_json()
        self.assertEqual((body["failed"], body["bans"]), (["bans"], None))


class AppModeTests(AppApiBase):
    def test_actions_answer_with_their_message(self):
        response = self.admin().post("/channels/restart", data={"csrf_token": "t"}, headers=APP)
        body = self.assert_json(response, 200)
        self.assertTrue(body["msg"] or body["error"])
        self.assertNotIn("Location", response.headers)
        website = self.admin().post("/channels/restart", data={"csrf_token": "t"})
        self.assertEqual(website.status_code, 302)

    def test_stopping_without_a_running_recording_is_a_failure(self):
        conn = database.get_db()
        conn.execute("INSERT INTO channels (name, archive_name, record) VALUES ('lunarlab', 'lunarlab', 1)")
        conn.commit()
        conn.close()
        for expected in (True, False):
            with self.subTest(expected=expected):
                body = self.assert_json(self.admin().post("/stop_recording/lunarlab", data={"csrf_token": "t"},
                                                          headers=APP), 200, ok=expected)
                self.assertIn("lunarlab", body["msg"] if expected else body["error"])
        response = self.admin().post("/stop_recording/missing", data={"csrf_token": "t"}, headers=APP)
        self.assert_json(response, 200, ok=False, msg=None)

    def test_failed_actions_are_not_reported_as_success(self):
        admin = self.admin()
        for path, form in (("/channels/restart", {}), ("/channels/add", {"channel": "///"}),
                           ("/channels/remove/missing", {}), ("/empty_folder/missing", {})):
            with self.subTest(path=path):
                response = admin.post(path, data={"csrf_token": "t", **form}, headers=APP)
                body = self.assert_json(response, 200, ok=False, msg=None)
                self.assertTrue(body["error"])

    def test_renaming_a_user_keeps_app_data(self):
        self.save(self.client("anna"))
        for old, new, url, body in (
            ("anna", "Anna", "/admin/users/update/anna", {"new_name": "Anna", "role": "viewer", "active": "1"}),
            ("Anna", "clara", "/api/admin/users/Anna", {"new_name": "clara"}),
        ):
            send = self.admin().put if url.startswith("/api/") else self.admin().post
            kwargs = {"json": body} if url.startswith("/api/") else {"data": {"csrf_token": "t", **body}}
            response = send(url, headers={"X-CSRFToken": "t"}, **kwargs)
            self.assertLess(response.status_code, 400, response.get_data(as_text=True)[:300])
            self.assertIsNotNone(database.get_user(new))
            conn = database.get_db()
            self.addCleanup(conn.close)
            rows = conn.execute("SELECT username, position_sec FROM watch_progress").fetchall()
            self.assertEqual([(r[0], r[1]) for r in rows], [(new, 100)], f"{old} -> {new}")

    def test_website_pages_stay_untouched(self):
        self.assertEqual(self.client().get("/admin").status_code, 302)
        self.assertEqual(self.client().get("/login", headers=APP).mimetype, "text/html")

    def test_errors_become_json(self):
        self.assert_json(self.client("anna").get("/admin", headers=APP), 403, error="forbidden")
        self.assert_json(self.admin().get("/api/app/none"), 404, error="http_404")
        self.assert_json(self.client().get("/media/lunarlab/vod.mp4", headers=APP), 401, error="login_required")


class ClipTrimTests(AppApiBase):
    def trim(self, client, name="clip.mp4", **form):
        return client.post(f"/clip/trim/lunarlab/{name}", data={"csrf_token": "t", **form})

    def test_trim(self):
        (self.base / "lunarlab" / "clips" / "clip.mp4").write_bytes(b"\0" * 10)
        with mock.patch.object(self.webui.clip_engine, "enqueue_vod_range",
                               return_value={"id": "j1", "status": "queued"}) as enqueue:
            self.assertEqual(self.trim(self.admin(), start="1.5", end="4").status_code, 200)
            self.assertEqual(enqueue.call_args.args[3:], (1.5, 2.5))
            enqueue.reset_mock()
            for form in ({}, {"start": "4", "end": "1"}, {"start": "nan", "end": "3"}, {"start": "0", "end": "inf"},
                         {"start": "-1", "end": "3"}):
                with self.subTest(form=form):
                    self.assertEqual(self.trim(self.admin(), **form).status_code, 400)
            self.assertEqual(self.trim(self.admin(), name="none.mp4", start="0", end="1").status_code, 404)
            self.assertEqual(self.trim(self.client("anna"), start="0", end="1").status_code, 403)
            enqueue.assert_not_called()


class TwitchCacheTests(unittest.TestCase):
    def test_cache_stays_bounded_and_keeps_new_entries(self):
        with mock.patch.dict(twitch_api._CACHE, clear=True):
            for i in range(twitch_api.CACHE_MAX_ENTRIES * 2):
                twitch_api._cache_set(f"search:{i}", i, 60)
            self.assertLessEqual(len(twitch_api._CACHE), twitch_api.CACHE_MAX_ENTRIES)
            self.assertEqual(twitch_api._cache_get(f"search:{i}"), i)


if __name__ == "__main__":
    unittest.main()
