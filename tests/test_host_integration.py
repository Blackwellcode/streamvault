"""Behaviour that depends on the host: database file mode, time zone, service
restart from the admin area and the age limit of Twitch webhooks."""

from __future__ import annotations

import os
import stat
import subprocess
import sys
import tempfile
import time
import unittest
from datetime import datetime, timedelta, timezone
from pathlib import Path
from unittest import mock
from zoneinfo import ZoneInfo

try:
    from test_recorder_reliability import IsolatedBaseTest
except ImportError:  # run as tests.test_host_integration
    from tests.test_recorder_reliability import IsolatedBaseTest

from core import database, twitch_eventsub, user_traffic  # noqa: E402

SUMMER = datetime(2026, 7, 1, 22, 30, tzinfo=timezone.utc).timestamp()


class DatabaseModeTests(IsolatedBaseTest):
    @unittest.skipUnless(os.name == "posix", "POSIX file modes")
    def test_new_and_existing_files_are_private(self):
        path = self.base / "streamvault.db"
        os.chmod(path, 0o644)
        conn = database.get_db()
        try:
            conn.execute("CREATE TABLE mode_probe (x)")
            conn.commit()
            for name in (path, f"{path}-wal", f"{path}-shm"):
                self.assertEqual(stat.S_IMODE(os.stat(name).st_mode), 0o600, name)
        finally:
            conn.close()
        with mock.patch.dict(os.environ, {"VOD_BASE_DIR": str(self.base / "fresh")}):
            previous = os.umask(0o022)
            try:
                database.get_db().close()
            finally:
                os.umask(previous)
        self.assertEqual(stat.S_IMODE(os.stat(self.base / "fresh" / "streamvault.db").st_mode), 0o600)

    def test_all_three_files_are_restricted(self):
        path = str(self.base / "probe.db")
        for suffix in ("", "-wal", "-shm"):
            (self.base / f"probe.db{suffix}").touch()
        with mock.patch.object(database, "_POSIX", True), \
                mock.patch.object(database.os, "stat", return_value=mock.Mock(st_mode=0o100644)), \
                mock.patch.object(database.os, "chmod") as chmod:
            database._restrict_db_files(path)
        self.assertEqual([call.args for call in chmod.call_args_list],
                         [(path, 0o600), (f"{path}-wal", 0o600), (f"{path}-shm", 0o600)])

    def test_failure_is_logged_once_and_the_database_still_opens(self):
        with mock.patch.object(database, "_POSIX", True), \
                mock.patch.object(database, "_DB_MODE_WARNED", set()), \
                mock.patch.object(database.os, "chmod", side_effect=PermissionError("not owner")), \
                mock.patch.object(database.stat, "S_IMODE", return_value=0o644):
            with self.assertLogs(database.logger, level="WARNING") as logs:
                database.get_db().close()
            self.assertIn("not owner", logs.output[0])
            with self.assertNoLogs(database.logger, level="WARNING"):
                database._restrict_db_files(str(self.base / "streamvault.db"))


