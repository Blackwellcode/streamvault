"""Deployment script guards: never cut active recordings, never leak data into the code tree."""

from __future__ import annotations

import os
import re
import select
import shutil
import sqlite3
import subprocess
import tempfile
import time
import unittest
from pathlib import Path
from unittest import mock

os.environ.setdefault("VOD_USER", "vaultadmin")
os.environ.setdefault("VOD_PASS", "VaultTestPass123!")

ROOT = Path(__file__).resolve().parents[1]
BASH = shutil.which("bash") if os.name == "posix" else None


ROOT_BY_SUDO = bool(BASH and shutil.which("runuser") and shutil.which("sudo")
                    and subprocess.run(["sudo", "-n", "true"], capture_output=True).returncode == 0)
ROOT_SCRIPTS = ("install.sh", "bin/streamvault", "scripts/streamvault_vps.sh")


def _runuser_function():
    text = (ROOT / "bin" / "streamvault").read_text(encoding="utf-8")
    return re.search(r"(?ms)^runuser\(\) \{.*?^\}$", text).group(0)


def _cli_functions():
    """bin/streamvault without its dispatch block, so the helpers can be sourced."""
    text = (ROOT / "bin" / "streamvault").read_text(encoding="utf-8")
    return text.split("# Subcommand dispatch", 1)[0]


@unittest.skipUnless(BASH, "needs bash on a POSIX host")
class CliRecordingGuardTests(unittest.TestCase):
    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory(prefix="sv-cli-")
        self.addCleanup(self._tmp.cleanup)
        self.base = Path(self._tmp.name) / "data"
        (self.base / "chan").mkdir(parents=True)
        self.env_file = Path(self._tmp.name) / "env"
        self.env_file.write_text(f"VOD_BASE_DIR={self.base}\n", encoding="utf-8")

    def _guard(self, force):
        script = _cli_functions() + f"\nguard_recordings {force}\necho passed\n"
        env = dict(os.environ, STREAMVAULT_ENV=str(self.env_file), STREAMVAULT_DIR=str(ROOT))
        return subprocess.run([BASH, "-c", script], capture_output=True, text=True, env=env, timeout=30)

    def test_fresh_part_file_blocks_restart(self):
        (self.base / "chan" / "rec.mp4.part").write_bytes(b"x")
        result = self._guard(0)
        self.assertEqual(result.returncode, 1, result.stdout + result.stderr)
        self.assertIn("rec.mp4.part", result.stdout + result.stderr)
        self.assertNotIn("passed", result.stdout)

    def test_force_overrides_the_guard(self):
        (self.base / "chan" / "rec.mp4.part").write_bytes(b"x")
        result = self._guard(1)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("passed", result.stdout)

    def test_stale_part_file_does_not_block(self):
        part = self.base / "chan" / "old.mp4.part"
        part.write_bytes(b"x")
        old = time.time() - 600
        os.utime(part, (old, old))
        result = self._guard(0)
        self.assertEqual(result.returncode, 0, result.stderr)

    @unittest.skipIf(hasattr(os, "geteuid") and os.geteuid() == 0, "root reads every directory")
    def test_unreadable_archive_fails_closed(self):
        locked = self.base / "locked"
        locked.mkdir()
        os.chmod(locked, 0)
        self.addCleanup(os.chmod, locked, 0o755)
        result = self._guard(0)
        self.assertEqual(result.returncode, 1, result.stdout + result.stderr)
        self.assertNotIn("passed", result.stdout)
        self.assertIn("for active recordings", result.stdout + result.stderr)
        forced = self._guard(1)
        self.assertEqual(forced.returncode, 0, forced.stderr)
        self.assertIn("passed", forced.stdout)

    def test_has_force_detects_flag(self):
        script = _cli_functions() + '\nhas_force restart --force\nhas_force restart webui\n'
        result = subprocess.run([BASH, "-c", script], capture_output=True, text=True, timeout=30)
        self.assertEqual(result.stdout.split(), ["1", "0"])

    @unittest.skipIf(hasattr(os, "geteuid") and os.geteuid() == 0, "root can read every file")
    def test_unreadable_configuration_asks_for_sudo(self):
        os.chmod(self.env_file, 0)
        env = dict(os.environ, STREAMVAULT_ENV=str(self.env_file), STREAMVAULT_DIR=str(ROOT), EDITOR="echo edited")
        for command in ("config", "check", "storage"):
            with self.subTest(command=command):
                result = subprocess.run([BASH, str(ROOT / "bin" / "streamvault"), command],
                                        capture_output=True, text=True, env=env, timeout=30)
                self.assertEqual(result.returncode, 1, result.stdout + result.stderr)
                self.assertIn("use sudo", result.stdout)
                self.assertNotIn("edited", result.stdout)


