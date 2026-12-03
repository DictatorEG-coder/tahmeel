"""Checks the download-path changes of engine 1.4.0 against a fake yt-dlp, so no network is needed."""
import sys
import threading
import time
import types

import engine


class FakeYDL:
    calls = {"extract": 0, "download": 0}
    barrier = None
    last_opts = None

    def __init__(self, opts):
        self.opts = opts
        FakeYDL.last_opts = opts

    def __enter__(self):
        return self

    def __exit__(self, *a):
        return False

    def extract_info(self, url, download=False):
        FakeYDL.calls["extract"] += 1
        return {"id": "x", "title": "t", "extractor": "fake", "formats": [
            {"format_id": "v", "ext": "mp4", "vcodec": "avc1", "acodec": "none", "height": 720, "width": 1280, "tbr": 900},
            {"format_id": "a", "ext": "m4a", "vcodec": "none", "acodec": "mp4a", "abr": 128},
        ]}

    def process_ie_result(self, data, download=False):
        if not download:
            fmts = data["formats"]
            return {"requested_formats": fmts}
        FakeYDL.calls["download"] += 1
        fmt = self.opts["format"]
        path = self.opts["outtmpl"].replace("%(extractor)s_%(id).60B", "fake_x").replace("%(ext)s", "mp4" if fmt == "v" else "m4a")
        for hook in self.opts.get("progress_hooks", []):
            hook({"status": "downloading", "filename": path, "downloaded_bytes": 50, "total_bytes": 100, "speed": 10.0})
        if FakeYDL.barrier:
            FakeYDL.barrier.wait(timeout=3)  # only passes if both streams run at the same time
        with open(path, "wb") as f:
            f.write(b"0")
        return {"requested_downloads": [{"filepath": path}]}


def _install(monkeypatch_free=True):
    fake = types.ModuleType("yt_dlp")
    fake.YoutubeDL = FakeYDL
    fake.version = types.SimpleNamespace(__version__="fake")
    sys.modules["yt_dlp"] = fake
    engine._cache.clear()
    FakeYDL.calls.update(extract=0, download=0)
    FakeYDL.barrier = None
    FakeYDL.last_opts = None


def test_preview_is_reused_by_download(tmp_path):
    _install()
    engine.info("https://example.com/video")
    assert FakeYDL.calls["extract"] == 1
    out = engine.download("https://example.com/video", "q720", str(tmp_path), lambda p, s: False)
    assert '"ok": true' in out
    assert FakeYDL.calls["extract"] == 1  # no second extraction


def test_repeated_preview_reuses_cached_metadata():
    _install()
    engine.info("https://example.com/repeated")
    engine.info("https://example.com/repeated")
    assert FakeYDL.calls["extract"] == 1


def test_video_and_audio_download_together(tmp_path):
    _install()
    FakeYDL.barrier = threading.Barrier(2)
    out = engine.download("https://example.com/video2", "q720", str(tmp_path), lambda p, s: False)
    assert '"ok": true' in out and FakeYDL.calls["download"] == 2


def test_extraction_budget_gives_a_reason(tmp_path):
    _install()
    old = engine._EXTRACT_BUDGET
    engine._EXTRACT_BUDGET = -1
    try:
        out = engine.download("https://example.com/video3", "q720", str(tmp_path), lambda p, s: False)
    finally:
        engine._EXTRACT_BUDGET = old
    assert '"code": "network"' in out and "took too long" in out


def test_download_idle_timeout_is_bounded():
    try:
        engine._check_download_idle(time.monotonic() - engine._DOWNLOAD_IDLE_TIMEOUT - 1)
    except engine.EngineError as error:
        assert error.code == "network"
        assert "stalled" in error.message
    else:
        raise AssertionError("stalled downloads must fail instead of waiting indefinitely")


def test_all_ytdlp_requests_use_browser_impersonation_when_available(monkeypatch):
    _install()
    monkeypatch.setattr(engine, "_curl_cffi_available", lambda: True)
    engine.info("https://example.com/impersonation")
    assert FakeYDL.last_opts["impersonate"] == "chrome"



def test_failed_operations_return_redacted_diagnostics(monkeypatch):
    import json

    # This test isolates diagnostics from the fake yt-dlp module installed by
    # other tests; the fake transport must not be treated as real impersonation support.
    monkeypatch.setattr(engine, "_curl_cffi_available", lambda: False)

    @engine._logged(always=True)
    def fail(lg):
        lg.add("phase", "request https://example.com/video?token=secret-value")
        raise RuntimeError("transport failed")

    result = json.loads(fail())
    assert result["ok"] is False
    assert "diagnostic" in result
    assert "curl_cffi/chrome=" in result["runtime"]
    assert "secret-value" not in result["diagnostic"]
    assert "https://example.com" not in result["diagnostic"]


def test_embedded_player_referer_is_forwarded_to_media_download(monkeypatch, tmp_path):
    import json

    _install()
    url = "https://catalog.test/watch/1"
    engine._cache_put(url, None, {
        "id": "episode",
        "title": "episode",
        "formats": [{"format_id": "v", "ext": "mp4", "vcodec": "avc1", "acodec": "aac", "height": 720}],
        "_tahmeel_referer": url,
    })
    captured = {}

    def fake_download_info(data, option_id, out_dir, progress_cb, lg, extra=None):
        captured.update(extra or {})
        return {"ok": True, "files": []}

    monkeypatch.setattr(engine, "_download_info", fake_download_info)
    result = json.loads(engine.download(url, "q720", str(tmp_path), lambda p, s: False))
    assert result["ok"] is True
    assert captured["http_headers"]["Referer"] == url
