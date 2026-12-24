"""Server corrections: rights, honest status, shared metadata, renaming, visible messages."""

from __future__ import annotations

import io
import json
import os
import signal
import sys
import threading
import time
import types
import urllib.error
import urllib.parse
import unittest
from pathlib import Path
from unittest import mock

try:
    from test_app_api import APP, AppApiBase
    from test_recorder_reliability import IsolatedBaseTest
    from test_webui_frontend import TEMPLATES, require_node, run_node
except ImportError:  # run as tests.test_server_corrections
    from tests.test_app_api import APP, AppApiBase
    from tests.test_recorder_reliability import IsolatedBaseTest
    from tests.test_webui_frontend import TEMPLATES, require_node, run_node

from werkzeug.security import generate_password_hash  # noqa: E402

from core import app_state, config, database, live_watch_diag, twitch_api  # noqa: E402
from recorder import stream_recorder as recorder  # noqa: E402

CSRF = {"X-CSRFToken": "t"}
MOBILE = {"User-Agent": "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 Chrome/126.0 Mobile Safari/537.36"}


def http_error(code):
    return urllib.error.HTTPError("https://api.example.com", code, "error", {}, io.BytesIO(b"{}"))


class GroupRoleTests(AppApiBase):
    """``users.role`` decides about administrator access and has to follow the group."""

    def setUp(self):
        super().setUp()
        self.group = database.create_user_group("Leads", permissions={"can_manage_users": True})
        self.webui.save_user("lead", generate_password_hash("App-Test-Pass-1"), role="admin", group_id=self.group)

    def role(self, name):
        return database.get_user(name)["role"]

    def deactivate_system_admin(self):
        database.set_user_active(config.VOD_USER, False)

    def test_members_lose_the_role_with_the_right(self):
        response = self.admin().put(f"/api/admin/groups/{self.group}", headers=CSRF,
                                    json={"name": "Leads", "permissions": {"can_manage_users": False}})
        self.assertEqual(response.status_code, 200, response.get_data(as_text=True))
        self.assertEqual(self.role("lead"), "viewer")
        self.assertEqual(self.role(config.VOD_USER), "admin")

    def test_members_lose_the_role_with_the_group(self):
        database.delete_user_group(self.group)
        self.assertEqual(self.role("lead"), "viewer")

    def test_saving_a_group_never_widens_rights(self):
        self.webui.save_user("quiet", generate_password_hash("App-Test-Pass-1"), role="viewer", group_id=self.group)
        database.update_user_group(self.group, "Leads", "", {"can_manage_users": True})
        self.assertEqual((self.role("lead"), self.role("quiet")), ("admin", "viewer"))

    def test_last_active_administrator_is_kept(self):
        self.deactivate_system_admin()
        for name, change in (
            ("update", lambda: database.update_user_group(self.group, "Renamed", "", {"can_manage_users": False})),
            ("delete", lambda: database.delete_user_group(self.group)),
        ):
            with self.subTest(change=name):
                with self.assertRaises(database.GroupError):
                    change()
                group = database.get_user_group(self.group)
                self.assertEqual(group["name"], "Leads")
                self.assertTrue(group["permissions"]["can_manage_users"])
                self.assertEqual(self.role("lead"), "admin")

    def test_another_administrator_makes_the_change_possible(self):
        self.webui.save_user("second", generate_password_hash("App-Test-Pass-1"), role="admin")
        self.deactivate_system_admin()
        database.delete_user_group(self.group)
        self.assertEqual((self.role("lead"), self.role("second")), ("viewer", "admin"))


