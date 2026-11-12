"""SRT extraction: language listing and WebVTT conversion, against a fake yt-dlp."""
import json
import sys
import types

import engine

VTT = """WEBVTT
Kind: captions

NOTE hidden

1
00:00:01.000 --> 00:00:03.500 align:start
Hello &amp; welcome

00:01:02.5 --> 01:00:04.000
<c.colorE5E5E5>second</c> line
"""

AUTO = """WEBVTT

00:00:00.000 --> 00:00:02.000
first line

00:00:02.000 --> 00:00:02.010
first line

00:00:02.010 --> 00:00:04.000
first line
second line
"""


class FakeYDL:
    def __init__(self, opts):
        pass

    def __enter__(self):
        return self

    def __exit__(self, *a):
        return False

    def extract_info(self, url, download=False):
        return {"id": "x", "title": "T", "formats": [], "subtitles": {
            "ar": [{"ext": "vtt", "url": "u-ar", "name": "Arabic"}, {"ext": "json3", "url": "j"}],
            "fr": [{"ext": "ttml", "url": "t"}],
            "live_chat": [{"ext": "vtt", "url": "c"}]},
            "automatic_captions": {"en": [{"ext": "vtt", "url": "u-en"}]}}

    def urlopen(self, url):
        body = AUTO if url == "u-en" else VTT
        return types.SimpleNamespace(read=lambda: body.encode())


def _fake():
    mod = types.ModuleType("yt_dlp")
    mod.YoutubeDL = FakeYDL
    mod.version = types.SimpleNamespace(__version__="fake")
    sys.modules["yt_dlp"] = mod
    engine._cache.clear()


def test_only_real_srt_capable_tracks_are_listed():
    _fake()
    out = json.loads(engine.subtitles("https://example.com/v"))
    langs = [(t["lang"], t["auto"]) for t in out["tracks"]]
    assert langs == [("ar", False), ("en", True)]  # fr has no vtt/srt, live_chat is chat


def test_vtt_converts_with_exact_timing():
    srt = engine._vtt_to_srt(VTT)
    assert srt.startswith("1\n00:00:01,000 --> 00:00:03,500\nHello & welcome\n\n2\n")
    assert "00:01:02,500 --> 01:00:04,000\nsecond line\n" in srt


def test_auto_caption_rollup_is_merged():
    srt = engine._vtt_to_srt(AUTO, auto=True)
    cues = [c for c in srt.strip().split("\n\n")]
    assert len(cues) == 2
    assert cues[0].splitlines()[1] == "00:00:00,000 --> 00:00:02,010"
    assert cues[1].splitlines()[2:] == ["second line"]


def test_subtitle_download_returns_srt_and_rejects_missing_language():
    _fake()
    ok = json.loads(engine.subtitle("https://example.com/v", "ar", False))
    assert ok["ok"] and "-->" in ok["srt"]
    bad = json.loads(engine.subtitle("https://example.com/v", "fr", False))
    assert not bad["ok"] and bad["code"] == "missing"
