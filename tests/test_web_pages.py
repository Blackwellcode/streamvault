"""Rendered web pages: script policy per language and the search results page."""

from __future__ import annotations

import base64
import hashlib
import json
import re
import unittest
from unittest import mock

try:
    from test_app_api import AppApiBase
except ImportError:  # run as tests.test_web_pages
    from tests.test_app_api import AppApiBase

INLINE_SCRIPT = re.compile(r"<script>(.*?)</script>", re.S)


class WebPagesTest(AppApiBase):
    def test_inline_scripts_are_allowed_in_every_language(self):
        client = self.admin()
        for language in ("en", "de", "ja", "en"):
            with self.subTest(language=language):
                response = client.get("/search", headers={"Accept-Language": language})
                self.assertEqual(response.status_code, 200)
                policy = response.headers["Content-Security-Policy"]
                scripts = INLINE_SCRIPT.findall(response.get_data(as_text=True))
                self.assertTrue(scripts)
                for script in scripts:
                    digest = base64.b64encode(hashlib.sha256(script.encode("utf-8")).digest()).decode("ascii")
                    self.assertIn(f"'sha256-{digest}'", policy, script[:80])

    def test_search_shows_recordings_and_chat_messages(self):
        stem = "lunarlab_yt_2026-01-02_20-00-00"
        folder = self.base / "lunarlab"
        (folder / f"{stem}.mp4").write_bytes(b"\0" * 64)
        (folder / f"{stem}.info.json").write_text(json.dumps({"title": "Building a synth"}), encoding="utf-8")
        chat = folder / self.webui.CHAT_LOG_SUBDIR
        chat.mkdir()
        (chat / f"{stem}.jsonl").write_text(
            json.dumps({"rel": 65, "user": "quietfox", "msg": "nice synth <b>"}) + "\n", encoding="utf-8")
        page = self.admin().get("/search?q=synth", headers={"Accept-Language": "en"}).get_data(as_text=True)
        self.assertIn(f"/vod/lunarlab/{stem}.mp4", page)
        self.assertIn("Building a synth", page)
        self.assertRegex(page, r'<img src="/thumb/lunarlab/[^"]+"')
        self.assertIn("quietfox", page)
        self.assertIn('<mark class="log-word-hit">synth</mark> &lt;b&gt;', page)
        self.assertIn("00:01:05", page)

    def test_recent_recordings_carry_length_and_size_for_the_apps(self):
        (self.base / "lunarlab" / "lunarlab_yt_2026-01-02_20-00-00.mp4").write_bytes(b"\0" * 64)
        with mock.patch.object(self.webui, "get_duration", return_value=90.0):
            self.webui.invalidate_dashboard_media_cache()
            vods = self.admin().get("/api/dashboard/recent_vods").get_json()["vods"]
        self.assertEqual({(vod["duration_sec"], vod["size_bytes"]) for vod in vods}, {(90.0, 64)})


if __name__ == "__main__":
    unittest.main()
