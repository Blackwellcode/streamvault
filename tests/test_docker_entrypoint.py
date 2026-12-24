"""Start script of the all-in-one image, run with stubs instead of the container's programs."""

from __future__ import annotations

import os
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SH = shutil.which("sh") if os.name == "posix" else None

STUBS = {
    "id": "echo 1000",
    "usermod": "exit 0",
    "chown": "exit 0",
    "install": "exit 0",
    "nginx": '[ ! -e "$STREAMVAULT_REALIP_CONF" ] || ! grep -q "/33;" "$STREAMVAULT_REALIP_CONF"',
    "supervisord": 'echo "STARTED user=$VOD_USER pass=$VOD_PASS key=$VOD_SECRET_KEY"',
}


@unittest.skipUnless(SH, "needs a POSIX shell")
class DockerEntrypointTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory(prefix="sv-entry-")
        self.addCleanup(tmp.cleanup)
        self.base = Path(tmp.name)
        self.config = self.base / "config"
        self.data = self.base / "data"
        self.realip = self.base / "realip.conf"
        stubs = self.base / "bin"
        self.data.mkdir()
        stubs.mkdir()
        for name, body in STUBS.items():
            stub = stubs / name
            stub.write_text(f"#!/bin/sh\n{body}\n", encoding="utf-8")
            stub.chmod(0o755)
        self.path = f"{stubs}{os.pathsep}{os.environ['PATH']}"

    def _start(self, **extra):
        env = {
            "PATH": self.path,
            "APP_UID": "1000",
            "VOD_BASE_DIR": str(self.data),
            "STREAMVAULT_CONFIG_DIR": str(self.config),
            "STREAMVAULT_REALIP_CONF": str(self.realip),
            **extra,
        }
        return subprocess.run(
            [SH, str(ROOT / "docker" / "entrypoint.sh")], capture_output=True, text=True, env=env, timeout=30
        )

    def test_first_start_generates_and_keeps_credentials(self):
        first = self._start()
        self.assertEqual(first.returncode, 0, first.stderr)
        password = (self.config / "password").read_text(encoding="utf-8")
        self.assertEqual(len(password), 32)
        self.assertIn(f"pass={password} ", first.stdout)
        self.assertIn("first sign-in", first.stdout)
        (self.data / "streamvault.db").touch()
        self.assertEqual(self._start().stdout, first.stdout)

    def test_existing_database_gets_no_misleading_password(self):
        (self.data / "streamvault.db").touch()
        result = self._start()
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("existing database found", result.stdout)
        self.assertNotIn("generated password", result.stdout)
        self.assertFalse((self.config / "password").exists())
        self.assertRegex(result.stdout, r"pass=[0-9a-f]{32} ")

    def test_database_of_an_earlier_version_is_taken_over(self):
        for suffix in ("", "-wal", "-shm"):
            (self.data / f"streamrecorder.db{suffix}").write_text(f"old{suffix}", encoding="utf-8")
        result = self._start()
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("existing database found", result.stdout)
        self.assertEqual(
            {path.name: path.read_text(encoding="utf-8") for path in self.data.iterdir()},
            {"streamvault.db": "old", "streamvault.db-wal": "old-wal", "streamvault.db-shm": "old-shm"},
        )

    def test_current_database_is_never_replaced(self):
        (self.data / "streamrecorder.db").write_text("old", encoding="utf-8")
        (self.data / "streamvault.db").write_text("current", encoding="utf-8")
        self.assertEqual(self._start().returncode, 0)
        self.assertEqual((self.data / "streamvault.db").read_text(encoding="utf-8"), "current")
        self.assertEqual((self.data / "streamrecorder.db").read_text(encoding="utf-8"), "old")

    def test_given_password_is_used_unchanged(self):
        result = self._start(VOD_USER="rescue", VOD_PASS="chosen", VOD_SECRET_KEY="k")
        self.assertIn("STARTED user=rescue pass=chosen key=k", result.stdout)
        self.assertEqual(list(self.config.iterdir()), [])

    def test_root_and_invalid_user_ids_are_refused(self):
        for uid in ("0", "00", "000", "", "-1", "abc", "1 0"):
            with self.subTest(uid=uid):
                result = self._start(APP_UID=uid)
                self.assertEqual(result.returncode, 64, result.stdout)
                self.assertNotIn("STARTED", result.stdout)

    def test_trusted_proxy_becomes_an_nginx_setting(self):
        self.assertEqual(self._start(TRUSTED_PROXY="10.0.0.0/8, fd00::/8").returncode, 0)
        lines = self.realip.read_text(encoding="utf-8").splitlines()
        self.assertEqual(lines[:2], ["set_real_ip_from 10.0.0.0/8;", "set_real_ip_from fd00::/8;"])
        self.assertIn("real_ip_header X-Forwarded-For;", lines)
        self.assertEqual(self._start().returncode, 0)
        self.assertFalse(self.realip.exists(), "a removed setting must not stay active")

    def test_trusted_proxy_cannot_inject_nginx_directives(self):
        for value in ("10.0.0.1; include /etc/passwd", "10.0.0.1\n}", "$(id)", "*"):
            with self.subTest(value=value):
                result = self._start(TRUSTED_PROXY=value)
                self.assertEqual(result.returncode, 64)
                self.assertFalse(self.realip.exists())

    def test_value_rejected_by_nginx_stops_the_start(self):
        result = self._start(TRUSTED_PROXY="10.0.0.0/33")
        self.assertEqual(result.returncode, 64)
        self.assertIn("TRUSTED_PROXY", result.stderr)
        self.assertNotIn("STARTED", result.stdout)
        self.assertFalse(self.realip.exists())


if __name__ == "__main__":
    unittest.main()
