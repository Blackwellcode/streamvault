"""The alert overlay accepts only its configured ``ALERT_OVERLAY_TOKEN``."""

from __future__ import annotations

import os
import unittest
from pathlib import Path
from unittest import mock

try:
    import test_recorder_reliability  # noqa: F401  (sets the test credentials)
except ImportError:  # run as tests.test_alert_sounds
    from tests import test_recorder_reliability  # noqa: F401

from core import alert_sounds  # noqa: E402


class AlertOverlayTokenTests(unittest.TestCase):
    def setUp(self):
        env = mock.patch.dict(os.environ)
        env.start()
        self.addCleanup(env.stop)
        os.environ.pop("ALERT_OVERLAY_TOKEN", None)

    def test_alert_token_is_used(self):
        os.environ["ALERT_OVERLAY_TOKEN"] = "alert-token"
        self.assertTrue(alert_sounds.token_ok("alert-token"))
        self.assertFalse(alert_sounds.token_ok("other-token"))

    def test_every_event_ships_its_sound(self):
        sounds = Path(__file__).resolve().parents[1] / "WEBUI" / "static" / "alerts"
        expected = {"live", "stream_end", "clip", "twitch_clip"}
        self.assertEqual(set(alert_sounds.KNOWN_EVENTS), expected)
        self.assertEqual({path.stem for path in sounds.glob("*.mp3")}, expected)

    def test_no_token_configured_rejects_everything(self):
        self.assertEqual(alert_sounds.overlay_token(), "")
        self.assertFalse(alert_sounds.token_ok(""))
        self.assertFalse(alert_sounds.token_ok("anything"))


if __name__ == "__main__":
    unittest.main()
