import engine


def test_multi_video_posts_keep_an_index_per_item():
    data = {"title": "post", "extractor_key": "Twitter",
            "entries": [{"title": "a", "formats": [{}]}, {"title": "b", "formats": [{}]}]}
    payload = engine._playlist_payload("https://x.com/u/status/1", data, engine._Collect())
    assert [i["url"] for i in payload["items"]] == [
        "https://x.com/u/status/1#tahmeel-item=1", "https://x.com/u/status/1#tahmeel-item=2"]
    assert engine._split_item(payload["items"][1]["url"]) == ("https://x.com/u/status/1", "2")


def test_audio_site_playlists_only_offer_audio():
    data = {"title": "set", "extractor_key": "SoundcloudSet",
            "entries": [{"url": "https://soundcloud.com/a/1"}, {"url": "https://soundcloud.com/a/2"}]}
    payload = engine._playlist_payload("https://soundcloud.com/a/sets/s", data, engine._Collect())
    assert [o["id"] for o in payload["options"]] == ["audio"]


def test_options_do_not_force_chrome_when_curl_cffi_is_unavailable(monkeypatch):
    monkeypatch.setattr(engine, "_curl_cffi_available", lambda: False)
    assert "impersonate" not in engine._opts()


def test_options_use_chrome_when_curl_cffi_is_available(monkeypatch):
    monkeypatch.setattr(engine, "_curl_cffi_available", lambda: True)
    assert engine._opts()["impersonate"] == "chrome"


def test_impersonation_runtime_error_is_not_classified_as_private():
    message = 'YoutubeDLError: Impersonate target "chrome" is not available'
    assert engine._classify(message) == "runtime"


def test_embed_parser_collects_iframe_and_manifest_links():
    parser = engine._EmbedParser()
    parser.feed('<iframe src="/player/42"></iframe><video><source src="https://cdn.test/a.m3u8"></video>')
    assert parser.urls == ["/player/42", "https://cdn.test/a.m3u8"]


def test_embedded_candidates_resolve_relative_links_and_limit(monkeypatch):
    class Headers:
        def get(self, key, default=""):
            return "text/html"

    class Response:
        headers = Headers()
        def __enter__(self):
            return self
        def __exit__(self, *args):
            return False
        def read(self, limit):
            return b'<iframe src="/embed/1"></iframe><iframe src="https://player.test/2"></iframe>'

    class NonHtmlResponse(Response):
        class Headers:
            def get(self, key, default=""):
                return "application/octet-stream"

        headers = Headers()

    def fake_open(request, timeout=None):
        if request.full_url == "https://catalog.test/watch/1":
            return Response()
        return NonHtmlResponse()

    monkeypatch.setattr(engine.urllib.request, "urlopen", fake_open)
    assert engine._embedded_candidates("https://catalog.test/watch/1") == [
        "https://catalog.test/embed/1", "https://player.test/2"
    ]


def test_extract_with_embeds_uses_supported_player_after_catalog_failure(monkeypatch):
    class FakeYdl:
        def extract_info(self, url, download=False):
            if url.endswith("/watch/1"):
                raise ValueError("catalog has no supported video")
            return {"id": "episode", "formats": [{"format_id": "1"}]}

    monkeypatch.setattr(engine, "_embedded_candidate_records", lambda url, ydl=None: [{"url": "https://player.test/embed/1", "referer": url}])
    result = engine._extract_with_embeds(FakeYdl(), "https://catalog.test/watch/1", engine._Collect())
    assert result["id"] == "episode"


def test_embed_parser_collects_open_graph_video_metadata():
    parser = engine._EmbedParser()
    parser.feed('<meta property="og:video" content="https://cdn.test/film.m3u8">')
    assert parser.urls == ["https://cdn.test/film.m3u8"]


def test_embedded_candidates_finds_escaped_json_manifest(monkeypatch):
    class Headers:
        def get(self, key, default=""):
            return "text/html"

    class Response:
        headers = Headers()
        def __enter__(self):
            return self
        def __exit__(self, *args):
            return False
        def read(self, limit):
            return br'<script>player = {"file":"https:\\/\\/cdn.test\\/episode.m3u8?token=abc"}</script>'

    monkeypatch.setattr(engine.urllib.request, "urlopen", lambda *a, **k: Response())
    assert engine._embedded_candidates("https://catalog.test/watch/1") == [
        "https://cdn.test/episode.m3u8?token=abc"
    ]