@unittest.skipUnless(BASH, "needs bash on a POSIX host")
class RecordingGuardLibTests(unittest.TestCase):
    """scripts/recording-guard.sh, shared by install.sh, bin/streamvault and the VPS script."""

    def _rc(self, base, force):
        script = f'source "{ROOT / "scripts" / "recording-guard.sh"}"; sv_recording_guard "{base}" {force}'
        return subprocess.run([BASH, "-c", script], capture_output=True, text=True, timeout=30).returncode

    def test_return_codes(self):
        with tempfile.TemporaryDirectory() as tmp:
            base = Path(tmp)
            (base / "chan").mkdir()
            self.assertEqual(self._rc(base, 0), 0)
            self.assertEqual(self._rc(base / "missing", 0), 0)
            (base / "chan" / "rec.mp4.part").write_bytes(b"x")
            self.assertEqual(self._rc(base, 0), 1)
            self.assertEqual(self._rc(base, 1), 0)
            if not (hasattr(os, "geteuid") and os.geteuid() == 0):
                locked = base / "locked"
                locked.mkdir()
                os.chmod(locked, 0)
                try:
                    self.assertEqual(self._rc(base, 0), 2)
                    self.assertEqual(self._rc(base, 1), 0)
                finally:
                    os.chmod(locked, 0o755)

    def test_installer_aborts_when_the_archive_cannot_be_scanned(self):
        text = (ROOT / "install.sh").read_text(encoding="utf-8")
        block = text.split('if [[ "${GUARD_RC}" == "2" ]]; then', 1)[1].split("elif", 1)[0]
        self.assertIn("exit 1", block)


@unittest.skipUnless(BASH and shutil.which("rsync") and shutil.which("tar"), "needs bash, rsync and tar")
class VpsSnapshotTests(unittest.TestCase):
    def test_snapshot_uses_the_shared_exclude_list(self):
        with tempfile.TemporaryDirectory() as tmp:
            src = Path(tmp) / "app"
            for rel in ("WEBUI/webui.py", "core/config.py", "data/streamvault.db", ".env", ".env.local",
                        ".venv/bin/python", "logs/webui.log", "x.sqlite3", ".meta/secret_key.txt",
                        ".hls/a.ts", ".git/HEAD", "chan/rec.mp4.part"):
                path = src / rel
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text("x", encoding="utf-8")
            archive = Path(tmp) / "snap.tgz"
            script = (f'source "{ROOT / "scripts" / "streamvault_vps.sh"}"; as_service() {{ "$@"; }}; '
                      f'snapshot_code "{src}" "{archive}"')
            result = subprocess.run([BASH, "-c", script], capture_output=True, text=True, timeout=60)
            self.assertEqual(result.returncode, 0, result.stderr)
            listing = subprocess.run(["tar", "-tzf", str(archive)], capture_output=True, text=True,
                                     check=True).stdout.split()
        files = sorted(name[2:] if name.startswith("./") else name
                       for name in listing if not name.endswith("/"))
        self.assertEqual(files, ["WEBUI/webui.py", "core/config.py"])