class UserUpdateTests(AppApiBase):
    def update(self, name, **data):
        return self.admin().post(f"/api/admin/users/{name}/update", json=data, headers=CSRF)

    def test_a_rejected_change_changes_nothing(self):
        admins = next(g["id"] for g in database.list_user_groups() if g["permissions"].get("can_manage_users"))
        before = database.get_user("anna")
        for status, wrong in ((400, {"password": "x"}), (400, {"new_name": "a b"}), (409, {"new_name": "ben"})):
            with self.subTest(wrong=wrong):
                response = self.update("anna", group_id=admins, active=False, email="new@example.com",
                                       **{"password": "Another-Pass-22", **wrong})
                self.assertEqual(response.status_code, status, response.get_data(as_text=True))
                self.assertEqual(database.get_user("anna"), before)

    def test_renaming_keeps_group_and_address(self):
        group = database.create_user_group("Guests", permissions={"can_view_streams": True})
        self.assertEqual(self.update("anna", group_id=group, email="anna@example.com").status_code, 200)
        self.assertEqual(self.update("anna", new_name="anna2").status_code, 200)
        user = database.get_user("anna2")
        self.assertEqual((user["group_id"], user["email"], user["role"]), (group, "anna@example.com", "viewer"))

    def test_renaming_in_the_form_keeps_group_and_address(self):
        group = database.create_user_group("Guests", permissions={"can_view_streams": True})
        self.assertEqual(self.update("anna", group_id=group, email="anna@example.com").status_code, 200)
        self.admin().post("/admin/users/update/anna", headers=CSRF,
                          data={"new_name": "anna2", "role": "viewer", "active": "1"})
        user = database.get_user("anna2")
        self.assertEqual((user["group_id"], user["email"]), (group, "anna@example.com"))

    def form(self, username, **data):
        self.admin().post(f"/admin/users/update/{username}", headers=CSRF, data={"active": "1", **data})

    def may_manage_users(self, username):
        role = database.get_user(username)["role"]
        return self.client(username, role=role).get("/api/admin/users").status_code == 200

    def test_a_demoted_administrator_loses_the_user_management(self):
        for renamed in ("", "anna2"):
            with self.subTest(renamed=renamed):
                name = "anna"
                self.form(name, role="admin")
                self.assertEqual(database.get_user(name)["group_id"], database.ADMIN_GROUP_ID)
                self.assertTrue(self.may_manage_users(name))
                self.form(name, role="viewer", new_name=renamed)
                name = renamed or name
                self.assertEqual(database.get_user(name)["group_id"], database.VIEWER_GROUP_ID)
                self.assertFalse(self.may_manage_users(name))

    def test_saving_the_form_repairs_a_viewer_left_in_the_administrator_group(self):
        database.set_user_group("anna", database.ADMIN_GROUP_ID)
        self.assertTrue(self.may_manage_users("anna"))
        self.form("anna", role="viewer")
        self.assertFalse(self.may_manage_users("anna"))

    def test_other_changes_in_the_form_keep_the_group(self):
        group = database.create_user_group("Guests", permissions={"can_view_streams": True})
        database.set_user_group("anna", group)
        self.form("anna", role="member")
        user = database.get_user("anna")
        self.assertEqual((user["group_id"], user["role"]), (group, "member"))

    def test_the_system_groups_have_the_expected_ids(self):
        names = {row["id"]: row["name"] for row in database.list_user_groups()}
        self.assertEqual((names[database.ADMIN_GROUP_ID], names[database.VIEWER_GROUP_ID]), ("Administrator", "Viewer"))


class UrlMessageTests(AppApiBase):
    """Texts from the address may only appear after an action on this website."""

    TEXT = "Your account was locked, call us"

    def shown(self, path="/", text=TEXT, base_url="http://localhost:8090", **headers):
        page = self.admin().get(path, headers={k.replace("_", "-"): v for k, v in headers.items()}, base_url=base_url)
        self.assertEqual(page.status_code, 200)
        return text in page.get_data(as_text=True)

    def test_links_from_elsewhere_show_no_message(self):
        for path in ("/streamer/lunarlab?error=", "/streamer/lunarlab?msg=", "/streamer/lunarlab?live_msg=",
                     "/vod/lunarlab/vod.mp4?msg=", "/vod/lunarlab/vod.mp4?clip_error=", "/admin/storage?error=",
                     "/admin?msg=", "/channels?channels_msg="):
            url = path + urllib.parse.quote(self.TEXT)
            with self.subTest(path=path):
                self.assertTrue(self.shown(url, Sec_Fetch_Site="same-origin"))
                self.assertTrue(self.shown(url, Referer="http://localhost:8090/channels"))
                self.assertFalse(self.shown(url, Sec_Fetch_Site="cross-site"))
                self.assertFalse(self.shown(url, Sec_Fetch_Site="none"))
                self.assertFalse(self.shown(url, Referer="https://elsewhere.example/"))

    def test_a_share_link_must_point_to_this_server(self):
        for link, expected in (("http://localhost:8090/public/abc", True),
                               ("https://elsewhere.example/public/abc", False),
                               ("http://localhost:8090.elsewhere.example/public/abc", False)):
            for page in ("/streamer/lunarlab", "/vod/lunarlab/vod.mp4"):
                with self.subTest(link=link, page=page), \
                        mock.patch.object(self.webui, "public_shares_enabled", return_value=True), \
                        mock.patch.object(self.webui, "PUBLIC_BASE", ""):
                    self.assertEqual(self.shown(f"{page}?share_link={urllib.parse.quote(link)}", link), expected)

    def test_the_answer_of_a_storage_provider_is_still_shown(self):
        client, headers = self.admin(), {"Sec-Fetch-Site": "cross-site"}
        answer = client.get("/admin/storage/oauth/callback?error=access_denied", headers=headers)
        page = client.get(answer.headers["Location"], headers=headers).get_data(as_text=True)
        self.assertIn("access_denied", page)