def test_embedded_candidates_finds_javascript_player_file_assignment(monkeypatch):
    class Headers:
        def get(self, key, default=""):
            return "text/html"

    class Response:
        headers = Headers()
        def __enter__(self):
            return self
        def __exit__(self, *args):
            return False
        def read(self, limit):
            return b'<script>player = {file: "https://cdn.test/movie.m3u8"};</script>'

    monkeypatch.setattr(engine.urllib.request, "urlopen", lambda *a, **k: Response())
    assert engine._embedded_candidates("https://catalog.test/watch/1") == [
        "https://cdn.test/movie.m3u8"
    ]


def test_embed_parser_collects_same_origin_player_scripts():
    parser = engine._EmbedParser()
    parser.feed('<script src="/assets/player.js"></script>')
    assert parser.scripts == ["/assets/player.js"]


def test_embedded_candidates_scans_bounded_same_origin_player_script(monkeypatch):
    class Headers:
        def __init__(self, content_type):
            self.content_type = content_type
        def get(self, key, default=""):
            return self.content_type if key == "Content-Type" else default

    class Response:
        def __init__(self, body, content_type):
            self.body = body
            self.headers = Headers(content_type)
        def __enter__(self):
            return self
        def __exit__(self, *args):
            return False
        def read(self, limit):
            return self.body[:limit]

    def fake_open(request, timeout=None):
        if request.full_url.endswith("/assets/player.js"):
            return Response(b'player = {file: "https://cdn.test/episode.m3u8"};', "application/javascript")
        return Response(b'<script src="/assets/player.js"></script>', "text/html")

    monkeypatch.setattr(engine.urllib.request, "urlopen", fake_open)
    assert engine._embedded_candidates("https://catalog.test/watch/1") == [
        "https://cdn.test/episode.m3u8"
    ]


def test_candidate_url_rejects_local_and_non_http_targets():
    assert engine._candidate_url("https://catalog.test/watch", "http://127.0.0.1/admin") is None
    assert engine._candidate_url("https://catalog.test/watch", "http://localhost/player") is None
    assert engine._candidate_url("https://catalog.test/watch", "javascript:alert(1)") is None
    assert engine._candidate_url("https://catalog.test/watch", "https://cdn.test/video.m3u8") == "https://cdn.test/video.m3u8"


def test_embedded_candidate_records_follow_two_nested_player_hops(monkeypatch):
    class Headers:
        def __init__(self, content_type):
            self.content_type = content_type

        def get(self, key, default=""):
            return self.content_type if key == "Content-Type" else default

    class Response:
        def __init__(self, body, content_type="text/html"):
            self.body = body
            self.headers = Headers(content_type)

        def __enter__(self):
            return self

        def __exit__(self, *args):
            return False

        def read(self, limit):
            return self.body[:limit]

    pages = {
        "https://catalog.test/watch/1": b'<iframe src="/embed/1"></iframe>',
        "https://catalog.test/embed/1": b'<iframe src="/player/2"></iframe>',
        "https://catalog.test/player/2": b'<video><source src="https://cdn.test/master.m3u8"></video>',
    }
    requests = []

    def fake_open(request, timeout=None):
        requests.append(request)
        url = request.full_url
        if url in pages:
            return Response(pages[url])
        if url == "https://cdn.test/master.m3u8":
            return Response(b"#EXTM3U", "application/vnd.apple.mpegurl")
        raise AssertionError(f"unexpected URL: {url}")

    monkeypatch.setattr(engine.urllib.request, "urlopen", fake_open)
    records = engine._embedded_candidate_records("https://catalog.test/watch/1")
    by_url = {item["url"]: item["referer"] for item in records}
    assert by_url["https://catalog.test/embed/1"] == "https://catalog.test/watch/1"
    assert by_url["https://catalog.test/player/2"] == "https://catalog.test/embed/1"
    assert by_url["https://cdn.test/master.m3u8"] == "https://catalog.test/player/2"
    assert requests[2].headers.get("Referer") == "https://catalog.test/embed/1"


