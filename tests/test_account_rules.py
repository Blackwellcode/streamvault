"""Rules around accounts, sessions, passwords and bans that must hold on the real routes."""

from __future__ import annotations

import json
import time
import unittest
from unittest import mock

try:
    from test_app_api import AppApiBase
except ImportError:  # run as tests.test_account_rules
    from tests.test_app_api import AppApiBase

from werkzeug.security import check_password_hash, generate_password_hash  # noqa: E402

from core import chat_chunker, config, database  # noqa: E402
from core.storage.service import media_aliases  # noqa: E402

TOKEN = {"X-CSRFToken": "t"}


class ChannelAccessTests(AppApiBase):
    def may_view(self, role):
        with self.webui.app.test_request_context("/"), \
                mock.patch.object(self.webui, "current_user_is_admin", return_value=False), \
                mock.patch.object(self.webui, "current_user_role", return_value=role), \
                mock.patch.object(self.webui, "_get_current_user_context", return_value={
                    "active": True, "role": role, "access_all_channels": False,
                    "permissions": {"can_view_streams": True, "allowed_channels": ["pixelharbor"]},
                }):
            return self.webui.can_view_streamer("lunarlab"), self.webui.can_view_streamer("pixelharbor")

    def member_sees(self, *names):
        with self.webui.app.test_request_context("/"), \
                mock.patch.object(self.webui, "current_user_is_admin", return_value=False), \
                mock.patch.object(self.webui, "current_user_role", return_value="member"), \
                mock.patch.object(self.webui, "_get_current_user_context", return_value={
                    "active": True, "role": "member", "access_all_channels": True,
                    "disabled_channels": self.disabled, "permissions": {"can_view_streams": True},
                }):
            return [self.webui.can_view_streamer(name) for name in names]

    disabled: frozenset = frozenset()

    def add_channel(self, name, archive=None):
        conn = database.get_db()
        try:
            conn.execute("INSERT INTO channels (name, archive_name) VALUES (?, ?)", (name, archive or name))
            conn.commit()
        finally:
            conn.close()

    def test_two_channels_that_differ_in_the_underscore_stay_apart(self):
        for name in ("lunarlab", "lunarlab_"):
            self.add_channel(name)
        self.assertEqual(self.webui.related_archive_slugs("lunarlab"), ["lunarlab"])
        self.assertEqual(self.webui.archive_name_for("lunarlab_"), "lunarlab_")
        self.assertNotIn("lunarlab_", media_aliases("lunarlab"))
        database.set_role_vod_access("member", ["lunarlab"])
        self.assertEqual(self.member_sees("lunarlab", "lunarlab_"), [True, False])
        database.set_role_vod_access("member", ["lunarlab_"])
        self.assertEqual(database.list_role_vod_access("member"), ["lunarlab_"])
        self.assertEqual(self.member_sees("lunarlab", "lunarlab_"), [False, True])
        # An old folder next to them belongs to neither.
        self.assertEqual(database.archive_aliases("lunarlab__"), {"lunarlab__"})
        # Such a name opens the folder of the first channel, so its grant decides.
        self.assertEqual(self.webui.archive_name_for("lunarlab__"), "lunarlab")
        self.assertEqual(self.member_sees("lunarlab__"), [False])
        # A block stays the stricter of both.
        database.set_role_vod_access("member", ["lunarlab", "lunarlab_"])
        self.assertEqual(self.member_sees("lunarlab", "lunarlab_"), [True, True])
        self.disabled = frozenset({"lunarlab"})
        self.assertEqual(self.member_sees("lunarlab", "lunarlab_"), [False, False])

    def test_visibility_of_two_such_channels(self):
        for name in ("lunarlab", "lunarlab_"):
            self.add_channel(name)
        self.webui.save_profiles({"lunarlab": {"visibility": "admin"}, "lunarlab_": {"url": "x"}})
        self.assertEqual(self.webui.streamer_visibility("lunarlab_"), "admin", "shared before the update")
        self.admin().post("/streamer/lunarlab_/visibility", data={"visibility": "members", "csrf_token": "t"})
        self.assertEqual(self.webui.streamer_visibility("lunarlab_"), "members")
        self.assertEqual(self.webui.streamer_visibility("lunarlab"), "admin")

    def test_both_spellings_of_one_channel_belong_together(self):
        for name, archive in (("lunarlab_", None), ("pixelharbor", "pixelharbor_")):
            self.add_channel(name, archive)
        self.assertEqual(self.webui.archive_name_for("lunarlab"), "lunarlab_")
        self.assertEqual(self.webui.related_archive_slugs("lunarlab"), ["lunarlab", "lunarlab_"])
        self.assertEqual(self.webui.related_archive_slugs("pixelharbor"), ["pixelharbor", "pixelharbor_"])
        database.set_role_vod_access("member", ["lunarlab_"])
        self.assertEqual(database.list_role_vod_access("member"), ["lunarlab_"])
        self.assertEqual(self.member_sees("lunarlab", "lunarlab_", "pixelharbor"), [True, True, False])
        # Older versions stored the short form; removing works in every spelling.
        for stored in ("lunarlab", "lunarlab_"):
            for requested in ("lunarlab", "lunarlab_"):
                with self.subTest(stored=stored, requested=requested):
                    conn = database.get_db()
                    try:
                        conn.execute("DELETE FROM role_vod_access")
                        conn.execute("INSERT INTO role_vod_access (role, streamer) VALUES ('member', ?)", (stored,))
                        conn.commit()
                    finally:
                        conn.close()
                    self.assertEqual(self.member_sees("lunarlab", "lunarlab_"), [True, True])
                    self.assertTrue(database.remove_role_vod_access("member", requested))
                    self.assertEqual(database.list_role_vod_access("member"), [])

    def test_stored_names_move_to_the_channel_they_stand_for(self):
        self.add_channel("lunarlab_")
        permissions = {"access_all_channels": False, "allowed_channels": ["lunarlab", "pixelharbor", "My.Folder"],
                       "disabled_channels": ["lunarlab", "lunarlab_"]}
        group = database.create_user_group("Friends", "", permissions)
        group_id = group["id"] if isinstance(group, dict) else group
        conn = database.get_db()
        try:
            conn.execute("DELETE FROM role_vod_access")
            conn.executemany("INSERT INTO role_vod_access (role, streamer) VALUES ('member', ?)",
                             [("lunarlab",), ("lunarlab_",), ("pixelharbor",)])
            conn.execute("INSERT INTO vod_access_defaults (streamer) VALUES ('lunarlab')")
            conn.execute("PRAGMA user_version = 0")  # as in the database of an older version
            conn.commit()
        finally:
            conn.close()

        # The form of the group offers the channel under its own name, so it must find it in the lists.
        page = self.admin().get("/admin/users").get_data(as_text=True)
        self.assertIn('value="lunarlab_"', page)
        self.assertNotIn('value="lunarlab"', page)
        self.assertNotRegex(page, r"(&#34;|\"|\\u0022)lunarlab(&#34;|\"|\\u0022)")

        for _ in range(2):  # every start runs it
            database.init_db()
            self.assertEqual(database.list_role_vod_access("member"), ["lunarlab_", "pixelharbor"])
            self.assertEqual(database.list_vod_access_defaults(), ["lunarlab_", "pixelharbor"])
            stored = next(g for g in database.list_user_groups() if g["id"] == group_id)["permissions"]
            self.assertEqual(stored["allowed_channels"], ["lunarlab_", "pixelharbor", "My.Folder"])
            self.assertEqual(stored["disabled_channels"], ["lunarlab_"])
        # A channel added later gets nothing of it.
        self.add_channel("lunarlab")
        database.init_db()
        self.assertEqual(self.member_sees("lunarlab", "lunarlab_"), [False, True])

    def test_a_missing_channel_does_not_change_stored_names(self):
        for granted, other in (("lunarlab_", "lunarlab"), ("lunarlab", "lunarlab_")):
            for version in (0, 1):  # the first start of the new version, and any later one
                with self.subTest(granted=granted, version=version):
                    for name in ("lunarlab", "lunarlab_"):
                        self.webui.remove_channel_db(name)
                        self.add_channel(name)
                    database.set_role_vod_access("member", [granted])
                    self.webui.remove_channel_db(granted)
                    if version == 0:  # nothing tells an old "lunarlab" from "lunarlab_" then
                        self.webui.remove_channel_db(other)
                    conn = database.get_db()
                    try:
                        conn.execute(f"PRAGMA user_version = {version}")
                    finally:
                        conn.close()
                    database.init_db()
                    self.assertEqual(database.list_role_vod_access("member"), [granted])

    def test_watching_does_not_split_a_channel(self):
        self.add_channel("lunarlab_")
        database.set_role_vod_access("member", ["lunarlab_"])
        self.webui.add_live_channel("lunarlab")
        self.assertEqual(database.get_channel_config("lunarlab")["archive_name"], "lunarlab_")
        self.assertEqual(self.webui.archive_name_for("lunarlab"), "lunarlab_")
        self.assertEqual(self.member_sees("lunarlab", "lunarlab_"), [True, True])
        self.webui.add_live_channel("newchannel")
        self.assertEqual(database.get_channel_config("newchannel")["archive_name"], "newchannel")

    def test_a_grant_stays_with_its_channel_when_the_neighbour_is_added(self):
        self.add_channel("lunarlab_")
        database.add_role_vod_access("member", "lunarlab_")
        self.add_channel("lunarlab")
        self.assertEqual(self.member_sees("lunarlab", "lunarlab_"), [False, True])

    def test_a_grant_from_before_can_be_removed(self):
        for name in ("lunarlab", "lunarlab_"):
            self.add_channel(name)
        database.set_role_vod_access("member", ["lunarlab_", "pixelharbor"])
        conn = database.get_db()
        try:
            conn.execute("DELETE FROM channels WHERE name='lunarlab'")
            conn.commit()
        finally:
            conn.close()
        response = self.admin().post("/admin/vod-access/role", headers=TOKEN,
                                     data={"action": "remove", "streamer": "lunarlab_"})
        self.assertIn("msg=", response.headers["Location"])
        self.assertEqual(database.list_role_vod_access("member"), ["pixelharbor"])

    def test_deleting_a_channel_keeps_the_files_of_its_neighbour(self):
        from recorder import worker

        self.add_channel("lunarlab_")
        thumbs = self.base / "thumbs"
        for name in ("lunarlab", "lunarlab_"):
            (thumbs / name).mkdir(parents=True)
        (self.base / ".meta").mkdir(exist_ok=True)
        profiles = self.base / ".meta" / "profiles.json"
        profiles.write_text(json.dumps({"lunarlab": {}, "lunarlab_": {"visibility": "admin"}}), encoding="utf-8")
        with mock.patch.object(config, "THUMB_ROOT", str(thumbs)), mock.patch.object(worker.time, "sleep"):
            self.assertTrue(worker.process_delete_folder(
                {"path": str(self.base / "lunarlab"), "streamer": "lunarlab"}))
        self.assertEqual([path.name for path in thumbs.iterdir()], ["lunarlab_"])
        self.assertEqual(json.loads(profiles.read_text(encoding="utf-8")), {"lunarlab_": {"visibility": "admin"}})

    def test_group_restriction_also_binds_members(self):
        with mock.patch("core.tube_auth.streamer_allowed_for_member", return_value=True):
            self.assertEqual(self.may_view("member"), (False, True))

    def test_profile_refresh_keeps_a_visibility_changed_meanwhile(self):
        self.webui.save_profiles({"lunarlab": {"url": "old", "hidden": False}})

        def fetch(_channel):
            # The admin hides the channel while the pictures are being fetched.
            self.webui.save_profiles({"lunarlab": {"url": "old", "hidden": True}, "pixelharbor": {"hidden": True}})
            return "new", None

        with mock.patch.object(self.webui, "get_twitch_profile_and_banner", side_effect=fetch), \
                mock.patch.object(self.webui.time, "sleep"):
            self.webui.update_profiles_background(["lunarlab"])
        profiles = self.webui.load_profiles()
        self.assertEqual(profiles["lunarlab"]["url"], "new")
        self.assertTrue(profiles["lunarlab"]["hidden"])
        self.assertTrue(profiles["pixelharbor"]["hidden"])

    def test_changed_media_drops_the_shared_channel_list(self):
        self.webui.SHARED_CACHE.set("streamers_list", ["stale"], ttl=60)
        self.webui.bust_media_cache()
        self.assertIsNone(self.webui.SHARED_CACHE.get("streamers_list"))