@unittest.skipUnless(BASH, "needs bash")
class VpsOptionalServiceTests(unittest.TestCase):
    def test_installed_livebot_counts_in_every_state(self):
        vps = (ROOT / "scripts" / "streamvault_vps.sh").as_posix()
        for line, rc, listed in (("livebot   RUNNING", 0, True), ("livebot   FATAL", 3, True),
                                 ("livebot   STOPPED", 3, True), ("livebot: ERROR (no such process)", 4, False)):
            script = (f'source "{vps}"; detect_supervisor() {{ echo supervisor; }}; '
                      f'supervisorctl() {{ echo "{line}"; return {rc}; }}; '
                      'add_optional_services; echo "${SERVICES[*]}"')
            result = subprocess.run([BASH, "-c", script], capture_output=True, text=True, timeout=60)
            with self.subTest(line=line):
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertEqual("livebot" in result.stdout.split(), listed)


class EarlierDatabaseNameTests(unittest.TestCase):
    """Updates from 0.3.0 must not start with an empty database."""

    def test_existing_database_is_opened_under_its_old_name(self):
        from core import config, database

        with tempfile.TemporaryDirectory() as tmp, mock.patch.dict(os.environ, {"VOD_BASE_DIR": tmp}):
            old = os.path.join(tmp, "streamrecorder.db")
            conn = sqlite3.connect(old)
            conn.execute("CREATE TABLE kept (id INTEGER)")
            conn.commit()
            conn.close()
            conn = database.get_db()
            try:
                self.assertEqual(conn.execute("SELECT COUNT(*) FROM kept").fetchone()[0], 0)
            finally:
                conn.close()
            self.assertFalse(os.path.exists(os.path.join(tmp, "streamvault.db")))
            self.assertEqual(config.database_path(tmp), old)

    def test_new_name_wins_and_is_the_default(self):
        from core import config

        with tempfile.TemporaryDirectory() as tmp:
            new = os.path.join(tmp, "streamvault.db")
            self.assertEqual(config.database_path(tmp), new)
            for name in ("streamvault.db", "streamrecorder.db"):
                Path(tmp, name).touch()
            self.assertEqual(config.database_path(tmp), new)


