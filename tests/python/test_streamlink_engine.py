import io
import json

import streamlink_engine


class FakeHLSStream:
    @classmethod
    def shortname(cls):
        return "hls"

    def open(self):
        return io.BytesIO(b"fake transport stream")


class FakeMuxedStream:
    @classmethod
    def shortname(cls):
        return "muxed-hls"

    def open(self):
        return io.BytesIO(b"must not be selected")


class FakeSession:
    def __init__(self, streams):
        self._streams = streams

    def streams(self, _url):
        return self._streams


def test_info_lists_only_supported_non_muxed_streams(monkeypatch):
    monkeypatch.setattr(streamlink_engine, "_is_finite", lambda _stream: True)
    monkeypatch.setattr(
        streamlink_engine,
        "_session",
        lambda: FakeSession({
            "best": FakeHLSStream(),
            "1080p": FakeHLSStream(),
            "muxed": FakeMuxedStream(),
        }),
    )

    result = json.loads(streamlink_engine.info("https://example.test/vod"))

    assert result["ok"] is True
    assert result["engine"] == "streamlink"
    assert result["live"] is False
    assert [item["id"] for item in result["options"]] == ["streamlink:best", "streamlink:1080p"]
    assert result["options"][1]["quality"] == 1080


def test_download_writes_stream_to_atomic_ts_file(tmp_path, monkeypatch):
    monkeypatch.setattr(streamlink_engine, "_is_finite", lambda _stream: True)
    monkeypatch.setattr(
        streamlink_engine,
        "_session",
        lambda: FakeSession({"best": FakeHLSStream()}),
    )
    progress = []

    result = json.loads(
        streamlink_engine.download(
            "https://example.test/vod",
            "streamlink:best",
            str(tmp_path),
            lambda percent, speed: progress.append((percent, speed)) or False,
        )
    )

    assert result["ok"] is True
    output = tmp_path / result["files"][0].split("/")[-1]
    assert output.suffix == ".ts"
    assert output.read_bytes() == b"fake transport stream"
    assert progress[0][0] == -1.0
    assert progress[-1][0] == 100.0
    assert not list(tmp_path.glob(".streamlink-*.part"))


def test_cancelled_download_removes_temporary_output(tmp_path, monkeypatch):
    monkeypatch.setattr(streamlink_engine, "_is_finite", lambda _stream: True)
    monkeypatch.setattr(
        streamlink_engine,
        "_session",
        lambda: FakeSession({"best": FakeHLSStream()}),
    )
    calls = {"count": 0}

    def cancel_after_start(_percent, _speed):
        calls["count"] += 1
        return calls["count"] >= 2

    result = json.loads(
        streamlink_engine.download(
            "https://example.test/vod",
            "best",
            str(tmp_path),
            cancel_after_start,
        )
    )

    assert result["ok"] is False
    assert result["code"] == "canceled"
    assert not list(tmp_path.glob("*"))
    assert not list(tmp_path.glob(".streamlink-*.part"))


def test_no_compatible_stream_returns_unsupported(monkeypatch):
    monkeypatch.setattr(
        streamlink_engine,
        "_session",
        lambda: FakeSession({"muxed": FakeMuxedStream()}),
    )

    result = json.loads(streamlink_engine.info("https://example.test/vod"))

    assert result["ok"] is False
    assert result["code"] == "unsupported"


def test_live_hls_playlist_is_rejected():
    class Response:
        text = "#EXTM3U\n#EXTINF:6.0,segment.ts"

        def close(self):
            pass

    class Http:
        def get(self, _url, **_kwargs):
            return Response()

    class LiveHLS:
        url = "https://example.test/live.m3u8"
        args = {}
        session = type("Session", (), {"http": Http()})()

        @classmethod
        def shortname(cls):
            return "hls"

    assert streamlink_engine._is_finite(LiveHLS()) is False


def test_vod_hls_playlist_is_accepted():
    class Response:
        text = "#EXTM3U\n#EXTINF:6.0,segment.ts\n#EXT-X-ENDLIST"

        def close(self):
            pass

    class Http:
        def get(self, _url, **_kwargs):
            return Response()

    class VodHLS:
        url = "https://example.test/vod.m3u8"
        args = {}
        session = type("Session", (), {"http": Http()})()

        @classmethod
        def shortname(cls):
            return "hls"

    assert streamlink_engine._is_finite(VodHLS()) is True


def test_streamlink_session_initializes():
    session = streamlink_engine._session()

    assert session.get_option("stream-timeout") == streamlink_engine._IDLE_TIMEOUT
    assert session.get_option("http-timeout") == 20
    assert session.get_option("stream-segment-timeout") == 15
    assert session.get_option("hls-live-edge") == 3



def test_blocking_read_timeout_fails_cleanly_and_removes_partial_file(tmp_path, monkeypatch):
    class StalledStream(FakeHLSStream):
        def open(self):
            class Reader:
                def __init__(self):
                    self.calls = 0

                def read(self, _size):
                    self.calls += 1
                    if self.calls == 1:
                        return b"initial-data"
                    raise TimeoutError("read timed out")

                def close(self):
                    pass

            return Reader()

    monkeypatch.setattr(streamlink_engine, "_is_finite", lambda _stream: True)
    monkeypatch.setattr(
        streamlink_engine,
        "_session",
        lambda: FakeSession({"best": StalledStream()}),
    )

    result = json.loads(
        streamlink_engine.download(
            "https://example.test/vod",
            "streamlink:best",
            str(tmp_path),
            lambda _percent, _speed: False,
        )
    )

    assert result["ok"] is False
    assert result["code"] == "network"
    assert not list(tmp_path.glob("*"))
    assert not list(tmp_path.glob(".streamlink-*.part"))