class RoleOnGroupChangeTests(AppApiBase):
    def move(self, username, **permissions):
        with mock.patch.object(database, "get_user_group", return_value={"id": 2, "permissions": permissions}), \
                mock.patch.object(database, "set_user_group"):
            response = self.admin().put(f"/api/admin/users/{username}", json={"group_id": 2}, headers=TOKEN)
        self.assertEqual(response.status_code, 200, response.get_data(as_text=True)[:300])
        return database.get_user(username)["role"]

    def test_limited_roles_keep_their_limits(self):
        self.assertEqual(self.move("liveonly"), "live_only")
        self.assertEqual(self.move("member1"), "member")

    def test_managing_users_makes_and_unmakes_an_admin(self):
        self.assertEqual(self.move("anna", can_manage_users=True), "admin")
        self.assertEqual(self.move("anna"), "viewer")


class NameInAddressTests(AppApiBase):
    """A channel name from the address never becomes a path of its own."""

    def test_chat_parts_are_written_to_the_folder_of_the_channel(self):
        log = self.base / "lunarlab" / self.webui.CHAT_LOG_SUBDIR / "vod.jsonl"
        log.parent.mkdir(exist_ok=True)
        log.write_text('{"rel": 1, "user": "anna", "text": "hi"}\n', encoding="utf-8")
        before = sorted(path.name for path in self.base.iterdir())
        for query in ("meta=1", "chunk=0"):
            self.assertEqual(self.admin().get(f"/chat/vod/lunar.lab/vod.mp4?{query}").status_code, 200)
        self.assertEqual(sorted(path.name for path in self.base.iterdir()), before)
        self.assertTrue((self.base / "lunarlab" / chat_chunker.CHAT_CHUNKS_DIRNAME / "vod").is_dir())

    def test_chat_parts_refuse_other_folders(self):
        for streamer, name in (("..", "vod.mp4"), ("", "vod.mp4"), ("a/b", "vod.mp4"), ("a\\b", "vod.mp4"),
                               (".meta", "vod.mp4"), ("lunarlab", ""), ("lunarlab", ".."), ("lunarlab", ".")):
            with self.subTest(streamer=streamer, name=name):
                with self.assertRaises(ValueError):
                    chat_chunker.get_chunks_dir(str(self.base), streamer, name)
                with self.assertLogs("streamvault.chat_chunker", level="WARNING"):
                    self.assertIsNone(chat_chunker.get_chunk_file_path(str(self.base), streamer, name, 0))
                    self.assertFalse(chat_chunker.ensure_chat_chunks(str(self.base), streamer, name, "x")["ok"])

    def test_folders_with_a_hyphen_keep_pictures_and_chat(self):
        folder = self.base / "my-folder"
        log = folder / self.webui.CHAT_LOG_SUBDIR / "vod.jsonl"
        log.parent.mkdir(parents=True)
        log.write_text('{"rel": 1, "user": "anna", "text": "hi"}\n', encoding="utf-8")
        (folder / "vod.mp4").write_bytes(b"x")
        (folder / "avatar.png").write_bytes(b"x")
        self.assertIsNotNone(self.webui.find_local_streamer_avatar_file("my-folder"))
        self.admin().get("/chat/vod/my-folder/vod.mp4?meta=1")
        self.assertFalse((self.base / "myfolder").exists())
        self.admin().get("/chat/vod/my-fol-der/vod.mp4?meta=1")
        self.assertFalse((self.base / "my-fol-der").exists(), "a request must not create folders")

    def test_pictures_come_from_the_folder_of_the_channel(self):
        (self.base / "files").mkdir(exist_ok=True)
        for folder in ("files", "lunarlab"):
            for name in ("avatar.png", "banner.png"):
                (self.base / folder / name).write_bytes(b"x")
        for find in (self.webui.find_local_streamer_avatar_file, self.webui.find_local_streamer_banner_file):
            self.assertEqual(find("lunarlab")[0], self.webui.safe_join(config.BASE_DIR, "lunarlab"))
            for name in ("x\\..\\files", "x/../files", "..", ""):
                self.assertIsNone(find(name), name)


