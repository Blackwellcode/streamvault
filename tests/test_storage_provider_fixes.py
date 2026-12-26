"""Provider requests: headers, retry after 401 and progress totals."""
import os
import tempfile
import time
import unittest
from types import SimpleNamespace
from unittest import mock

import test_storage
from core import database
from core.storage import service
from core.storage.providers import google_drive, onedrive, s3


class Response:
    def __init__(self, status, payload=None):
        self.status_code = status
        self.headers = {}
        self._payload = payload or {}
        self.content = b"{}"

    def json(self):
        return self._payload

    def close(self):
        return None


class RetryHeaderTests(unittest.TestCase):
    def call(self, module, cls, url, **kwargs):
        provider = cls({})
        tokens = iter(("old", "new"))
        state = {"token": next(tokens)}

        def token(force=False):
            if force:
                state["token"] = next(tokens)
            return state["token"]

        sent = []

        def request(_method, _url, **options):
            sent.append(dict(options["headers"]))
            return Response(401 if len(sent) == 1 else 200)

        with mock.patch.object(provider, "_token", side_effect=token), \
                mock.patch.object(module.http, "request", side_effect=request):
            response = provider._api("GET", url, **kwargs)
        self.assertEqual(response.status_code, 200)
        return sent

    def test_retry_sends_the_new_token_and_keeps_the_extra_headers(self):
        for module, cls in ((onedrive, onedrive.OneDriveProvider), (google_drive, google_drive.GoogleDriveProvider)):
            with self.subTest(provider=cls.__name__):
                sent = self.call(module, cls, "https://example.test/x", headers={"Range": "bytes=0-1"})
                self.assertEqual(sent, [
                    {"Authorization": "Bearer old", "Range": "bytes=0-1"},
                    {"Authorization": "Bearer new", "Range": "bytes=0-1"},
                ])

    def test_retry_without_extra_headers(self):
        for module, cls in ((onedrive, onedrive.OneDriveProvider), (google_drive, google_drive.GoogleDriveProvider)):
            with self.subTest(provider=cls.__name__):
                sent = self.call(module, cls, "https://example.test/x")
                self.assertEqual([h["Authorization"] for h in sent], ["Bearer old", "Bearer new"])

    def test_onedrive_uploads_a_small_file(self):
        provider = onedrive.OneDriveProvider({})
        with tempfile.TemporaryDirectory() as tmp:
            path = os.path.join(tmp, "a.vtt")
            with open(path, "wb") as handle:
                handle.write(b"WEBVTT")
            with mock.patch.object(provider, "_token", return_value="t"), \
                    mock.patch.object(provider, "_ensure_dirs"), \
                    mock.patch.object(onedrive.http, "request", return_value=Response(201, {"id": "1", "size": 6})) as request:
                self.assertEqual(provider.upload_file(path, "s/a.vtt")["size"], 6)
        self.assertEqual(request.call_args.kwargs["headers"]["Content-Length"], "6")


class S3ProgressTests(unittest.TestCase):
    def test_progress_adds_up_the_parts(self):
        seen = []
        callback = s3._summed_progress(lambda done, total: seen.append((done, total)), 250)
        for _ in range(3):
            callback(100)
        self.assertEqual(seen, [(100, 250), (200, 250), (250, 250)])

    def test_transfers_pass_the_running_total(self):
        def transfer(*_args, Callback, **_kwargs):
            Callback(2)
            Callback(3)

        def download(_bucket, _key, target, *, Callback):
            with open(target, "wb") as handle:
                handle.write(b"12345")
            transfer(Callback=Callback)

        provider = s3.S3Provider({"bucket": "b"})
        client = SimpleNamespace(upload_file=transfer, download_file=download)
        with tempfile.TemporaryDirectory() as tmp, \
                mock.patch.object(provider, "_client", return_value=client), \
                mock.patch.object(s3, "TransferConfig", return_value=None):
            path = os.path.join(tmp, "a.mp4")
            with open(path, "wb") as handle:
                handle.write(b"12345")
            up, down = [], []
            provider.upload_file(path, "s/a.mp4", progress=lambda *a: up.append(a))
            provider.download_file("s/a.mp4", path, progress=lambda *a: down.append(a))
        self.assertEqual(up, [(2, 5), (5, 5)])
        self.assertEqual(down, [(2, 0), (5, 0)])


class SyncSelectionTests(test_storage.StorageTestBase):
    def test_chat_replay_cache_is_never_uploaded(self):
        self._write("streamer/file.mp4", b"video")
        self._write("streamer/chat_chunks/file/chunk_0.json", b"[]")
        self._write("streamer/chat_chunks/file/meta.json", b"{}")
        self.assertEqual(service.collect_media_files(), ["streamer/file.mp4"])

    def test_sync_leaves_a_cloud_copy_deleted_until_the_file_changes(self):
        pid, path, obj = self._uploaded_object("streamer/file.mp4", b"payload")
        database.update_storage_object(obj["id"], status="remote_deleted", remote_deleted_at=time.time())
        self.assertEqual(service.run_sync({"provider_id": pid})["queued"], 0)
        self.assertIsNotNone(database.get_storage_object(obj["id"])["remote_deleted_at"])

        path.write_bytes(b"a new recording")
        self.assertEqual(service.run_sync({"provider_id": pid})["queued"], 1)


if __name__ == "__main__":
    unittest.main()
