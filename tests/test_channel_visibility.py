"""Restricted accounts learn nothing about channels they may not see.

Three kinds of restriction are covered: a member without a grant for the
channel, a live_only account (no archives at all) and a channel that is set to
admin-only for everyone else.
"""

from __future__ import annotations

import json
import time
import unittest
import urllib.error
from pathlib import Path
from unittest import mock

try:
    from test_recorder_reliability import IsolatedBaseTest
except ImportError:  # run as tests.test_channel_visibility
    from tests.test_recorder_reliability import IsolatedBaseTest

from werkzeug.security import generate_password_hash  # noqa: E402

from core import config, database  # noqa: E402
from core.cache import MemoryCache  # noqa: E402

REPO_ROOT = str(Path(__file__).resolve().parents[1])
OPEN, SECRET = "lunarlab", "pixelharbor"
STEM = "{0}_tw_2026-01-02_20-00-00"
ACCOUNTS = {"anna": "viewer", "member1": "member", "liveonly": "live_only"}


class ChannelVisibilityTests(IsolatedBaseTest):
    def setUp(self):
        super().setUp()
        from core import tube_terms
        from WEBUI import webui
        self.webui = webui
        webui.ensure_admin_user()
        for name, role in ACCOUNTS.items():
            webui.save_user(name, generate_password_hash("Role-Test-Pass-1"), role=role)
            tube_terms.record_terms_acceptance(name, source="test")
        self.live = {
            "is_live": True, "viewer_count": 5, "title": "Night build", "game_name": "Chess",
            "thumbnail_url": "", "monitored": True,
        }
        for patcher in (
            mock.patch.object(config, "APP_DIR", REPO_ROOT),
            mock.patch.object(webui, "BASE_DIR", str(self.base)),
            mock.patch.object(webui.limiter, "enabled", False),
            mock.patch("urllib.request.urlopen", side_effect=urllib.error.URLError("offline")),
            mock.patch("subprocess.run", side_effect=FileNotFoundError("no processes")),
            mock.patch("subprocess.Popen", side_effect=FileNotFoundError("no processes")),
            mock.patch.object(webui.threading, "Thread"),
            mock.patch.object(webui, "SHARED_CACHE", MemoryCache()),
            mock.patch.object(webui, "_DASHBOARD_SHM_PATH", str(self.base / "dashboard.json")),
            mock.patch.object(webui.twitch_api, "get_streams_by_logins", side_effect=self._streams),
        ):
            patcher.start()
            self.addCleanup(patcher.stop)
        for name in (OPEN, SECRET):
            webui.add_channel_db(name)
            chat = self.base / name / webui.CHAT_LOG_SUBDIR
            chat.mkdir(parents=True)
            stem = STEM.format(name)
            (self.base / name / f"{stem}.mp4").write_bytes(b"\0" * 64)
            (chat / f"{stem}.jsonl").write_text(
                json.dumps({"rel": 65, "user": f"fan_of_{name}", "msg": "nice synth_tw_ sound"}) + "\n",
                encoding="utf-8")
            (self.base / name / ".viewer_count.json").write_text('{"viewers": 7}', encoding="utf-8")
        self._clear_caches()
        self.addCleanup(self._clear_caches)
        database.add_role_vod_access("member", OPEN)

    def _clear_caches(self):
        """In-process caches outlive a test; the next one has another library."""
        self.webui._VOD_LIST_CACHE.clear()
        self.webui.STREAMER_CACHE["ts"] = 0
        self.webui.invalidate_dashboard_media_cache()

    def _streams(self, logins, *, monitored=False):
        return {login: {**self.live, "login": login, "display_name": login, "monitored": monitored}
                for login in logins}

    def _hide(self):
        profiles = self.webui.load_profiles()
        profiles[SECRET] = {**(profiles.get(SECRET) or {}), "visibility": "admin"}
        self.webui.save_profiles(profiles)

    def client(self, username):
        client = self.webui.app.test_client()
        role = ACCOUNTS.get(username, "admin")
        with client.session_transaction() as sess:
            now = time.time()
            sess.update(logged_in=True, user_role=role, username=username,
                        login_time=now, last_active=now, _csrf_token="t")
        return client

    def restricted(self):
        """Accounts for which SECRET is out of reach."""
        self._hide()
        return ("anna", "member1", "liveonly")

    def test_visibility_switch_covers_the_alias_spelling(self):
        self.webui.save_profiles({f"{SECRET}_": {"visibility": "admin"}, SECRET: {"visibility": "admin"}})
        response = self.client(config.VOD_USER).post(
            f"/streamer/{SECRET}/visibility", data={"visibility": "members", "csrf_token": "t"})
        self.assertEqual(response.status_code, 302)
        self.assertEqual(self.webui.streamer_visibility(SECRET), "members")

    def test_search_finds_only_permitted_chat_and_recordings(self):
        for archives in ({OPEN, SECRET}, set()):
            with mock.patch.object(self.webui, "active_recording_archives", return_value=archives):
                page = self.client("member1").get("/search?q=_tw_").get_data(as_text=True)
                self.assertIn(f"fan_of_{OPEN}", page)
                self.assertNotIn(SECRET, page)
                page = self.client(config.VOD_USER).get("/search?q=_tw_").get_data(as_text=True)
                self.assertIn(f"fan_of_{SECRET}", page)

    def test_alias_of_a_removed_admin_only_channel_stays_hidden(self):
        self._hide()
        self.webui.remove_channel_db(SECRET)
        self._clear_caches()
        media = f"{STEM.format(SECRET)}.mp4"
        for slug in (SECRET, f"{SECRET}_"):
            for path in (f"/media/{slug}/{media}", f"/chat/vod/{slug}/{media}"):
                with self.subTest(path=path):
                    self.assertEqual(self.client("anna").get(path).status_code, 404)

    def test_search_respects_admin_only_channels(self):
        before = self.client("anna").get("/search?q=_tw_").get_data(as_text=True)
        self.assertIn(f"fan_of_{SECRET}", before)
        self._hide()
        page = self.client("anna").get("/search?q=_tw_").get_data(as_text=True)
        self.assertIn(f"fan_of_{OPEN}", page)
        self.assertNotIn(SECRET, page)

    def test_live_only_search_has_no_archive_content(self):
        client = self.client("liveonly")
        page = client.get("/search?q=_tw_").get_data(as_text=True)
        self.assertNotIn("fan_of_", page)
        self.assertNotIn(".mp4", page)
        self.assertEqual(client.get("/api/search?q=_tw_").get_json()["videos"], [])

    def test_viewer_count_file(self):
        for username in self.restricted():
            with self.subTest(user=username):
                self.assertEqual(self.client(username).get(f"/live/viewers/{SECRET}").status_code, 404)
        self.assertEqual(self.client("anna").get(f"/live/viewers/{OPEN}").get_json(), {"viewers": 7})

    def test_monitored_list(self):
        for username in self.restricted():
            with self.subTest(user=username):
                body = self.client(username).get("/api/twitch/monitored").get_json()
                self.assertEqual([row["login"] for row in body["streams"]], [OPEN])
                self.assertEqual(body["live_count"], 1)
        body = self.client(config.VOD_USER).get("/api/twitch/monitored").get_json()
        self.assertEqual({row["login"] for row in body["streams"]}, {OPEN, SECRET})

    def test_twitch_lookup_does_not_reveal_recorded_channels(self):
        self._hide()
        with mock.patch.object(self.webui, "_recording_logins_set", return_value={OPEN, SECRET}):
            hidden = self.client("anna").get(f"/api/twitch/stream/{SECRET}").get_json()["stream"]
            shown = self.client("anna").get(f"/api/twitch/stream/{OPEN}").get_json()["stream"]
        self.assertFalse(hidden["monitored"])
        self.assertNotIn("recording", hidden)
        self.assertTrue(shown["monitored"] and shown["recording"])

    def test_twitch_search_does_not_reveal_recorded_channels(self):
        self._hide()
        rows = [{"login": OPEN, "monitored": True}, {"login": SECRET, "monitored": True}]
        for target, url in (("search_channels", "/api/twitch/search?q=x"), ("list_streams", "/api/twitch/streams")):
            with mock.patch.object(self.webui.twitch_api, target, return_value={"ok": True, "streams": rows}):
                body = self.client("anna").get(url).get_json()
            self.assertEqual({r["login"]: r["monitored"] for r in body["streams"]}, {OPEN: True, SECRET: False})

    def test_watch_page_is_closed_and_not_linked(self):
        self._hide()
        client = self.client("anna")
        self.assertEqual(client.get(f"/live/watch/{SECRET}").status_code, 404)
        with mock.patch.object(self.webui, "add_live_channel") as add:
            started = client.post("/live/watch", data={"channel": SECRET, "csrf_token": "t"})
        self.assertEqual(started.status_code, 404)
        add.assert_not_called()
        page = client.get(f"/live/watch/{OPEN}")
        self.assertEqual(page.status_code, 200)
        self.assertNotIn(SECRET, page.get_data(as_text=True))

    def test_start_page_shows_no_hidden_live_channel(self):
        with mock.patch.object(self.webui, "load_live_channels", return_value=[SECRET]):
            self.assertIn(SECRET, self.client(config.VOD_USER).get("/").get_data(as_text=True))
            for username in self.restricted():
                with self.subTest(user=username):
                    self.assertNotIn(SECRET, self.client(username).get("/").get_data(as_text=True))
            body = self.client("anna").get("/api/dashboard/recent_vods").get_json()
        self.assertEqual({vod["streamer_name"] for vod in body["vods"]}, {OPEN})

    def test_category_counts_cover_visible_channels_only(self):
        self._hide()
        counts = {OPEN: {"Chess": 2}, SECRET: {"Secret Game": 5, "Chess": 1}}
        with self.webui.app.test_request_context("/"):
            self.webui.session.update(logged_in=True, user_role="viewer", username="anna")
            self.assertEqual(self.webui._visible_category_counts(counts), {"Chess": 2})

    def test_clip_job_of_a_hidden_channel(self):
        job = {"id": "j1", "status": "done", "streamer": SECRET, "clip_filename": "c.mp4", "message": "Clip saved."}
        with mock.patch.object(self.webui.clip_engine, "get_job", return_value=job):
            for username in self.restricted():
                with self.subTest(user=username):
                    self.assertEqual(self.client(username).get("/clip/job/j1").status_code, 404)
            self.assertEqual(self.client(config.VOD_USER).get("/clip/job/j1").status_code, 200)

    def test_channel_page_without_known_category(self):
        self.live["game_name"] = ""
        page = self.client("anna").get(f"/streamer/{OPEN}").get_data(as_text=True)
        self.assertIn("Night build", page)
        self.assertNotIn("nebula-hero-cat", page)
        self.live["game_name"] = "Chess"
        page = self.client("anna").get(f"/streamer/{OPEN}").get_data(as_text=True)
        self.assertIn('<span class="nebula-hero-cat">Chess</span>', page)