class TimeZoneTests(unittest.TestCase):
    def setUp(self):
        warned = mock.patch.object(database, "_TZ_WARNED", set())
        warned.start()
        self.addCleanup(warned.stop)

    def _day(self, tz):
        with mock.patch.dict(os.environ, {"TZ": tz}):
            return database.traffic_day_key(SUMMER)

    def test_tz_variable_decides_the_day(self):
        self.assertEqual(self._day("America/New_York"), "2026-07-01")
        self.assertEqual(self._day("Asia/Tokyo"), "2026-07-02")
        self.assertEqual(self._day(":Asia/Tokyo"), "2026-07-02")

    def test_without_a_valid_tz_the_system_zone_is_used(self):
        for value in ("", "Not/AZone", "../etc/passwd"):
            with self.subTest(tz=value), mock.patch.dict(os.environ, {"TZ": value}), \
                    mock.patch("builtins.open", mock.mock_open()), \
                    mock.patch.object(database, "ZoneInfo", wraps=ZoneInfo) as zone:
                zone.from_file.side_effect = None
                zone.from_file.return_value = ZoneInfo("Asia/Tokyo")
                self.assertEqual(database.local_datetime(SUMMER).utcoffset(), timedelta(hours=9))

    def test_an_unknown_tz_is_reported_once(self):
        with self.assertLogs(database.logger, level="WARNING") as logs:
            self._day("Not/AZone")
            self._day("Not/AZone")
        self.assertEqual(len(logs.output), 1)

    def test_utc_is_the_last_resort(self):
        class NoLocalTime(datetime):
            @classmethod
            def fromtimestamp(cls, ts, tz=None):
                if tz is None:
                    raise OSError("no local time")
                return datetime.fromtimestamp(ts, tz)

        with mock.patch.object(database, "_configured_zone", return_value=None), \
                mock.patch.object(database, "datetime", NoLocalTime):
            self.assertEqual(database.local_datetime(SUMMER).utcoffset(), timedelta(0))

    def test_traffic_overview_uses_the_same_zone(self):
        now = SUMMER + 40 * 86400
        with mock.patch.dict(os.environ, {"TZ": "Asia/Tokyo"}):
            self.assertEqual(user_traffic.format_when(SUMMER, now=now), "2026-07-02")


class RestartTests(IsolatedBaseTest):
    def setUp(self):
        super().setUp()
        from WEBUI import webui
        self.webui = webui

    def _restart(self, supervisor=None, systemd=False):
        """Run the restart with fake service managers; returns (message, commands)."""
        commands = []

        def run(cmd, **_kwargs):
            commands.append(cmd)
            if cmd[0] == "systemctl":
                if not systemd:
                    raise FileNotFoundError("systemctl")
                return subprocess.CompletedProcess(cmd, 0, "LoadState=loaded\n", "")
            if supervisor is None:
                raise FileNotFoundError("supervisorctl")
            return subprocess.CompletedProcess(cmd, *supervisor)

        with self.webui.app.test_request_context("/"), \
                mock.patch.object(self.webui.subprocess, "run", side_effect=run):
            return str(self.webui.restart_recorder_services()), commands

    def test_container_restarts_the_shipped_programs(self):
        conf = (self._repo() / "docker-worker.conf").read_text(encoding="utf-8")
        for program in self.webui.RESTART_PROGRAMS:
            self.assertIn(f"[program:{program}]", conf)
        self.assertNotIn("[group:", conf)
        output = "recorder: stopped\nrecorder: started\nworker: ERROR (not running)\nworker: started\n"
        message, commands = self._restart((0, output, ""))
        self.assertEqual(message, "")
        self.assertEqual(commands[-1], ["supervisorctl", "restart", "recorder", "worker"])

    def test_error_with_exit_code_zero_is_not_success(self):
        with self.assertLogs(level="ERROR"):
            message, _ = self._restart((0, "recorder: started\nworker: ERROR (no such process)\n", ""))
        self.assertEqual(message, "Restart failed.")

    def test_missing_service_manager(self):
        with self.assertLogs(level="ERROR"):
            message, _ = self._restart()
        self.assertEqual(message, "Restart failed.")

    def test_systemd_install_names_the_command(self):
        message, commands = self._restart(systemd=True)
        self.assertIn("sudo streamvault restart recorder", message)
        self.assertEqual([cmd[0] for cmd in commands], ["systemctl"])
        self.assertIn("streamvault-recorder.service", commands[0])
        self.assertIn("streamvault-recorder.service", (self._repo() / "install.sh").read_text(encoding="utf-8"))

    @staticmethod
    def _repo():
                return Path(__file__).resolve().parents[1]


