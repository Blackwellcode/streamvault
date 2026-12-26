"""Recordings whose stream mislabels AAC-LC as LTP must play on Android."""

from __future__ import annotations

import os
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
if str(ROOT) not in sys.path:
    sys.path.insert(0, str(ROOT))

from core import mp4_utils  # noqa: E402

LTP, LC, HE = b"\x21\x90", b"\x11\x90", b"\x2b\x11"


def box(kind, *content):
    body = b"".join(content)
    return (8 + len(body)).to_bytes(4, "big") + kind + body


def esds(config, codec=0x40):
    """As FFmpeg writes it, with four-byte descriptor lengths."""
    def descriptor(tag, body):
        return bytes([tag, 0x80, 0x80, 0x80, len(body)]) + body
    decoder = bytes([codec, 0x15]) + bytes(11) + descriptor(5, config)
    return box(b"esds", bytes(4), descriptor(3, b"\0\2\0" + descriptor(4, decoder) + descriptor(6, b"\2")))


def movie(*tracks):
    traks = [
        box(b"trak", box(b"tkhd", bytes(84)), box(b"mdia", box(b"minf", box(b"stbl", box(
            b"stsd", bytes(8), box(b"mp4a", bytes(28), track))))))
        for track in tracks
    ]
    return box(b"ftyp", b"isom") + box(b"moov", box(b"mvhd", bytes(100)), *traks) + box(b"mdat", LTP * 8)


class AacProfileTests(unittest.TestCase):
    def correct(self, data):
        handle, path = tempfile.mkstemp(suffix=".mp4")
        self.addCleanup(os.remove, path)
        with os.fdopen(handle, "wb") as file:
            file.write(data)
        changed = mp4_utils.correct_aac_profile(path)
        return changed, Path(path).read_bytes()

    def test_ltp_becomes_lc_in_every_track_and_nothing_else_changes(self):
        changed, data = self.correct(movie(esds(LTP), esds(LC), esds(LTP)))
        self.assertTrue(changed)
        self.assertEqual(data, movie(esds(LC), esds(LC), esds(LC)))

    def test_the_header_may_follow_the_media_data(self):
        def end_header(config):
            header, media = movie(esds(config)).split(box(b"mdat", LTP * 8))[0], box(b"mdat", LTP * 8)
            return header[:12] + media + header[12:]
        self.assertEqual(self.correct(end_header(LTP)), (True, end_header(LC)))

    def test_other_audio_is_left_alone(self):
        for track in (esds(LC), esds(HE), esds(LTP, codec=0x6B)):
            original = movie(track)
            self.assertEqual(self.correct(original), (False, original))

    def test_damaged_files_are_left_alone(self):
        whole = movie(esds(LTP))
        for original in (b"", b"no video", whole[:150], box(b"moov", b"\xff" * 40)):
            self.assertEqual(self.correct(original), (False, original))


if __name__ == "__main__":
    unittest.main()