class SharedDashboardCacheTests(IsolatedBaseTest):
    """The shared copy belongs to one library; names in it do not matter."""

    def setUp(self):
        super().setUp()
        from WEBUI import webui
        self.webui = webui
        self.shm = self.base / "dashboard.json"
        for patcher in (
            mock.patch.object(webui, "_is_production_base_dir", return_value=True),
            mock.patch.object(webui, "SHARED_CACHE", MemoryCache()),
            mock.patch.object(webui, "_DASHBOARD_SHM_PATH", str(self.shm)),
        ):
            patcher.start()
            self.addCleanup(patcher.stop)

    def _data(self):
        return {"ts": time.time(), "recent_vods": [{"streamer_name": "alpha", "name": "a.mp4"}],
                "recent_clips": [], "category_counts": {}}

    def test_any_channel_name_is_cached(self):
        self.webui._save_shared_dashboard_media(self._data())
        self.assertEqual(self.webui._load_shared_dashboard_media()["recent_vods"][0]["streamer_name"], "alpha")
        self.webui.SHARED_CACHE.delete("dashboard_media")
        self.assertEqual(self.webui._load_shared_dashboard_media()["recent_vods"][0]["streamer_name"], "alpha")

    def test_a_copy_of_another_library_is_ignored(self):
        for data in ({**self._data(), "base_dir": "/somewhere/else"}, self._data()):
            self.webui.SHARED_CACHE.set("dashboard_media", data, ttl=60)
            self.shm.write_text(json.dumps(data), encoding="utf-8")
            self.assertIsNone(self.webui._load_shared_dashboard_media())


if __name__ == "__main__":
    unittest.main()