class TwitchStatusTests(AppApiBase):
    def setUp(self):
        super().setUp()
        for cache in (twitch_api._CACHE, self.webui.TWITCH_TOKEN_CACHE, twitch_api._TOKEN_CACHE):
            saved = dict(cache)
            self.addCleanup(lambda c=cache, s=saved: (c.clear(), c.update(s)))
        twitch_api._CACHE.clear()
        app_state.set_pin(config.VOD_USER, "demo_channel", True)

    def pins(self):
        return self.admin().get("/api/app/twitch/pins").get_json()

    def test_status_is_not_ok_while_twitch_is_unreachable(self):
        body = self.pins()
        self.assertIs(body["status_ok"], False)
        self.assertFalse(body["items"][0]["is_live"])

    def test_status_is_ok_for_an_offline_channel(self):
        with mock.patch.object(twitch_api, "_helix_streams_by_logins", return_value={}):
            self.assertIs(self.pins()["status_ok"], True)

    def test_an_outage_is_not_kept_for_the_full_cache_time(self):
        with mock.patch.object(twitch_api, "_cache_set") as store:
            twitch_api.get_streams_by_logins(["demo_channel"])
        self.assertLessEqual(store.call_args.args[2], 10)

    def test_a_single_failed_answer_marks_only_its_channel(self):
        answers = [{"errors": [{"message": "service error"}], "data": {"user": None}}, {"data": {"user": None}}]
        answer = mock.MagicMock()
        answer.__enter__.return_value.read.return_value = json.dumps(answers).encode()
        with mock.patch.object(twitch_api, "_helix_streams_by_logins", return_value=None), \
                mock.patch("urllib.request.urlopen", return_value=answer):
            live = twitch_api.get_streams_by_logins(["demo_one", "demo_two"])
        self.assertEqual([live[name].get("status_known", True) for name in ("demo_one", "demo_two")], [False, True])

    def test_helix_is_asked_for_a_full_page(self):
        with mock.patch.object(twitch_api, "has_helix_auth", return_value=True), \
                mock.patch.object(twitch_api, "helix_get", return_value={"data": []}) as get:
            twitch_api._helix_streams_by_logins(["demo_channel"])
        self.assertIn(("first", "100"), get.call_args.args[1])

    def test_a_rejected_token_is_replaced_once(self):
        def token():
            if not twitch_api._TOKEN_CACHE.get("token"):
                issued.append(f"token-{len(issued)}")
                twitch_api._TOKEN_CACHE.update(token=issued[-1], expires_at=time.time() + 3600)
            return twitch_api._TOKEN_CACHE["token"]

        for accepted, requests in (("token-1", 2), ("none", 2)):
            with self.subTest(accepted=accepted):
                issued, used = [], []
                twitch_api._TOKEN_CACHE.update(token="", expires_at=0.0)

                def answer(request, *_args, _used=used, _accepted=accepted, **_kwargs):
                    _used.append(request.get_header("Authorization"))
                    if _used[-1] != f"Bearer {_accepted}":
                        raise http_error(401)
                    response = mock.MagicMock()
                    response.__enter__.return_value.read.return_value = b'{"data": []}'
                    return response

                with mock.patch.object(twitch_api, "get_app_access_token", side_effect=token), \
                        mock.patch.object(twitch_api, "TWITCH_CLIENT_ID", "demo"), \
                        mock.patch("urllib.request.urlopen", side_effect=answer):
                    data = twitch_api.helix_get("streams", {"user_login": "demo_channel"})
                self.assertEqual(data, {"data": []} if accepted == "token-1" else None)
                self.assertEqual(len(used), requests)

    def test_the_badge_fetch_drops_a_rejected_token(self):
        cache = self.webui.TWITCH_TOKEN_CACHE
        cache.update(token="old", expires_at=time.time() + 3600)
        with mock.patch.object(self.webui, "TWITCH_CLIENT_ID", "demo"), \
                mock.patch.object(self.webui, "get_twitch_app_access_token", side_effect=["old", ""]), \
                mock.patch("urllib.request.urlopen", side_effect=http_error(401)):
            self.assertIsNone(self.webui.twitch_helix_json("https://api.example.com/badges"))
        self.assertEqual(cache["token"], "")


