"""The view limit of a public link holds when many visitors open it at once."""
import re
import tempfile
import threading
import time
import unittest
from concurrent.futures import ThreadPoolExecutor
from unittest import mock

try:
    from test_app_api import AppApiBase
except ImportError:  # run as tests.test_share_view_limit
    from tests.test_app_api import AppApiBase


REAL_THREAD = threading.Thread


class ShareViewLimitTest(AppApiBase):
    def setUp(self):
        super().setUp()
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        for patcher in (
            mock.patch.object(threading, "Thread", REAL_THREAD),  # the base class stubs it
            mock.patch.object(self.webui.config, "META_DIR", tmp.name),
            mock.patch.object(self.webui, "public_shares_enabled", return_value=True),
        ):
            patcher.start()
            self.addCleanup(patcher.stop)

    def _slow_load(self):
        """Widen the gap between reading and writing, where another visitor could slip in."""
        load = self.webui.load_shares

        def slow_load():
            data = load()
            time.sleep(0.01)
            return data

        return mock.patch.object(self.webui, "load_shares", slow_load)

    def test_parallel_visitors_cannot_exceed_max_views(self):
        token = self.webui.create_share("tidecraft", "a.mp4", "vod", max_views=3)
        start = threading.Barrier(12)

        def visit(_):
            start.wait(timeout=10)
            return self.webui.resolve_share(token)

        with self._slow_load(), ThreadPoolExecutor(12) as pool:
            results = list(pool.map(visit, range(12)))
        self.assertEqual(sum(1 for result in results if result), 3)

    def test_links_created_in_parallel_are_all_kept(self):
        with self._slow_load(), ThreadPoolExecutor(8) as pool:
            tokens = list(pool.map(lambda i: self.webui.create_share("tidecraft", f"{i}.mp4", "vod"), range(8)))
        self.assertEqual(set(self.webui.load_shares()), set(tokens))

    def test_media_requests_do_not_use_up_views(self):
        """A player sends many range requests for one view."""
        token = self.webui.create_share("lunarlab", "vod.mp4", "vod", max_views=1)
        visitor = self.client()
        with mock.patch.object(self.webui, "USE_X_ACCEL", False), \
                mock.patch.object(self.webui, "get_duration", return_value=60):
            page = visitor.get(f"/public/{token}")
            self.assertEqual(page.status_code, 200)
            match = re.search(rf"/public/media/{token}\?view=[\w.\-]+", page.get_data(as_text=True))
            self.assertIsNotNone(match)
            for _ in range(5):
                response = visitor.get(match.group(0), headers={"Range": "bytes=0-9"})
                self.assertEqual(response.status_code, 206)
                response.close()
            self.assertEqual(visitor.get(f"/public/{token}").status_code, 404)
            # Still watching after the last allowed view.
            response = visitor.get(match.group(0), headers={"Range": "bytes=0-9"})
            self.assertEqual(response.status_code, 206)
            response.close()

    def test_media_of_a_limited_share_needs_a_counted_view(self):
        token = self.webui.create_share("lunarlab", "vod.mp4", "vod", max_views=1)
        other = self.webui.share_view_pass("another-token")
        for query in ("", "?view=forged", f"?view={other}"):
            with self.subTest(query=query):
                self.assertEqual(self.client().get(f"/public/media/{token}{query}").status_code, 404)

    def test_pass_expires(self):
        token = self.webui.create_share("lunarlab", "vod.mp4", "vod", max_views=1)
        view = self.webui.share_view_pass(token)
        self.assertIsNotNone(self.webui.share_media_target(token, view))
        with mock.patch.object(self.webui, "SHARE_VIEW_GRACE_SEC", -1):
            self.assertIsNone(self.webui.share_media_target(token, view))

    def test_media_of_an_expired_share_is_gone(self):
        token = self.webui.create_share("lunarlab", "vod.mp4", "vod")
        shares = self.webui.load_shares()
        shares[token]["created_at"] = 1.0
        self.webui.save_shares(shares)
        self.assertIsNone(self.webui.share_media_target(token, None))


if __name__ == "__main__":
    unittest.main()
