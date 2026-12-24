"""The view limit of a public link holds when many visitors open it at once."""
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


if __name__ == "__main__":
    unittest.main()