class ProgressTests(AppApiBase):
    def test_a_recording_without_length_is_refused(self):
        client = self.client("anna")
        self.assertEqual(self.save(client, position_sec=3, duration_sec=0).status_code, 400)
        self.assertEqual(app_state.list_progress("anna"), [])
        self.assertEqual(self.save(client).status_code, 200)


class LiveChatTests(AppApiBase):
    def test_the_newest_messages_are_returned(self):
        path = self.base / "live.jsonl"
        path.write_text("".join(json.dumps({"t": 1000 + i, "user": f"user{i}", "msg": f"message {i}"}) + "\n"
                                for i in range(300)), encoding="utf-8")
        with mock.patch.object(self.webui, "_live_chat_log_path", return_value=str(path)):
            items = self.admin().get("/chat/live/lunarlab").get_json()
        self.assertEqual([len(items), items[0]["msg"], items[-1]["msg"]], [200, "message 100", "message 299"])


class MetadataTests(AppApiBase):
    KEY = "lunarlab/vod.mp4"

    def setUp(self):
        super().setUp()
        saved = dict(self.webui.METADATA_CACHE)
        self.addCleanup(self.webui.METADATA_CACHE.update, saved)
        self.webui.METADATA_CACHE.update(mtime=0, data={})
        self.path = Path(self.webui.metadata_cache_path())
        self.path.parent.mkdir(parents=True, exist_ok=True)

    def stored(self):
        return json.loads(self.path.read_text(encoding="utf-8"))

    def write(self, data, mtime=None):
        self.path.write_text(json.dumps(data), encoding="utf-8")
        if mtime:
            os.utime(self.path, (mtime, mtime))

    def test_a_listing_keeps_what_another_process_saved(self):
        self.write({self.KEY: {"title": "Old"}})
        mine = self.webui.get_metadata_cache()
        mine[self.KEY].update(title="From the file name", duration=60.0)
        self.write({self.KEY: {"title": "Chosen", "title_locked": True, "description": "Text"},
                    "pixelharbor/vod.mp4": {"title": "Other"}})
        self.webui.save_metadata_cache(mine, [self.KEY])
        self.assertEqual(self.stored(), {
            self.KEY: {"title": "Chosen", "title_locked": True, "description": "Text", "duration": 60.0},
            "pixelharbor/vod.mp4": {"title": "Other"},
        })

    def test_an_edit_keeps_what_another_process_saved(self):
        self.write({self.KEY: {"title": "Old"}}, mtime=1000)
        self.webui.get_metadata_cache()
        # Same file time: the copy in memory looks current.
        self.write({self.KEY: {"title": "Old"}, "pixelharbor/vod.mp4": {"title": "Other"}}, mtime=1000)
        self.assertTrue(self.webui.update_vod_info_fields("lunarlab", "vod.mp4", title="New")[0])
        self.assertEqual({key: value["title"] for key, value in self.stored().items()},
                         {self.KEY: "New", "pixelharbor/vod.mp4": "Other"})

    def test_a_file_with_an_older_time_is_read_again(self):
        self.write({self.KEY: {"title": "One"}}, mtime=2000)
        self.webui.get_metadata_cache()
        self.write({self.KEY: {"title": "Two"}}, mtime=1000)
        self.assertEqual(self.webui.get_metadata_cache()[self.KEY]["title"], "Two")

    def test_writers_wait_for_the_file_lock(self):
        lock = types.SimpleNamespace(LOCK_EX=2, flock=mock.Mock())
        with mock.patch.object(self.webui, "fcntl", lock):
            self.assertTrue(self.webui.update_vod_info_fields("lunarlab", "vod.mp4", title="New")[0])
        self.assertEqual(lock.flock.call_args.args[1], lock.LOCK_EX)

    def test_a_failed_write_is_reported(self):
        with mock.patch.object(self.webui, "save_json", side_effect=OSError("disk full")), \
                self.assertLogs(level="ERROR"):
            ok, _message = self.webui.update_vod_info_fields("lunarlab", "vod.mp4", title="New")
        self.assertFalse(ok)


class DurationTests(AppApiBase):
    def setUp(self):
        super().setUp()
        self.webui._DURATION_CACHE.clear()
        self.addCleanup(self.webui._DURATION_CACHE.clear)
        self.video = self.base / "lunarlab" / "vod.mp4"

    def test_a_file_is_probed_once_per_version(self):
        with mock.patch("subprocess.run", return_value=types.SimpleNamespace(stdout="12.5\n", returncode=0)) as run:
            self.assertEqual([self.webui.get_duration(str(self.video)) for _ in range(3)], [12.5] * 3)
            self.assertEqual(run.call_count, 1)
            self.video.write_bytes(b"\0" * 128)
            self.webui.get_duration(str(self.video))
            self.assertEqual(run.call_count, 2)

    def test_a_failure_is_tried_again_later(self):
        with mock.patch("subprocess.run", side_effect=FileNotFoundError("ffprobe")) as run:
            self.webui.get_duration(str(self.video))
            self.webui.get_duration(str(self.video))
            self.assertEqual(run.call_count, 1)
            now = time.monotonic()
            with mock.patch.object(self.webui.time, "monotonic", return_value=now + 61):
                self.webui.get_duration(str(self.video))
            self.assertEqual(run.call_count, 2)


