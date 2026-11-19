import pytest

import engine


@pytest.mark.parametrize("url", [
    "https://www.facebook.com/share/r/abc123/",
    "https://t.me/public_channel/123",
    "https://x.com/user/status/123",
    "https://www.reddit.com/r/videos/comments/abc/",
])
def test_public_web_links_pass_url_safety(url):
    engine._check_allowed(url)


@pytest.mark.parametrize("url", [
    "file:///etc/passwd",
    "ftp://example.com/video.mp4",
    "http://localhost/video",
    "http://127.0.0.1/video",
    "http://192.168.1.10/video",
    "http://169.254.1.1/video",
    "https://router.local/video",
    "https://user:pass@example.com/video",
    "https://spotify.com/track/abc",
])
def test_unsafe_or_blocked_links_are_rejected(url):
    with pytest.raises(engine.EngineError):
        engine._check_allowed(url)


def test_google_play_build_blocks_youtube(monkeypatch):
    monkeypatch.setattr(engine, "_store", True)
    with pytest.raises(engine.EngineError):
        engine._check_allowed("https://youtu.be/abc123")


def test_domain_lookalike_is_not_blocked_by_substring_match():
    engine._check_allowed("https://spotify.com.evil.example/video")