class SessionTests(AppApiBase):
    def test_logout_after_the_session_ended_leads_to_the_login(self):
        client = self.client()
        response = client.post("/logout", data={"csrf_token": "old"})
        self.assertEqual(response.status_code, 302)
        self.assertIn("/login", response.headers["Location"])
        # A running session is still protected against foreign pages.
        self.assertEqual(self.client("anna").post("/logout", data={"csrf_token": "old"}).status_code, 403)

    def test_deactivated_account_can_open_the_login_page(self):
        client = self.client("anna")
        database.set_user_active("anna", False)
        self.assertEqual(client.get("/login").status_code, 200)

    def test_cookie_of_a_deleted_account_does_not_open_its_successor(self):
        client = self.client("anna")
        self.assertEqual(client.get("/api/app/channels").status_code, 200)
        with client.session_transaction() as sess:
            sess["login_time"] = time.time() - 3600
        database.delete_user("anna")
        self.webui.save_user("anna", generate_password_hash("App-Test-Pass-2"), role="viewer")
        self.assertEqual(client.get("/api/app/channels").status_code, 401)

    def test_admin_stays_signed_in_after_renaming_the_own_account(self):
        self.webui.save_user("boss", generate_password_hash("App-Test-Pass-1"), role="admin")
        client = self.client("boss", "admin")
        response = client.put("/api/admin/users/boss", json={"new_name": "chief"}, headers=TOKEN)
        self.assertEqual(response.status_code, 200, response.get_data(as_text=True)[:300])
        self.assertIsNone(database.get_user("boss"))
        with client.session_transaction() as sess:
            self.assertEqual(sess.get("username"), "chief")
        self.assertEqual(client.get("/api/app/channels").status_code, 200)


