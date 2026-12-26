"""The first badge sync must not open one connection per image."""
import os
import tempfile
import threading
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from unittest import mock

try:
    from test_app_api import AppApiBase
except ImportError:  # run as tests.test_badge_sync_connections
    from tests.test_app_api import AppApiBase

REAL_THREAD = threading.Thread
PNG = b"\x89PNG\r\n\x1a\n" + b"\0" * 64


class CountingServer(ThreadingHTTPServer):
    daemon_threads = True
    connections = 0

    def get_request(self):
        self.connections += 1
        return super().get_request()


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def do_GET(self):
        missing = self.path.startswith("/missing")
        self.send_response(404 if missing else 200)
        self.send_header("Content-Type", "image/png")
        self.send_header("Content-Length", str(len(PNG)))
        self.end_headers()
        self.wfile.write(PNG)

    def log_message(self, *args):
        pass


class BadgeSyncConnectionsTest(AppApiBase):
    def setUp(self):
        super().setUp()
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.assets = os.path.join(tmp.name, "assets")
        for patcher in (
            mock.patch.object(threading, "Thread", REAL_THREAD),  # the base class stubs it
            mock.patch.object(self.webui, "TWITCH_BADGE_CACHE_DIR", tmp.name),
            mock.patch.object(self.webui, "TWITCH_BADGE_ASSET_DIR", self.assets),
            mock.patch.object(self.webui, "is_twitch_badge_image_url", bool),
        ):
            patcher.start()
            self.addCleanup(patcher.stop)
        self.server = CountingServer(("127.0.0.1", 0), Handler)
        self.addCleanup(self.server.server_close)
        self.addCleanup(self.server.shutdown)
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        self.base = f"http://127.0.0.1:{self.server.server_port}"

    def test_sync_reuses_a_few_connections(self):
        badges = [
            {"set_id": f"set{i}", "id": "1",
             **{f"image_url_{s}": f"{self.base}/{i}/{s}.png" for s in ("1x", "2x", "4x")}}
            for i in range(40)
        ]
        with mock.patch.object(self.webui.twitch_api, "fetch_gql_chat_badges", return_value=badges):
            result = self.webui.sync_twitch_badge_library([], force=True)
        self.assertTrue(result["ok"], result)
        self.assertEqual((result["downloaded"], result["failed"]), (120, 0))
        self.assertLessEqual(self.server.connections, 4)

    def test_error_page_is_not_stored_as_badge(self):
        url = self.webui.download_twitch_badge_image(f"{self.base}/missing.png", "gone", "1", "1x")
        self.assertEqual(url, "")
        self.assertFalse(os.path.exists(os.path.join(self.assets, "gone")))


del AppApiBase  # its own tests run in test_app_api


if __name__ == "__main__":
    unittest.main()