class XAccelSettingTests(unittest.TestCase):
    """An explicit setting wins; the Nginx site is only consulted without one."""

    def _detect(self, value):
        from WEBUI import webui
        site = "location /_protected/ { internal; } location / { proxy_pass http://app; }"
        with mock.patch.dict(os.environ, {"VOD_USE_X_ACCEL": value}), \
                mock.patch.object(webui.os.path, "isfile", return_value=True), \
                mock.patch("builtins.open", mock.mock_open(read_data=site)):
            return webui.detect_x_accel()

    def test_setting_and_detection(self):
        for value, expected in (("false", False), ("0", False), ("true", True), ("", True)):
            with self.subTest(value=value):
                self.assertIs(self._detect(value), expected)


class XAccelForeignSiteTests(unittest.TestCase):
    def test_site_file_in_another_encoding_does_not_break_the_start(self):
        from WEBUI import webui
        with tempfile.TemporaryDirectory() as tmp:
            site = Path(tmp) / "site"
            site.write_bytes("# Gr\u00f6\u00dfe\nlocation /_protected/ {} proxy_pass x;".encode("latin-1"))
            with mock.patch.dict(os.environ, {"VOD_USE_X_ACCEL": ""}), \
                    mock.patch.object(webui.glob, "glob", return_value=[str(site)]), \
                    mock.patch.object(webui.os.path, "isfile", side_effect=lambda p: p == str(site)):
                self.assertIs(webui.detect_x_accel(), True)


class EventSubStateTests(IsolatedBaseTest):
    """The webhook (WebUI) and the recorder are separate processes."""

    def _elsewhere(self, code):
        env = {**os.environ, "VOD_BASE_DIR": str(self.base), "RECORDINGS_BASE_DIR": str(self.base)}
        subprocess.run([sys.executable, "-c", "from core import twitch_eventsub as es\n" + code],
                       cwd=Path(__file__).resolve().parents[1], env=env, check=True, timeout=60)

    def test_change_from_another_process_is_seen(self):
        twitch_eventsub.set_live_status(login="demo", user_id="1", live=True)
        self.assertIs(twitch_eventsub.is_live("demo"), True)
        self._elsewhere("es.set_live_status(login='demo', user_id='1', live=False)\n"
                        "es.set_live_status(login='other', user_id='2', live=True)")
        self.assertIs(twitch_eventsub.is_live("demo"), False)
        twitch_eventsub.set_live_status(login="third", live=True)
        self.assertIs(twitch_eventsub.is_live("other"), True)

    def test_live_expires_when_the_offline_message_is_lost(self):
        twitch_eventsub.set_live_status(login="demo", live=True)
        later = time.time() + twitch_eventsub.LIVE_TRUST_SEC + 1
        with mock.patch.object(twitch_eventsub.time, "time", return_value=later):
            self.assertIsNone(twitch_eventsub.is_live("demo"))

    def test_command_reports_missing_settings_and_failures(self):
        with mock.patch("sys.stderr"), mock.patch("builtins.print"):
            self.assertEqual(twitch_eventsub.main([]), 2)
            with mock.patch.object(twitch_eventsub, "enabled", return_value=False):
                self.assertEqual(twitch_eventsub.main(["demo"]), 1)
            for offline, code in (({"data": []}, 0), (None, 1)):
                with mock.patch.object(twitch_eventsub, "enabled", return_value=True), \
                        mock.patch.object(twitch_eventsub, "create_stream_subscriptions",
                                          return_value={"online": {"data": []}, "offline": offline}):
                    self.assertEqual(twitch_eventsub.main(["demo"]), code)