class InstallerStaticTests(unittest.TestCase):
    """Text-level checks for install.sh; the script itself only runs on a server as root."""

    @classmethod
    def setUpClass(cls):
        cls.text = (ROOT / "install.sh").read_text(encoding="utf-8")

    def test_nginx_test_failure_aborts(self):
        self.assertNotIn("|| true\nfi", self.text.split("nginx -t", 1)[1][:200])
        self.assertIn("if ! nginx -t; then", self.text)

    def test_copy_excludes_runtime_data(self):
        # One list for install.sh and streamvault_vps.sh (scripts/deploy-excludes.txt).
        excludes = (ROOT / "scripts" / "deploy-excludes.txt").read_text(encoding="utf-8").split()
        for pattern in ("*.db", "/demo-data/", "/files/", "/data/", "/.env"):
            with self.subTest(pattern=pattern):
                self.assertIn(pattern, excludes)
        self.assertIn('rsync -a --exclude-from="${EXCLUDES_FILE}"', self.text)
        vps = (ROOT / "scripts" / "streamvault_vps.sh").read_text(encoding="utf-8")
        self.assertIn('CODE_EXCLUDES=(--exclude-from="$EXCLUDES_FILE")', vps)
        self.assertNotIn('cp -ru "${SCRIPT_DIR}"/*', self.text)

    @unittest.skipUnless(shutil.which("rsync") and os.name == "posix", "needs rsync")
    def test_exclude_list_keeps_runtime_data_out_of_a_copy(self):
        with tempfile.TemporaryDirectory() as tmp:
            src, dst = Path(tmp) / "src", Path(tmp) / "dst"
            for rel in ("WEBUI/webui.py", "core/config.py", "scripts/demo_seed.py", "data/streamvault.db",
                        "demo-data/x/vod.mp4", "files/up.pdf", ".env", "local.db", "core/x.db-wal",
                        "chan/rec.mp4.part", ".venv/bin/python", "core/__pycache__/c.pyc"):
                path = src / rel
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text("x", encoding="utf-8")
            subprocess.run(["rsync", "-a", f"--exclude-from={ROOT / 'scripts' / 'deploy-excludes.txt'}",
                            f"{src}/", f"{dst}/"], check=True, timeout=60)
            copied = sorted(str(p.relative_to(dst)).replace(os.sep, "/") for p in dst.rglob("*") if p.is_file())
        self.assertEqual(copied, ["WEBUI/webui.py", "core/config.py", "scripts/demo_seed.py"])

    def test_git_runs_as_service_user(self):
        import re
        root_git = re.compile(r"^(cd \S+ && )?git (-C \S+ )?(pull|clone|fetch|checkout)\b")
        for line in self.text.splitlines():
            stripped = line.strip()
            if root_git.match(stripped):
                self.fail(f"git as root: {stripped}")
        self.assertIn('runuser -u "${SERVICE_USER}" -- git -C "${APP_DIR}" pull --ff-only', self.text)

    def test_root_never_writes_into_folders_of_the_service_user(self):
        """A link in there would lead root's copy or chown to any file of the system."""
        vps = (ROOT / "scripts" / "streamvault_vps.sh").read_text(encoding="utf-8")
        for name, text in (("install.sh", self.text), ("streamvault_vps.sh", vps)):
            for line in text.splitlines():
                with self.subTest(script=name, line=line.strip()):
                    if re.search(r"\brsync\b.*\bAPP_DIR\b", line):
                        self.assertRegex(line, r"runuser|as_service")
                    if re.match(r'\s*chown (-\w+ )?"\$', line):
                        self.assertRegex(line, r"-hR|\$tmp")
                    if re.match(r"\s*(chmod|install -d)\b", line):
                        self.assertNotRegex(line, r"DATA_DIR|LOG_DIR|RAMDISK_DIR|APP_DIR|VENV_DIR")
                    if re.search(r"\bsqlite3 \"", line):
                        self.assertIn("as_service sqlite3", line)
        self.assertIn('chown root:root "${INSTALL_DIR}"', self.text)
        # Python from the environment of the service user never runs as root.
        for line in vps.splitlines():
            if '"$PY" -' in line and not line.lstrip().startswith(("SV_ENV_FILE=", "TWITCH_BADGE_AUTO_SYNC=")):
                self.assertIn('as_service "$PY"', line)

    def test_root_never_runs_files_of_the_service_user(self):
        """The command and its helper are root-owned copies, not links into the app tree."""
        self.assertNotRegex(self.text, r"ln -s\S* .*bin/streamvault")
        self.assertNotRegex(self.text, r'(?m)^\s*(source|\.) "\$\{APP_DIR\}')
        self.assertIn('install -o root -g root -m 755 "${ROOT_SOURCE}/bin/streamvault" /usr/local/bin/streamvault',
                      self.text)
        command = (ROOT / "bin" / "streamvault").read_text(encoding="utf-8")
        # Neither the files nor the branch name may come from the service user's repository.
        self.assertRegex(command, r"(?m)^    refresh_cli$")
        downloads = re.findall(r'"\$RAW_URL/([^"]+)"', command)
        self.assertEqual(downloads, ["main/bin/streamvault", "main/scripts/recording-guard.sh"])
        self.assertNotRegex(command, r'install .*"\$\{?APP_DIR')

    @unittest.skipUnless(BASH, "needs bash")
    def test_programs_of_the_service_user_leave_the_terminal_of_root(self):
        for name in ROOT_SCRIPTS:
            text = (ROOT / name).read_text(encoding="utf-8")
            function = re.search(r"(?ms)^runuser\(\) \{.*?^\}$", text)
            with self.subTest(script=name):
                self.assertIsNotNone(function)
                self.assertEqual(function.group(0), _runuser_function(), "the three scripts share one function")
                self.assertNotIn("command runuser", text.replace(function.group(0), ""))
                # "command runuser" is replaced by a printer of its arguments.
                script = ("command() { printf '<%s>' \"$@\"; }\n" + function.group(0)
                          + "\nrunuser -u sv -- git -C '/a b' pull")
                result = subprocess.run([BASH, "-c", script], capture_output=True, text=True, timeout=60)
                self.assertEqual(result.stdout,
                                 '<runuser><-s></bin/sh><-c><exec "$@"><--><sv><sh><git><-C></a b><pull>',
                                 result.stderr)

    def run_on_a_terminal(self, body, answer=lambda output: None):
        """Run a script as root on a new terminal; returns all of its output."""
        import pty

        with tempfile.TemporaryDirectory() as tmp:
            script = Path(tmp) / "run.sh"
            script.write_text(f"set -euo pipefail\n{_runuser_function()}\ncd /\n{body}\n", encoding="utf-8")
            pid, terminal = pty.fork()
            if pid == 0:
                os.execvp("sudo", ["sudo", "-n", BASH, str(script)])
            output = b""
            while True:
                if not select.select([terminal], [], [], 90)[0]:
                    subprocess.run(["sudo", "-n", "kill", "-KILL", str(pid)], check=False)
                    self.fail(f"no more output: {output!r}")
                try:
                    chunk = os.read(terminal, 4096)
                except OSError:  # the terminal closes with its last program
                    break
                if not chunk:
                    break
                output += chunk
                reply = answer(output)
                if reply:
                    os.write(terminal, reply)
            os.waitpid(pid, 0)
            os.close(terminal)
        return output.decode()

    @unittest.skipUnless(ROOT_BY_SUDO, "needs Linux and sudo without a password")
    def test_redirected_programs_do_not_see_the_terminal_of_root(self):
        look = ("/usr/bin/python3 -c \"import os; print('sees', [os.isatty(n) for n in (0, 1, 2)]); "
                "os.open('/dev/tty', os.O_RDWR)\"")
        for redirect in ("2>/dev/null", "</dev/null", "| cat"):
            with self.subTest(redirect=redirect):
                text = self.run_on_a_terminal(
                    f"{{ runuser -u nobody -- {look}; }} {redirect} || true")
                self.assertIn("sees [False, False, False]", text)
                if redirect != "2>/dev/null":
                    self.assertRegex(text, r"OSError.*/dev/tty", "no way back to the terminal of root")
        text = self.run_on_a_terminal("x=$(runuser -u nobody -- sh -c 'echo out; echo err >&2; exit 7') "
                                      "|| echo \"exit $? $x\"")
        self.assertIn("err", text)
        self.assertIn("exit 7 out", text)
        self.assertIn("got input", self.run_on_a_terminal("runuser -u nobody -- sed 's/^/got /' <<<input"))

    @unittest.skipUnless(ROOT_BY_SUDO, "needs Linux and sudo without a password")
    def test_ctrl_c_ends_the_program_of_the_service_user(self):
        for number, redirect in enumerate(("", "2>/dev/null", "</dev/null")):
            seconds = f"30{number}.{os.getpid()}"

            def interrupt(output, sent=[]):  # noqa: B006 - remembers the key press of this round
                if b"started" in output and not sent:
                    sent.append(True)
                    return b"\x03"
                return None

            with self.subTest(redirect=redirect):
                begin = time.monotonic()
                self.run_on_a_terminal(
                    f"runuser -u nobody -- sh -c 'echo started; exec sleep {seconds}' {redirect}", interrupt)
                self.assertLess(time.monotonic() - begin, 20)
                left = subprocess.run(["pgrep", "-f", f"^sleep {seconds}$"], capture_output=True, text=True)
                self.assertEqual(left.stdout, "")

    @unittest.skipUnless(ROOT_BY_SUDO, "needs Linux and sudo without a password")
    def test_storage_commands_ask_on_a_terminal_of_their_own(self):
        import pty

        program = ("import getpass, os, sys; "
                   "print('child', os.getuid() != 0, os.ttyname(0) if os.isatty(0) else 'none', flush=True); "
                   "print('got', getpass.getpass('Secret: ') if os.isatty(1) else '-', flush=True); sys.exit(7)")
        with tempfile.TemporaryDirectory() as tmp:
            script = Path(tmp) / "run.sh"
            script.write_text(_cli_functions() + '\nSERVICE_USER=nobody\ncd /\necho "root $(tty)"\n'
                              f'as_service_user /usr/bin/python3 -c "{program}" || echo "exit $?"\n', encoding="utf-8")
            pid, terminal = pty.fork()
            if pid == 0:
                os.execvp("sudo", ["sudo", "-n", BASH, str(script)])
            output, answered = b"", False
            while True:
                if not select.select([terminal], [], [], 90)[0]:
                    subprocess.run(["sudo", "-n", "kill", "-KILL", str(pid)], check=False)
                    self.fail(f"no more output: {output!r}")
                try:
                    chunk = os.read(terminal, 4096)
                except OSError:  # the terminal closes with its last program
                    break
                if not chunk:
                    break
                output += chunk
                if not answered and b"Secret: " in output:
                    os.write(terminal, b"pass word\n")
                    answered = True
            os.waitpid(pid, 0)
            os.close(terminal)
            text = output.decode()
            root, child = re.search(r"root (/dev/\S+)", text), re.search(r"child True (/dev/\S+)", text)
            self.assertTrue(root and child, text)
            self.assertNotEqual(root.group(1), child.group(1))
            self.assertIn("got pass word", text)
            self.assertIn("exit 7", text)

            # Without a terminal, for example in a cron job, nothing asks and output stays as it is.
            result = subprocess.run(["sudo", "-n", BASH, str(script)], stdin=subprocess.DEVNULL,
                                    capture_output=True, text=True, timeout=60)
            self.assertIn("child True none\ngot -\nexit 7\n", result.stdout, result.stderr)

    @unittest.skipUnless(BASH and shutil.which("cmp"), "needs bash and cmp")
    def test_a_deploy_names_an_outdated_command(self):
        vps = (ROOT / "scripts" / "streamvault_vps.sh").as_posix()
        with tempfile.TemporaryDirectory() as tmp:
            app = Path(tmp) / "app"
            (app / "bin").mkdir(parents=True)
            (app / "scripts").mkdir()
            (app / "bin" / "streamvault").write_text("new", encoding="utf-8")
            (app / "scripts" / "recording-guard.sh").write_text("new", encoding="utf-8")
            cli, guard = Path(tmp) / "streamvault", Path(tmp) / "recording-guard.sh"
            for command, helper, warned in ((None, None, False), ("new", None, True), ("new", "new", False),
                                            ("old", "new", True), ("new", "old", True)):
                for path, content in ((cli, command), (guard, helper)):
                    if content is not None:
                        path.write_text(content, encoding="utf-8")
                script = (f'source "{vps}"; APP_DIR="{app.as_posix()}"; '
                          f'check_cli "{cli.as_posix()}" "{guard.as_posix()}"')
                result = subprocess.run([BASH, "-c", script], capture_output=True, text=True, timeout=60)
                with self.subTest(command=command, helper=helper):
                    self.assertEqual(result.returncode, 0, result.stderr)
                    self.assertEqual("install.sh" in result.stdout, warned)

    def test_the_installed_tree_is_not_a_source(self):
        """It belongs to the service user; root would install its scripts from there."""
        guard = self.text.index('"$(readlink -f "${SCRIPT_DIR}")/" == "$(readlink -m "${APP_DIR}")"/*')
        self.assertLess(guard, self.text.index('ROOT_SOURCE="${SCRIPT_DIR}"'))
        self.assertLess(guard, self.text.index("[1/8]"))

    def test_every_variable_is_set(self):
        """With "set -u" one forgotten assignment aborts half-way through an installation."""
        shell = {"BASH_SOURCE", "EUID", "HOME", "HOSTNAME", "PATH", "PWD", "UID", "USER", "SUDO_USER"}
        for name in ("install.sh", "bin/streamvault"):
            text = re.sub(r"(?m)^\s*#.*$", "", (ROOT / name).read_text(encoding="utf-8"))
            text = re.sub(r"\\\$", "", text)
            used = set(re.findall(r"\$\{?([A-Z][A-Z0-9_]+)(?![A-Z0-9_]|:-|:\+|-)", text))
            known = set(re.findall(r"\b([A-Z][A-Z0-9_]+)\+?=", text))
            known |= set(re.findall(r"\bfor ([A-Z][A-Z0-9_]+) in\b", text))
            known |= set(re.findall(r"\bread [^\n;|]*?\b([A-Z][A-Z0-9_]+)\b", text))
            with self.subTest(script=name):
                self.assertEqual(used - known - shell, set())

    def test_initial_password_is_not_printed(self):
        self.assertNotIn("Password: ${INITIAL_PASS}", self.text)

    @unittest.skipUnless(BASH, "needs bash on a POSIX host")
    def test_syntax(self):
        for script in ("install.sh", "bin/streamvault", "scripts/streamvault_vps.sh"):
            with self.subTest(script=script):
                result = subprocess.run([BASH, "-n", str(ROOT / script)], capture_output=True, text=True)
                self.assertEqual(result.returncode, 0, result.stderr)


class WorkflowTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.text = (ROOT / ".github" / "workflows" / "ci.yml").read_text(encoding="utf-8")

    def test_the_update_path_is_skipped_for_release_tags(self):
        """The tag of a maintenance release does not lie on main: --ff-only fails there."""
        steps = [step for step in re.split(r"(?m)^      - ", self.text) if "sudo streamvault update" in step]
        self.assertEqual(len(steps), 1)
        self.assertRegex(steps[0], r"(?m)^        if: github\.ref_type != 'tag'$")

    def test_the_newest_python_is_tested(self):
        """3.14 no longer forks by default; the chat processes depend on it."""
        self.assertRegex(self.text, r'python-version: \[.*"3\.14".*\]')


class ContainerConfigTests(unittest.TestCase):
    def test_supervisor_programs_do_not_run_as_root(self):
        import configparser
        parser = configparser.RawConfigParser(strict=False)
        parser.read(ROOT / "docker-worker.conf", encoding="utf-8")
        programs = [s for s in parser.sections() if s.startswith("program:")]
        self.assertTrue(programs)
        for section in programs:
            with self.subTest(program=section):
                user = parser.get(section, "user", fallback="root").strip()
                self.assertNotEqual(user, "root")


class NginxExampleTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.text = (ROOT / "nginx.conf").read_text(encoding="utf-8")

    def _locations(self):
        blocks, current, depth = {}, None, 0
        for line in self.text.splitlines():
            stripped = line.strip()
            if stripped.startswith("location ") and stripped.endswith("{"):
                current, depth = stripped.split()[1], 0
                blocks[current] = []
            if current:
                blocks[current].append(stripped)
                depth += stripped.count("{") - stripped.count("}")
                if depth == 0 and stripped.endswith("}"):
                    current = None
        return blocks

    def test_locations_with_add_header_repeat_security_headers(self):
        for name, lines in self._locations().items():
            if any(line.startswith("add_header") for line in lines):
                with self.subTest(location=name):
                    body = "\n".join(lines)
                    self.assertIn("X-Content-Type-Options", body)
                    self.assertIn("X-Frame-Options", body)

    def test_connection_header_uses_map(self):
        self.assertIn("map $http_upgrade", self.text)
        self.assertNotIn('proxy_set_header Connection "upgrade";', self.text)

    def test_protected_thumbnails_are_private(self):
        thumbs = "\n".join(self._locations()["/_protected_thumbs/"])
        self.assertIn('Cache-Control "private', thumbs)
        self.assertNotIn('"public"', thumbs)

    def test_proxied_css_and_js_are_compressed(self):
        self.assertIn("gzip_proxied any;", self.text)
        types_line = next(line for line in self.text.splitlines() if line.strip().startswith("gzip_types"))
        self.assertIn("text/css", types_line)
        self.assertIn("application/javascript", types_line)


if __name__ == "__main__":
    unittest.main()
