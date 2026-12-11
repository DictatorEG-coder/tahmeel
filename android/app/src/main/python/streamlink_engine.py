"""Optional Streamlink fallback for finite HLS and progressive HTTP sources.

Live HLS playlists are intentionally rejected: the app's cancel action discards
partial downloads, so an endless recording would not have a safe stop-and-save flow.
DASH and FFmpeg-muxed streams are excluded because no FFmpeg binary is bundled.
"""
import json
import os
import re
import tempfile
import time
from urllib.parse import urlparse


_IDLE_TIMEOUT = 90
_CHUNK_SIZE = 64 * 1024
_MEDIA_EXTENSIONS = {".mp4", ".m4v", ".mov", ".ts", ".mkv", ".mp3", ".m4a", ".aac", ".ogg", ".opus"}


class _Canceled(Exception):
    pass


def _session():
    from streamlink import Streamlink

    session = Streamlink()
    # Streamlink enforces this timeout inside its blocking stream read, unlike a\n    # wall-clock check performed only after read() returns. Keep it aligned with\n    # our watchdog so a stalled transport cannot hold the worker indefinitely.\n    session.set_option("stream-timeout", _IDLE_TIMEOUT)\n    session.set_option("http-timeout", 20)\n    session.set_option("stream-segment-timeout", 15)\n    session.set_option("hls-live-edge", 3)
    return session


def _stream_type(stream):
    try:
        return str(type(stream).shortname()).lower()
    except Exception:
        return type(stream).__name__.lower()


def _is_finite(stream):
    """Reject live HLS playlists because canceled queue items discard partial output."""
    kind = _stream_type(stream)
    try:
        session = stream.session
        args = dict(getattr(stream, "args", {}) or {})
        if kind == "hls":
            response = session.http.get(stream.url, **args)
            try:
                return "#EXT-X-ENDLIST" in response.text
            finally:
                response.close()
        if kind in ("http", "httpstream"):
            response = session.http.head(stream.url, **args)
            try:
                size = int(response.headers.get("content-length") or 0)
                transfer = str(response.headers.get("transfer-encoding") or "").lower()
                return response.status_code < 400 and size > 0 and "chunked" not in transfer
            finally:
                response.close()
    except Exception:
        return False
    return False


def _supported_streams(url):
    streams = _session().streams(url)
    return {
        str(name): stream
        for name, stream in streams.items()
        if _stream_type(stream) in ("hls", "http", "httpstream")
        and type(stream).__name__.lower() not in ("muxedstream", "muxedhlsstream")
        and _is_finite(stream)
    }


def _quality(name):
    match = re.search(r"(?<!\d)(\d{3,4})p?(?!\d)", str(name).lower())
    return int(match.group(1)) if match else 0


def info(url):
    try:
        streams = _supported_streams(url)
        if not streams:
            return json.dumps({"ok": False, "code": "unsupported", "message": "Streamlink found no compatible finite HLS/HTTP stream"})
        source_ext = os.path.splitext(urlparse(url).path)[1].lower()
        media_kind = "audio" if source_ext in {".mp3", ".m4a", ".aac", ".ogg", ".opus"} else "video"
        options = []
        for name in streams:
            quality = _quality(name)
            options.append({
                "id": f"streamlink:{name}",
                "kind": media_kind,
                "quality": quality,
                "label": name[:32],
                "size": None,
            })
        host = urlparse(url).hostname or "Stream"
        return json.dumps({
            "ok": True,
            "type": "single",
            "title": host[:120],
            "thumbnail": None,
            "duration": None,
            "site": "Streamlink",
            "options": options,
            "engine": "streamlink",
            "live": False,
        }, ensure_ascii=False)
    except Exception as error:
        return json.dumps({
            "ok": False,
            "code": "unsupported",
            "message": f"Streamlink: {type(error).__name__}: {str(error)[:180]}",
        }, ensure_ascii=False)


def download(url, option_id, out_dir, progress_cb):
    report = getattr(progress_cb, "onProgress", progress_cb)
    temp_path = None
    stream_fd = None
    try:
        if report(-1.0, 0.0):
            raise _Canceled()
        streams = _supported_streams(url)
        if not streams:
            return json.dumps({"ok": False, "code": "unsupported", "message": "No compatible finite Streamlink stream"})
        requested_name = option_id.removeprefix("streamlink:")
        stream_name = requested_name if requested_name in streams else ("best" if "best" in streams else next(iter(streams)))
        stream = streams[stream_name]
        stream_kind = _stream_type(stream)
        parsed = urlparse(url)
        host = re.sub(r"[^a-zA-Z0-9_-]+", "_", parsed.hostname or "stream")[:48]
        label = re.sub(r"[^a-zA-Z0-9_-]+", "_", stream_name)[:24]
        os.makedirs(out_dir, exist_ok=True)
        root = os.path.realpath(out_dir)
        started = time.monotonic()
        last_activity = started
        received = 0
        stream_fd = stream.open()
        if report(-1.0, 0.0):
            raise _Canceled()
        first_chunk = stream_fd.read(_CHUNK_SIZE)
        if not first_chunk:
            raise ValueError("Streamlink returned an empty stream")
        now = time.monotonic()
        last_activity = now
        if stream_kind == "hls":
            is_mp4 = len(first_chunk) >= 8 and first_chunk[4:8] == b"ftyp"
            ext = ".mp4" if is_mp4 else ".ts"
        else:
            ext = os.path.splitext(parsed.path)[1].lower()
            if ext not in _MEDIA_EXTENSIONS:
                ext = ".mp4"
        final_path = os.path.join(root, f"{host}_{label}_{time.time_ns()}{ext}")
        fd, temp_path = tempfile.mkstemp(prefix=".streamlink-", suffix=".part", dir=root)
        with os.fdopen(fd, "wb") as output:
            output.write(first_chunk)
            received = len(first_chunk)
            while True:
                if report(-1.0, 0.0):
                    raise _Canceled()
                chunk = stream_fd.read(_CHUNK_SIZE)
                if not chunk:
                    break
                output.write(chunk)
                received += len(chunk)
                now = time.monotonic()
                last_activity = now
                speed = received / max(0.001, now - started)
                if report(0.0, speed):
                    raise _Canceled()
            output.flush()
            os.fsync(output.fileno())
        if received <= 0:
            raise ValueError("Streamlink returned an empty stream")
        os.replace(temp_path, final_path)
        temp_path = None
        report(100.0, 0.0)
        return json.dumps({
            "ok": True,
            "files": [final_path],
            "title": host,
            "audio_only": ext in {".mp3", ".m4a", ".aac", ".ogg", ".opus"},
            "engine": "streamlink",
            "live": False,
        }, ensure_ascii=False)
    except _Canceled:
        return json.dumps({"ok": False, "code": "canceled", "message": "canceled"})
    except Exception as error:
        return json.dumps({
            "ok": False,
            "code": "network",
            "message": f"Streamlink: {type(error).__name__}: {str(error)[:180]}",
        }, ensure_ascii=False)
    finally:
        if stream_fd is not None:
            try:
                stream_fd.close()
            except Exception:
                pass
        if temp_path and os.path.exists(temp_path):
            os.remove(temp_path)
