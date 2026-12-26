"""Recordings and remuxes a crash left behind are finished, not forgotten."""

from __future__ import annotations

import os
import time
import unittest
from unittest import mock

try:
    from test_recorder_reliability import IsolatedBaseTest, recorder
except ImportError:  # run as tests.test_interrupted_recordings
    from tests.test_recorder_reliability import IsolatedBaseTest, recorder

from recorder import worker  # noqa: E402


class InterruptedBase(IsolatedBaseTest):
    NAME = "lunarlab_tw_2026-01-02_03-04-05"

    def setUp(self):
        super().setUp()
        self.folder = self.base / "lunarlab"
        self.folder.mkdir()
        patcher = mock.patch.object(recorder, "enqueue_remux_vod")
        self.remux = patcher.start()
        self.addCleanup(patcher.stop)

    def interrupted(self, age, source="lunarlab"):
        part = self.folder / f"{self.NAME}.mkv.part"
        part.write_bytes(b"\0" * (recorder.SALVAGE_MIN_BYTES + 1))
        stamp = time.time() - age
        os.utime(part, (stamp, stamp))
        recorder.save_current_recording(
            str(self.folder), {"start_ts": stamp, "filename": f"{self.NAME}.mp4", "source": source}, "lunarlab")
        return part

    def rescue(self, **kwargs):
        return recorder.rescue_interrupted_recording(str(self.folder), "lunarlab", **kwargs)


class RescueTests(InterruptedBase):
    def test_the_part_file_of_the_marker_is_kept_and_remuxed(self):
        part = self.interrupted(age=600)
        self.assertTrue(self.rescue(min_age=60))
        self.assertFalse(part.exists())
        self.assertTrue((self.folder / f"{self.NAME}.mkv").exists())
        self.remux.assert_called_once_with(str(self.folder / f"{self.NAME}.mkv"))

    def test_a_file_still_being_written_is_left_alone(self):
        part = self.interrupted(age=0)
        self.assertFalse(self.rescue(min_age=60))
        self.assertTrue(part.exists())

    def test_nothing_interrupted_is_fine(self):
        self.assertTrue(self.rescue(min_age=60))
        self.remux.assert_not_called()

    def test_a_recording_of_another_source_is_left_alone(self):
        part = self.interrupted(age=600, source="pixelharbor")
        self.assertTrue(self.rescue(min_age=60))
        self.assertTrue(part.exists())


class StoppedChannelTests(InterruptedBase):
    """A removed or live-only channel never records again, so nothing else would find its file."""

    def test_the_file_is_kept_once_nobody_writes_it(self):
        part = self.interrupted(age=0)
        pending = {"lunarlab": str(self.folder)}
        recorder.rescue_stopped_recordings(pending)
        self.assertTrue(part.exists())
        self.assertIn("lunarlab", pending)

        stamp = time.time() - recorder.RETRY_DELAY - 1
        os.utime(part, (stamp, stamp))
        recorder.rescue_stopped_recordings(pending)
        self.assertTrue((self.folder / f"{self.NAME}.mkv").exists())
        self.assertEqual(recorder.load_current_recording(str(self.folder), "lunarlab") or {}, {})
        self.assertEqual(pending, {})


class RemuxLockTests(IsolatedBaseTest):
    def setUp(self):
        super().setUp()
        self.lock = self.base / "vod.mkv.remux.lock"

    def test_a_running_remux_keeps_its_lock(self):
        self.assertTrue(worker._acquire_remux_lock(str(self.lock)))
        self.assertFalse(worker._acquire_remux_lock(str(self.lock)))

    def test_the_lock_of_a_killed_worker_is_replaced(self):
        self.lock.touch()
        stamp = time.time() - worker.REMUX_FILE_TIMEOUT_SEC - 600
        os.utime(self.lock, (stamp, stamp))
        self.assertTrue(worker._acquire_remux_lock(str(self.lock)))
        self.assertFalse(worker._acquire_remux_lock(str(self.lock)))


if __name__ == "__main__":
    unittest.main()