class PasswordTests(AppApiBase):
    def test_outer_spaces_belong_to_the_password(self):
        response = self.admin().put("/api/admin/users/anna", json={"password": "  Spaced-Pass-1 "}, headers=TOKEN)
        self.assertEqual(response.status_code, 200)
        stored = database.get_user("anna")["password_hash"]
        self.assertTrue(check_password_hash(stored, "  Spaced-Pass-1 "))
        self.assertFalse(check_password_hash(stored, "Spaced-Pass-1"))

    def test_blanks_alone_leave_the_password_unchanged(self):
        before = database.get_user("anna")["password_hash"]
        response = self.admin().put("/api/admin/users/anna", json={"password": "   "}, headers=TOKEN)
        self.assertEqual(response.status_code, 200)
        self.assertEqual(database.get_user("anna")["password_hash"], before)


class BanTests(AppApiBase):
    def setUp(self):
        super().setUp()
        self.bans = {}
        for name, value in (("ban_ip", lambda ip, ttl_sec=0: self.bans.update({ip: ttl_sec})),
                            ("unban_ip", lambda ip: self.bans.pop(ip, None))):
            patcher = mock.patch.object(self.webui, name, side_effect=value)
            patcher.start()
            self.addCleanup(patcher.stop)

    def post(self, path, own="203.0.113.5"):
        with mock.patch.object(self.webui, "get_client_ip", return_value=own):
            return self.admin().post(path, headers=TOKEN)

    def test_admin_cannot_lock_out_the_own_address(self):
        self.assertIn("error=", self.post("/admin/ban/203.0.113.5").headers["Location"])
        self.assertIn("error=", self.post("/admin/ban/2001:db8::7", own="2001:db8::9").headers["Location"])
        self.assertEqual(self.bans, {})

    def test_other_addresses_are_banned_for_good(self):
        self.assertIn("msg=", self.post("/admin/ban/198.51.100.7").headers["Location"])
        self.assertEqual(self.bans, {"198.51.100.7": 0})

    def test_a_banned_network_can_be_unbanned(self):
        self.bans["2001:db8::/64"] = 60
        self.assertEqual(self.post("/admin/unban/2001:db8::/64").status_code, 302)
        self.assertEqual(self.bans, {})


class UnbanTests(AppApiBase):
    def test_an_unbanned_address_may_log_in_again(self):
        ip, net = "2001:db8::7", "2001:db8::/64"
        now = time.time()
        conn = database.get_db()
        try:
            for address in (net, "198.51.100.7"):
                conn.execute("INSERT INTO login_attempts (ip, ts) VALUES (?, ?)", (address, now))
                conn.execute("INSERT INTO login_user_attempts (username, net, ts) VALUES ('anna', ?, ?)",
                             (address, now))
            conn.commit()
        finally:
            conn.close()
        self.webui.ban_ip(ip)
        self.webui.unban_ip(ip)
        conn = database.get_db()
        try:
            self.assertEqual(conn.execute("SELECT COUNT(*) FROM bans").fetchone()[0], 0)
            for table, column in (("login_attempts", "ip"), ("login_user_attempts", "net")):
                rows = [row[0] for row in conn.execute(f"SELECT {column} FROM {table}")]
                self.assertEqual(rows, ["198.51.100.7"], table)
        finally:
            conn.close()


if __name__ == "__main__":
    unittest.main()