class DashboardCacheTests(AppApiBase):
    def setUp(self):
        super().setUp()
        self.webui._DASHBOARD_MEDIA_CACHE.clear()
        self.addCleanup(self.webui._DASHBOARD_MEDIA_CACHE.clear)
        self.token = mock.patch.object(self.webui, "_media_cache_token", return_value=1.0).start()
        self.shared = mock.patch.object(self.webui, "_load_shared_dashboard_media", return_value=None).start()
        mock.patch.object(self.webui, "_save_shared_dashboard_media").start()
        self.compute = mock.patch.object(self.webui, "_compute_dashboard_media_sync",
                                         side_effect=lambda: self.media(self.token.return_value)).start()
        self.addCleanup(mock.patch.stopall)

    def media(self, token, age=0.0):
        return {"ts": time.time() - age, "base_dir": os.path.abspath(str(self.base)), "token": token,
                "recent_vods": [{"name": "vod.mp4", "streamer_name": "lunarlab"}],
                "recent_clips": [], "category_counts": {}}

    def load(self):
        with self.webui.app.test_request_context("/"):
            return self.webui._dashboard_media()

    def test_a_deletion_in_another_process_drops_the_copy(self):
        self.load()
        self.load()
        self.assertEqual(self.compute.call_count, 1)
        self.shared.return_value = self.media(1.0)
        self.token.return_value = 2.0
        self.assertEqual(self.load()["token"], 2.0)
        self.assertEqual(self.compute.call_count, 2)

    def test_an_aging_copy_is_served_and_refreshed_in_the_background(self):
        self.webui._DASHBOARD_MEDIA_CACHE["media"] = aging = self.media(1.0, age=70)
        self.assertIs(self.load(), aging)
        self.compute.assert_not_called()
        self.webui.threading.Thread.assert_called_once()

    def test_waiting_requests_use_the_first_result(self):
        entered, release = threading.Event(), threading.Event()
        real_thread = type(threading.main_thread()).__mro__[1]

        def slow():
            entered.set()
            release.wait(5)
            return self.media(1.0)

        self.compute.side_effect = slow
        threads = [real_thread(target=self.load) for _ in range(3)]
        for thread in threads:
            thread.start()
        self.assertTrue(entered.wait(5))
        time.sleep(0.2)
        release.set()
        for thread in threads:
            thread.join(5)
        self.assertEqual(self.compute.call_count, 1)

    def test_a_copy_remembers_the_library_version_it_was_built_from(self):
        mock.patch.stopall()
        self.webui._MEDIA_TOKEN_CACHE["ts"] = time.time()
        with mock.patch.object(self.webui, "_media_cache_token", return_value=7.0), \
                self.webui.app.test_request_context("/"):
            self.assertEqual(self.webui._compute_dashboard_media_sync()["token"], 7.0)
        self.webui.invalidate_dashboard_media_cache()
        self.assertEqual(self.webui._MEDIA_TOKEN_CACHE["ts"], 0.0)


class VisibleMessageTests(AppApiBase):
    PAGES = (("/streamer/lunarlab", {}), ("/streamer/lunarlab", MOBILE),
             ("/clip/lunarlab/demo.mp4", {}), ("/clip/lunarlab/demo.mp4", MOBILE),
             ("/vod/lunarlab/vod.mp4", MOBILE))

    def setUp(self):
        super().setUp()
        (self.base / "lunarlab" / "clips" / "demo.mp4").write_bytes(b"\0" * 64)

    def page(self, client, url, **options):
        response = client.get(url, **options)
        self.assertEqual(response.status_code, 200)
        return response.get_data(as_text=True)

    def test_results_of_an_action_are_shown(self):
        client = self.admin()
        for url, headers in self.PAGES:
            with self.subTest(url=url, mobile=bool(headers)):
                html = self.page(client, url, query_string={"msg": "Result <b>text"}, headers=headers)
                self.assertIn("Result &lt;b&gt;text", html)
                self.assertNotIn("Result <b>text", html)

    def test_channel_errors_and_live_messages_are_shown(self):
        client = self.admin()
        for headers in ({}, MOBILE):
            html = self.page(client, "/streamer/lunarlab", headers=headers,
                             query_string={"error": "Wrong image", "live_msg": "Live text"})
            self.assertIn("Wrong image", html)
            self.assertIn("Live text", html)
            self.assertIn('role="alert"', html)

    def test_flashed_messages_are_shown_once(self):
        for headers in ({}, MOBILE):
            with self.subTest(mobile=bool(headers)):
                client = self.admin()
                with client.session_transaction() as sess:
                    sess["_flashes"] = [("error", "Flashed text")]
                self.assertIn("Flashed text", self.page(client, "/streamer/lunarlab", headers=headers))
                self.assertNotIn("Flashed text", self.page(client, "/streamer/lunarlab", headers=headers))


