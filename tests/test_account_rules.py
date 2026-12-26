"""Rules around accounts, sessions, passwords and bans that must hold on the real routes."""

from __future__ import annotations

import time
import unittest
from unittest import mock

try:
    from test_app_api import AppApiBase
except ImportError:  # run as tests.test_account_rules
    from tests.test_app_api import AppApiBase

from werkzeug.security import check_password_hash, generate_password_hash  # noqa: E402

from core import database  # noqa: E402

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


class SessionTests(AppApiBase):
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


if __name__ == "__main__":
    unittest.main()
