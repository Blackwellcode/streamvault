"""
High-Performance VOD Chat Chunking Engine for StreamVault.
Splits linear JSONL chat logs into static 10-minute JSON blocks (600 seconds)
that can be served directly by Nginx via X-Accel-Redirect and cached by browsers.
"""

import os
import json
import logging
import math
import threading
from typing import Optional, Dict, Any, List

logger = logging.getLogger("streamvault.chat_chunker")

CHUNK_DURATION_SEC = 600  # 10 minutes per chunk
CHAT_CHUNKS_DIRNAME = "chat_chunks"
ACTIVITY_BIN_SEC = 10  # resolution of the chat activity shown under the player
MAX_ACTIVITY_SEC = 7 * 24 * 3600  # a broken timestamp must not grow the list without limit


def get_chunks_dir(base_data_dir: str, streamer: str, vod_filename: str) -> str:
    """Get the directory where chunks for a specific VOD are stored.

    Raises ValueError for names that are not a plain folder below the archive.
    """
    folder = str(streamer or "")
    base_name = os.path.splitext(os.path.basename(str(vod_filename or "")))[0]
    if not folder or folder.startswith(".") or any(ch in folder for ch in '/\\:\0'):
        raise ValueError("unsafe archive folder name")
    if not base_name.strip(".") or "\\" in base_name or "\0" in base_name:
        raise ValueError("unsafe recording name")
    return os.path.join(base_data_dir, folder, CHAT_CHUNKS_DIRNAME, base_name)


def _write_json(path: str, payload: Any) -> None:
    """Replace path in one step: other requests read these files while a recording is still growing."""
    tmp_path = f"{path}.{os.getpid()}-{threading.get_ident()}.tmp"
    try:
        with open(tmp_path, "w", encoding="utf-8") as out_f:
            json.dump(payload, out_f, separators=(",", ":"))
        os.replace(tmp_path, path)
    finally:
        if os.path.exists(tmp_path):
            os.unlink(tmp_path)


def ensure_chat_chunks(
    base_data_dir: str,
    streamer: str,
    vod_filename: str,
    log_path: str,
    force: bool = False
) -> Dict[str, Any]:
    """
    Ensure 10-minute static JSON chunks exist for the given VOD chat log.
    Parses JSONL once and writes chunk_0.json, chunk_1.json, etc.
    """
    try:
        chunks_dir = get_chunks_dir(base_data_dir, streamer, vod_filename)
    except ValueError as exc:
        logger.warning("Chat chunks refused: %s", exc)
        return {"ok": False, "error": str(exc), "total_chunks": 0}
    meta_path = os.path.join(chunks_dir, "meta.json")

    if not force and os.path.isfile(meta_path) and os.path.isfile(log_path):
        try:
            if os.path.getmtime(meta_path) >= os.path.getmtime(log_path):
                with open(meta_path, "r", encoding="utf-8") as f:
                    cached = json.load(f)
                if isinstance(cached, dict) and "activity" in cached:
                    return cached
        except (OSError, ValueError) as exc:
            logger.warning("chat chunk cache %s unreadable, rebuilding: %s", meta_path, exc)

    if not os.path.isfile(log_path) or os.path.getsize(log_path) == 0:
        return {"ok": False, "error": "Log file not found or empty", "total_chunks": 0}

    os.makedirs(chunks_dir, exist_ok=True)

    chunks: Dict[int, List[Dict[str, Any]]] = {}
    activity: Dict[int, int] = {}
    total_messages = 0
    skipped = 0

    try:
        with open(log_path, "r", encoding="utf-8", errors="ignore") as f:
            for line in f:
                line = line.strip()
                if not line:
                    continue
                try:
                    data = json.loads(line)
                except ValueError:
                    data = None
                if not isinstance(data, dict):
                    skipped += 1
                    continue

                rel = data.get("rel")
                if rel is None:
                    continue
                try:
                    rel_sec = float(rel)
                except (TypeError, ValueError):
                    continue

                if not math.isfinite(rel_sec) or rel_sec < 0:
                    continue

                chunk_idx = int(rel_sec // CHUNK_DURATION_SEC)
                if chunk_idx not in chunks:
                    chunks[chunk_idx] = []
                chunks[chunk_idx].append(data)
                if rel_sec < MAX_ACTIVITY_SEC:
                    activity_idx = int(rel_sec // ACTIVITY_BIN_SEC)
                    activity[activity_idx] = activity.get(activity_idx, 0) + 1
                total_messages += 1

        # One bad line is normally the half-written tail of a log that is still
        # being appended to (debug); more than one means a damaged file.
        if skipped > 1:
            logger.warning("chat chunks %s: %d unreadable lines skipped", log_path, skipped)
        elif skipped:
            logger.debug("chat chunks %s: 1 unreadable line skipped", log_path)

        # Write out each chunk as compact static JSON
        max_chunk = max(chunks.keys()) if chunks else -1
        total_chunks = max_chunk + 1

        for c_idx in range(total_chunks):
            chunk_msgs = chunks.get(c_idx, [])
            c_file = os.path.join(chunks_dir, f"chunk_{c_idx}.json")
            _write_json(c_file, chunk_msgs)

        meta = {
            "ok": True,
            "streamer": streamer,
            "filename": vod_filename,
            "chunk_duration": CHUNK_DURATION_SEC,
            "total_chunks": total_chunks,
            "total_messages": total_messages,
            "activity_bin": ACTIVITY_BIN_SEC,
            "activity": [activity.get(i, 0) for i in range(max(activity, default=-1) + 1)],
        }
        _write_json(meta_path, meta)

        logger.info(
            f"Generated {total_chunks} chat chunks ({total_messages} msgs) for {streamer}/{vod_filename}"
        )
        return meta
    except Exception as exc:
        logger.error(f"Failed to generate chat chunks for {streamer}/{vod_filename}: {exc}")
        return {"ok": False, "error": str(exc), "total_chunks": 0}


def get_chunk_file_path(
    base_data_dir: str,
    streamer: str,
    vod_filename: str,
    chunk_idx: int,
    log_path: Optional[str] = None
) -> Optional[str]:
    """Get the absolute path to a specific chunk, generating chunks if missing."""
    try:
        chunks_dir = get_chunks_dir(base_data_dir, streamer, vod_filename)
    except ValueError as exc:
        logger.warning("Chat chunk refused: %s", exc)
        return None
    chunk_file = os.path.join(chunks_dir, f"chunk_{chunk_idx}.json")

    if os.path.isfile(chunk_file):
        return chunk_file

    if log_path and os.path.isfile(log_path):
        meta = ensure_chat_chunks(base_data_dir, streamer, vod_filename, log_path)
        if meta.get("ok") and os.path.isfile(chunk_file):
            return chunk_file

    return None
