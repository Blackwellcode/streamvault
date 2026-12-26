"""The recording command starts with old and new FFmpeg releases."""
import os
import shutil
import subprocess
import tempfile
import unittest
from types import SimpleNamespace
from unittest import mock

import test_recorder_reliability  # noqa: F401  (sets the environment for the recorder import)
from recorder import stream_recorder as recorder


class FakeFfmpegTests(unittest.TestCase):
    def setUp(self):
        recorder._ffmpeg_takes.cache_clear()
        self.addCleanup(recorder._ffmpeg_takes.cache_clear)

    def command(self, unsupported, use_copy=False):
        def run(cmd, **_kwargs):
            return SimpleNamespace(returncode=8 if unsupported & set(cmd) else 0)

        with mock.patch.object(recorder.subprocess, "run", side_effect=run):
            return recorder.build_ffmpeg_record_command("ffmpeg", "o.part", use_copy=use_copy, filter_str="F")

    def test_ffmpeg_9_gets_no_removed_options(self):
        cmd = self.command({"-vsync", "-thread_queue_size"})
        self.assertNotIn("-vsync", cmd)
        self.assertNotIn("-thread_queue_size", cmd)
        self.assertEqual(cmd[cmd.index("-fps_mode") + 1], "cfr")

    def test_ffmpeg_4_keeps_the_old_options(self):
        cmd = self.command({"-fps_mode"})
        self.assertNotIn("-fps_mode", cmd)
        self.assertEqual(cmd[cmd.index("-vsync") + 1], "1")
        self.assertLess(cmd.index("-thread_queue_size"), cmd.index("-i"))

    def test_missing_binary_is_logged_not_raised(self):
        with self.assertLogs(recorder.logger, "WARNING"):
            self.assertFalse(recorder.ffmpeg_accepts("/nonexistent/ffmpeg", ("-x", "1")))

    def test_a_check_that_timed_out_is_repeated(self):
        answers = [subprocess.TimeoutExpired("ffmpeg", 15), SimpleNamespace(returncode=0)]
        with mock.patch.object(recorder.subprocess, "run", side_effect=answers) as run, \
                self.assertLogs(recorder.logger, "WARNING"):
            results = [recorder.ffmpeg_accepts("ffmpeg", ("-x", "1")) for _ in range(3)]
        self.assertEqual(results, [False, True, True])
        self.assertEqual(run.call_count, 2)


@unittest.skipUnless(shutil.which("ffmpeg"), "ffmpeg not installed")
class InstalledFfmpegTests(unittest.TestCase):
    """Runs the real command: the installed FFmpeg must accept every option."""

    def test_both_modes_record_a_transport_stream(self):
        ffmpeg = shutil.which("ffmpeg")
        with tempfile.TemporaryDirectory() as tmp:
            source = os.path.join(tmp, "in.ts")
            subprocess.run(
                [ffmpeg, "-v", "error", "-f", "lavfi", "-i", "testsrc=s=160x90:r=30:d=2",
                 "-f", "lavfi", "-i", "sine=d=2", "-c:v", "libx264", "-preset", "ultrafast",
                 "-c:a", "aac", "-f", "mpegts", source],
                check=True, timeout=60,
            )
            for use_copy, name in ((True, "out.mkv.part"), (False, "out.mp4.part")):
                with self.subTest(use_copy=use_copy):
                    target = os.path.join(tmp, name)
                    cmd = recorder.build_ffmpeg_record_command(
                        ffmpeg, target, use_copy=use_copy, filter_str="[0:v]null[v]")
                    with open(source, "rb") as stream:
                        result = subprocess.run(cmd, stdin=stream, capture_output=True, text=True, timeout=60)
                    self.assertEqual(result.returncode, 0, result.stderr[-800:])
                    self.assertGreater(os.path.getsize(target), 1000)


if __name__ == "__main__":
    unittest.main()