class UnknownTaskTests(IsolatedBaseTest):
    def test_only_unknown_types_fail(self):
        ids = [database.add_task(kind, {"probe": kind}) for kind in ("thumbnail", "from_the_future")]
        database.fail_unknown_tasks({"thumbnail"})
        conn = database.get_db()
        try:
            found = [conn.execute("SELECT status FROM tasks WHERE id=?", (i,)).fetchone()[0] for i in ids]
            conn.execute("DELETE FROM tasks WHERE id IN (?, ?)", ids)
            conn.commit()
        finally:
            conn.close()
        self.assertEqual(found, ["pending", "failed"])

    def test_worker_drops_unknown_types_and_keeps_waiting_ones(self):
        from core import redis_client
        from recorder import worker

        class Stop(BaseException):
            """Leaves the endless worker loop."""

        unknown = database.add_task("from_the_future", {})
        items = [{"id": 901, "type": "from_the_future"}, {"id": 902, "type": "remux_vod", "payload": {}}]
        idle = {name: mock.DEFAULT for name in ("check_storage_alert", "cleanup_old_tasks", "storage_tick",
                                                "cleanup_stale_thumbnail_locks", "backfill_missing_thumbnails")}
        with mock.patch.multiple(worker, **idle) as jobs, \
                mock.patch.object(worker, "_types_with_capacity", return_value=["thumbnail"]), \
                mock.patch.object(worker.time, "sleep"), \
                mock.patch.object(redis_client, "dequeue_task", side_effect=[*items, Stop]), \
                mock.patch.object(redis_client, "enqueue_task") as enqueue:
            for name, job in jobs.items():
                job.__name__ = name
            with self.assertRaises(Stop), self.assertLogs(level="WARNING") as logs:
                worker.main()
        enqueue.assert_called_once_with("remux_vod", {}, 902)
        self.assertIn("unknown type", "\n".join(logs.output))
        conn = database.get_db()
        try:
            status = conn.execute("SELECT status FROM tasks WHERE id=?", (unknown,)).fetchone()[0]
        finally:
            conn.close()
        self.assertEqual(status, "failed")


class EventSubAgeTests(unittest.TestCase):
    def _verify(self, timestamp, **env):
        signature = twitch_eventsub.build_signature_header(
            secret="s3cret", message_id="m1", timestamp=timestamp, body=b"{}")
        with mock.patch.dict(os.environ, env):
            if not env:
                os.environ.pop("TWITCH_EVENTSUB_MAX_AGE_SEC", None)
            return twitch_eventsub.verify_webhook_signature(
                secret="s3cret", message_id="m1", timestamp=timestamp, body=b"{}", signature_header=signature)

    @staticmethod
    def _stamp(age_sec, fraction=".123456789"):
        sent = datetime.now(timezone.utc) - timedelta(seconds=age_sec)
        return sent.strftime("%Y-%m-%dT%H:%M:%S") + fraction + "Z"

    def test_recent_messages_pass(self):
        self.assertTrue(self._verify(self._stamp(5)))
        self.assertTrue(self._verify(self._stamp(5, "")))

    def test_old_and_future_messages_are_rejected_by_default(self):
        for age in (700, -700):
            with self.subTest(age=age), self.assertLogs(twitch_eventsub.logger, level="WARNING"):
                self.assertFalse(self._verify(self._stamp(age)))

    def test_limit_is_configurable(self):
        self.assertTrue(self._verify(self._stamp(700), TWITCH_EVENTSUB_MAX_AGE_SEC="900"))
        self.assertTrue(self._verify(self._stamp(7000), TWITCH_EVENTSUB_MAX_AGE_SEC="0"))
        with self.assertLogs(twitch_eventsub.logger, level="WARNING"):
            self.assertFalse(self._verify(self._stamp(700), TWITCH_EVENTSUB_MAX_AGE_SEC="soon"))

    def test_unreadable_timestamps_are_rejected(self):
        for value in ("yesterday", "2026-13-01T00:00:00Z", "2026-01-01 00:00:00"):
            with self.subTest(value=value), self.assertLogs(twitch_eventsub.logger, level="WARNING"):
                self.assertFalse(self._verify(value, TWITCH_EVENTSUB_MAX_AGE_SEC="0"))


if __name__ == "__main__":
    unittest.main()