def test_nested_player_extraction_passes_immediate_referer_to_download(monkeypatch):
    class FakeYdl:
        params = {}

        def extract_info(self, url, download=False):
            if url == "https://catalog.test/watch/1":
                raise ValueError("catalog page has no supported video")
            if url == "https://player.test/embed/1":
                assert self.params["http_headers"]["Referer"] == "https://catalog.test/watch/1"
                raise ValueError("outer player embeds another player")
            if url == "https://player.test/inner/2":
                assert self.params["http_headers"]["Referer"] == "https://player.test/embed/1"
                return {"id": "episode", "formats": [{"format_id": "hls"}]}
            raise AssertionError(url)

    monkeypatch.setattr(engine, "_embedded_candidate_records", lambda url, ydl=None: [
        {"url": "https://player.test/embed/1", "referer": "https://catalog.test/watch/1"},
        {"url": "https://player.test/inner/2", "referer": "https://player.test/embed/1"},
    ])
    result = engine._extract_with_embeds(FakeYdl(), "https://catalog.test/watch/1", engine._Collect())
    assert result["id"] == "episode"
    assert result["_tahmeel_referer"] == "https://player.test/embed/1"


def test_nested_seasons_flatten_into_grouped_episode_items():
    data = {
        "title": "Series",
        "entries": [
            {
                "title": "Season 1",
                "entries": [
                    {"title": "Episode 1", "webpage_url": "https://site.test/s1/e1", "formats": [{}]},
                    {"title": "Episode 2", "webpage_url": "https://site.test/s1/e2"},
                ],
            },
            {
                "title": "Season 2",
                "entries": [
                    {"title": "Episode 1", "webpage_url": "https://site.test/s2/e1"},
                ],
            },
        ],
    }
    payload = engine._playlist_payload("https://site.test/series", data, engine._Collect())
    assert [item["title"] for item in payload["items"]] == ["Episode 1", "Episode 2", "Episode 1"]
    assert [item["groupTitle"] for item in payload["items"]] == ["Season 1", "Season 1", "Season 2"]
    assert [item["url"] for item in payload["items"]] == [
        "https://site.test/s1/e1", "https://site.test/s1/e2", "https://site.test/s2/e1"
    ]


def test_single_top_level_season_with_nested_episodes_is_a_playlist():
    entries = [
        {"title": "Season 1", "entries": [{"title": "E1"}, {"title": "E2"}]},
    ]
    flattened = list(engine._flatten_playlist_entries(entries))
    assert len(flattened) == 2
    assert [group for _, group in flattened] == ["Season 1", "Season 1"]


def test_gallery_info_extracts_ordered_reader_pages(monkeypatch):
    class Headers:
        def get(self, key, default=""):
            return "text/html" if key == "Content-Type" else default

    class Response:
        headers = Headers()

        def __enter__(self):
            return self

        def __exit__(self, *args):
            return False

        def read(self, limit):
            return b"""<html><head><title>Chapter 1</title></head>
            <body><div class='chapter-reader'>
            <img data-src='/pages/001.jpg'><img data-src='/pages/002.jpg'>
            </div></body></html>"""

    monkeypatch.setattr(engine.urllib.request, "urlopen", lambda *a, **k: Response())
    result = engine._gallery_info("https://manga.test/series/chapter-1")
    assert result["title"] == "Chapter 1"
    assert result["images"] == [
        "https://manga.test/pages/001.jpg", "https://manga.test/pages/002.jpg"
    ]



def test_gallery_info_recognizes_numeric_manga_chapter_url(monkeypatch):
    class Headers:
        def get(self, key, default=""):
            return "text/html" if key == "Content-Type" else default

    class Response:
        headers = Headers()

        def __enter__(self):
            return self

        def __exit__(self, *args):
            return False

        def read(self, limit):
            return b"""<html><head><title>Chapter 1</title></head>
            <body><div class='reader-content'>
            <img data-src='/pages/001.jpg'><img data-src='/pages/002.jpg'>
            </div></body></html>"""

    monkeypatch.setattr(engine.urllib.request, "urlopen", lambda *a, **k: Response())
    result = engine._gallery_info("https://starzmanga.org/manga/sss-class-suicide-hunter/1/")
    assert result is not None
    assert result["title"] == "Chapter 1"
    assert len(result["images"]) == 2