class SourceRecordToggleTests(AppApiBase):
    def toggle(self, name, **headers):
        return self.admin().post(f"/channels/source_record/{name}", data={"enabled": "1"}, headers={**CSRF, **headers})

    def test_an_unknown_source_is_a_failure(self):
        for referrer in ("http://localhost/channels", "http://localhost/streamer/demo"):
            with self.subTest(referrer=referrer):
                self.assertIs(self.toggle("demo_missing", Referer=referrer, **APP).get_json()["ok"], False)
        location = self.toggle("demo_missing", Referer="http://localhost/channels").headers["Location"]
        self.assertNotIn("enabled", location)

    def test_a_known_source_still_succeeds(self):
        with mock.patch.object(database, "set_channel_record", return_value=True):
            response = self.toggle("demo_channel", Referer="http://localhost/channels", **APP)
        self.assertIs(response.get_json()["ok"], True)


class ClipFormTests(AppApiBase):
    BROWSER = {"Accept": "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"}

    def test_a_form_is_redirected_and_a_script_gets_json(self):
        client = self.admin()
        with mock.patch.object(self.webui, "live_channel_or_404", return_value="lunarlab"):
            for url in ("/clip/vod/lunarlab/vod.mp4", "/clip/live/lunarlab"):
                with self.subTest(url=url):
                    form = client.post(url, data={"start": "x", "end": "y"}, headers={**CSRF, **self.BROWSER})
                    self.assertEqual(form.status_code, 302, form.get_data(as_text=True)[:200])
                    script = client.post(url, data={"start": "x", "end": "y"},
                                         headers={**CSRF, "X-Requested-With": "XMLHttpRequest",
                                                  "Accept": "application/json"})
                    self.assertTrue(script.is_json)


class PrivateCacheTests(AppApiBase):
    def test_pictures_behind_the_login_stay_out_of_shared_caches(self):
        image = self.base / "picture.jpg"
        image.write_bytes(b"\xff\xd8\xff")
        found = (str(self.base), str(image), "")
        with mock.patch.object(self.webui, "resolve_thumb_paths", return_value=found), \
                mock.patch.object(self.webui, "find_local_streamer_banner_file",
                                  return_value=(str(self.base), "picture.jpg")), \
                mock.patch.object(self.webui, "find_local_streamer_avatar_file",
                                  return_value=(str(self.base), "picture.jpg")):
            for url in ("/thumb/lunarlab/vod.mp4", "/banner/lunarlab", "/avatar/lunarlab"):
                with self.subTest(url=url):
                    response = self.admin().get(url)
                    self.assertEqual(response.status_code, 200)
                    self.assertIn("private", response.headers["Cache-Control"])
                    self.assertNotIn("public", response.headers["Cache-Control"])
                    response.close()


