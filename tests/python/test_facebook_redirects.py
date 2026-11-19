import engine


def test_facebook_share_links_allow_only_scoped_generic_redirects():
    assert engine._is_facebook_redirect_url("https://www.facebook.com/share/r/1DAPJRepmk/")
    assert engine._is_facebook_redirect_url("https://facebook.com/share/v/abc123/")
    assert engine._is_facebook_redirect_url("https://fb.watch/abc123/")
    assert not engine._is_facebook_redirect_url("https://www.facebook.com/reel/123456/")
    assert not engine._is_facebook_redirect_url("https://example.com/share/r/abc/")
    assert not engine._is_facebook_redirect_url("https://facebook.com.evil.example/share/r/abc/")


def test_generic_extractor_remains_disabled_for_regular_urls():
    assert "generic" not in engine._opts()["allowed_extractors"]
    assert "generic" in engine._opts(allow_generic=True)["allowed_extractors"]



def test_facebook_redirect_filter_rejects_external_destinations():
    from engine import _facebook_result_filter

    assert _facebook_result_filter({"webpage_url": "https://www.facebook.com/reel/123"}) is None
    assert _facebook_result_filter({"webpage_url": "https://fb.watch/abc"}) is None
    assert _facebook_result_filter({"webpage_url": "https://example.com/video"}) is not None