def test_gallery_download_creates_complete_ordered_cbz(monkeypatch, tmp_path):
    import zipfile

    monkeypatch.setattr(engine, "_gallery_info", lambda url: {
        "title": "Chapter 7",
        "images": ["https://cdn.test/001.jpg", "https://cdn.test/002.jpg"],
    })

    class Headers:
        def get(self, key, default=""):
            return "image/jpeg" if key == "Content-Type" else default

    class Response:
        headers = Headers()

        def __init__(self, body):
            self.body = body
            self.sent = False

        def __enter__(self):
            return self

        def __exit__(self, *args):
            return False

        def close(self):
            pass

        def read(self, limit):
            if self.sent:
                return b""
            self.sent = True
            return self.body

    payloads = {
        "https://cdn.test/001.jpg": b"first-image-bytes",
        "https://cdn.test/002.jpg": b"second-image-bytes",
    }

    def fake_open(request, timeout=None):
        return Response(payloads[request.full_url])

    monkeypatch.setattr(engine.urllib.request, "urlopen", fake_open)
    result = engine._download_gallery(
        "https://manga.test/chapter-7", str(tmp_path), lambda percent, speed: False, engine._Collect()
    )
    assert result["ok"] is True
    assert result["files"][0].endswith(".cbz")
    with zipfile.ZipFile(result["files"][0]) as archive:
        assert archive.namelist() == ["0001.jpg", "0002.jpg"]
        assert archive.read("0001.jpg") == b"first-image-bytes"
        assert archive.read("0002.jpg") == b"second-image-bytes"



def test_numeric_chapter_path_is_not_parsed_as_series_collection(monkeypatch):
    def unexpected(*args, **kwargs):
        raise AssertionError("chapter pages must bypass the series collection parser")
    monkeypatch.setattr(engine.urllib.request, "urlopen", unexpected)
    assert engine._gallery_collection_info(
        "https://starzmanga.org/manga/sss-class-suicide-hunter/1/"
    ) is None


def test_manga_collection_lists_chapters_for_batch_selection(monkeypatch):
    class Headers:
        def get(self, key, default=""):
            return "text/html" if key == "Content-Type" else default

    class Response:
        headers = Headers()

        def __enter__(self):
            return self

        def __exit__(self, *args):
            return False

        def read(self, limit):
            return b"""<html><head><title>My Manga</title></head><body>
            <a class='chapter-link' href='/manga/my-manga/chapter-1'>Chapter 1</a>
            <a class='chapter-link' href='/manga/my-manga/chapter-2'>Chapter 2</a>
            </body></html>"""

    monkeypatch.setattr(engine.urllib.request, "urlopen", lambda *a, **k: Response())
    result = engine._gallery_collection_info("https://manga.test/manga/my-manga")
    assert result["title"] == "My Manga"
    assert [item["title"] for item in result["items"]] == ["Chapter 1", "Chapter 2"]
    assert all(item["groupTitle"] == "Chapters" for item in result["items"])
    assert result["options"][0]["id"] == "cbz"


def test_impersonation_probe_uses_yt_dlp_target_validation(monkeypatch):
    class RejectingYDL:
        def __init__(self, options):
            assert options["impersonate"] == "chrome"
            raise AssertionError('Impersonate target "chrome" is not available')

    monkeypatch.setattr(engine, "_ytdlp", lambda: type("FakeYtDlp", (), {"YoutubeDL": RejectingYDL}))
    monkeypatch.setattr(engine, "_curl_cffi_state", None)
    monkeypatch.setattr(engine, "_curl_cffi_error", None)
    assert engine._curl_cffi_available() is False
    assert "AssertionError" in engine._curl_cffi_error


def test_impersonation_probe_accepts_yt_dlp_supported_target(monkeypatch):
    class AcceptingYDL:
        def __init__(self, options):
            assert options["impersonate"] == "chrome"

        def close(self):
            pass

    monkeypatch.setattr(engine, "_ytdlp", lambda: type("FakeYtDlp", (), {"YoutubeDL": AcceptingYDL}))
    monkeypatch.setattr(engine, "_curl_cffi_state", None)
    monkeypatch.setattr(engine, "_curl_cffi_error", None)
    assert engine._curl_cffi_available() is True
    assert engine._curl_cffi_error is None