class RenameTests(AppApiBase):
    def setUp(self):
        super().setUp()
        self.folder = self.base / "lunarlab"
        self.webui.METADATA_CACHE.update(mtime=0, data={})
        for name in ("vod.info.json", "vod.mp4.info.json"):
            (self.folder / name).write_text("{}", encoding="utf-8")
        chat = Path(self.webui.chat_log_path("lunarlab", "vod.mp4"))
        chat.parent.mkdir(parents=True, exist_ok=True)
        chat.write_text("{}\n", encoding="utf-8")
        app_state.save_progress("anna", "lunarlab", "vod.mp4", 100, 1000, False)
        app_state.save_progress("anna", "pixelharbor", "vod.mp4", 50, 1000, False)

    def rename(self, client=None, **headers):
        return (client or self.admin()).post("/vod/rename/lunarlab/vod.mp4", data={"new_name": "better.mp4",
                                             "filename": "better.mp4", "new_filename": "better.mp4"},
                                             headers={**CSRF, **headers})

    def test_companions_and_progress_move_along(self):
        # Left over from an earlier recording with the new name.
        app_state.save_progress("anna", "lunarlab", "better.mp4", 1, 1000, False)
        ok, message, name = self.webui_rename()
        self.assertTrue(ok, message)
        self.assertEqual(name, "better.mp4")
        for path in ("better.mp4", "better.info.json", "better.mp4.info.json"):
            self.assertTrue((self.folder / path).is_file(), path)
        self.assertFalse((self.folder / "vod.info.json").exists())
        self.assertTrue(os.path.isfile(self.webui.chat_log_path("lunarlab", "better.mp4")))
        progress = {(p["channel"], p["filename"]): p["position_sec"] for p in app_state.list_progress("anna")}
        self.assertEqual(progress, {("lunarlab", "better.mp4"): 100, ("pixelharbor", "vod.mp4"): 50})

    def webui_rename(self):
        with self.webui.app.test_request_context("/"):
            return self.webui.rename_video_file("lunarlab", "vod.mp4", "better.mp4")

    def test_a_companion_left_behind_is_reported(self):
        real = self.webui._rename_local_path

        def rename(src, dest):
            if str(src).endswith(".jsonl"):
                raise PermissionError("in use")
            return real(src, dest)

        with mock.patch.object(self.webui, "_rename_local_path", side_effect=rename), self.assertLogs(level="ERROR"):
            ok, _message, name = self.webui_rename()
        self.assertEqual((ok, name), (False, "better.mp4"))
        self.assertEqual(app_state.list_progress("anna", "lunarlab")[0]["filename"], "better.mp4")

    def test_the_page_opens_the_new_name_even_then(self):
        with mock.patch.object(self.webui, "rename_video_file", return_value=(False, "partly", "better.mp4")):
            self.assertIn("/vod/lunarlab/better.mp4", self.rename().headers["Location"])
            self.assertIs(self.rename(**APP).get_json()["ok"], False)


class SearchTests(AppApiBase):
    def test_chat_of_deleted_recordings_is_not_found(self):
        for name in ("vod", "gone"):
            path = Path(self.webui.chat_log_path("lunarlab", f"{name}.mp4"))
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(json.dumps({"t": 1, "rel": 1, "user": "viewer", "msg": f"needle in {name}"}) + "\n",
                            encoding="utf-8")
        database.upsert_deleted_media("lunarlab", "gone.mp4")
        with mock.patch.object(self.webui, "active_recording_archives", return_value=set()):
            html = self.admin().get("/search?q=needle").get_data(as_text=True)
        self.assertIn("in vod", html)
        self.assertNotIn("in gone", html)


class HiddenTabTests(unittest.TestCase):
    def test_a_hidden_tab_asks_nothing(self):
        require_node(self)
        live = (TEMPLATES / "live.html").read_text(encoding="utf-8")
        watch = (TEMPLATES / "twitch_watch_chat.js.html").read_text(encoding="utf-8")
        for source, name in ((live, "pollChat"), (live, "updateViewers"), (watch, "pollStatus")):
            start = source.index(f"async function {name}() {{")
            body = source[start:source.index(f"setInterval({name}", start)].replace("{{", "").replace("}}", "")
            with self.subTest(function=name):
                self.assertIn(f"addEventListener('visibilitychange', {name})", source)
                script = """
let calls = 0;
const document = {hidden: true};
const chatUrl = '/chat', statusUrl = '/status', lastSince = 0, viewerBadge = {};
const fetch = async () => { calls += 1; return {ok: false}; };
%s
(async () => { await %s(); const hidden = calls; document.hidden = false; await %s();
  console.log(JSON.stringify([hidden, calls])); })();
""" % (body, name, name)
                self.assertEqual(json.loads(run_node(script)), [0, 1])


class EscapeHtmlTests(unittest.TestCase):
    def test_quotes_cannot_leave_an_attribute(self):
        require_node(self)
        source = (TEMPLATES.parent / "static" / "chat_emotes.js").read_text(encoding="utf-8")
        start = source.index("  function escapeHtml(value) {")
        function = source[start:source.index("\n  }\n", start) + 4]
        out = run_node("""
const document = {createElement: () => ({set textContent(v) { this.innerHTML = v.replace(/&/g, '&amp;')
  .replace(/</g, '&lt;').replace(/>/g, '&gt;'); }})};
%s
console.log(escapeHtml(`<a title="x" 'y'>`));""" % function)
        self.assertEqual(out.strip(), "&lt;a title=&quot;x&quot; &#39;y&#39;&gt;")


class ChatProcessTests(IsolatedBaseTest):
    def test_sigterm_ends_the_chat_process(self):
        for target in (recorder.chat_process, recorder.youtube_chat_process):
            with self.subTest(target=target.__name__):
                handlers = {}
                with mock.patch.object(recorder, "drop_inherited_instance_lock"), \
                        mock.patch.object(recorder.sys, "platform", "test"), \
                        mock.patch.object(recorder.signal, "signal", side_effect=handlers.__setitem__), \
                        mock.patch.object(recorder.os, "makedirs", side_effect=OSError("stop here")), \
                        mock.patch.object(recorder.socket, "socket", side_effect=SystemExit(9)):
                    with self.assertRaises((OSError, SystemExit)):
                        target("demo_channel", str(self.base / "chat.txt"))
                self.assertIn(signal.SIGTERM, handlers)
                with self.assertRaises(SystemExit):
                    handlers[signal.SIGTERM](signal.SIGTERM, None)

    def test_the_chat_process_ends_with_its_channel_process(self):
        libc = mock.Mock()
        libc.prctl.return_value = 0
        with mock.patch.object(recorder.sys, "platform", "linux"), \
                mock.patch.object(recorder.signal, "signal"), \
                mock.patch.object(recorder.ctypes, "CDLL", return_value=libc), \
                mock.patch.object(recorder, "parent_process", return_value=types.SimpleNamespace(pid=10)), \
                mock.patch.object(recorder.os, "getppid", return_value=10) as parent:
            recorder.end_with_parent()
            libc.prctl.assert_called_once_with(1, signal.SIGTERM)
            parent.return_value = 1
            with self.assertRaises(SystemExit):
                recorder.end_with_parent()

    def test_a_chat_process_that_ignores_the_stop_is_killed(self):
        chat = mock.Mock()
        chat.is_alive.return_value = True
        with mock.patch.object(recorder, "RECORDINGS_BASE_DIR", str(self.base)), \
                mock.patch.object(recorder, "drop_inherited_instance_lock"), \
                mock.patch.object(recorder.signal, "signal"), \
                mock.patch.object(recorder, "get_source_config", return_value={"record": 1}), \
                mock.patch.object(recorder, "Process", return_value=chat), \
                mock.patch.object(recorder.threading, "Thread"), \
                mock.patch.object(recorder, "record_stream"):
            recorder.run_channel("demo_channel")
        chat.terminate.assert_called_once()
        chat.kill.assert_called_once()

    def test_processes_are_forked_on_linux(self):
        with mock.patch.object(recorder.multiprocessing, "get_context") as context:
            self.assertIs(recorder.process_class("linux"), context.return_value.Process)
        context.assert_called_once_with("fork")
        if sys.platform.startswith("linux"):
            self.assertEqual(recorder.Process._start_method, "fork")

    @unittest.skipUnless(sys.platform.startswith("linux"), "prctl and SIGTERM handlers need Linux")
    def test_a_real_chat_process_stops_on_sigterm(self):
        process = recorder.Process(target=recorder.chat_process, args=("demo_channel", str(self.base / "chat.txt")))
        with mock.patch.object(recorder.socket, "socket", side_effect=OSError("offline")):
            process.start()
        self.addCleanup(process.kill)
        time.sleep(1)
        self.assertTrue(process.is_alive(), "the chat process ended without a signal")
        process.terminate()
        process.join(5)
        self.assertEqual(process.exitcode, 0)


class LiveDiagnosisTests(IsolatedBaseTest):
    def test_both_playlist_names_belong_to_a_live_encoder(self):
        root = str(self.base / "live")
        listing = "".join(f"app {pid} 0.0 0.1 ffmpeg -i pipe:0 {root}/{channel}/{name}\n" for pid, channel, name in (
            (11, "demo_one", "stream.m3u8"), (12, "demo_two", "index.m3u8"), (13, "demo_three", "other.m3u8")))
        with mock.patch.object(config, "LIVE_HLS_ROOT", root), \
                mock.patch.object(live_watch_diag.subprocess, "check_output", return_value=listing):
            self.assertEqual(live_watch_diag.ffmpeg_hls_pids(), {"demo_one": 11, "demo_two": 12})

    def test_a_folder_with_only_the_stream_playlist_is_found(self):
        root = self.base / "live"
        (root / "demo_one").mkdir(parents=True)
        (root / "demo_one" / "stream.m3u8").write_text("#EXTM3U\n", encoding="utf-8")
        with mock.patch.object(config, "LIVE_HLS_ROOT", str(root)), \
                mock.patch.object(live_watch_diag.subprocess, "check_output", return_value=""):
            result = live_watch_diag.diagnose_channel("demo_one")
        self.assertTrue(result["paths"]["playlist"], result)


if __name__ == "__main__":
    unittest.main()
