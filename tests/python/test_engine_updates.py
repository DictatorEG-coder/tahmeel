import hashlib
import json

import pytest

import engine


@pytest.fixture(autouse=True)
def reset_engine_state(monkeypatch):
    monkeypatch.setattr(engine, "_data_dir", None)
    monkeypatch.setattr(engine, "_store", False)
    monkeypatch.setattr(engine.sys, "path", list(engine.sys.path))


def _configured(tmp_path, monkeypatch, current="2026.11.23", latest="2026.12.01", store=False):
    monkeypatch.setattr(engine, "_version", lambda: current)
    monkeypatch.setattr(
        engine,
        "_fetch",
        lambda url: json.dumps({"tag_name": latest}).encode("utf-8"),
    )
    engine.configure(str(tmp_path), store=store)


def test_check_update_reports_newer_release(tmp_path, monkeypatch):
    _configured(tmp_path, monkeypatch)
    result = json.loads(engine.check_update())

    assert result["ok"] is True
    assert result["engine"] == "yt-dlp"
    assert result["current"] == "2026.11.23"
    assert result["latest"] == "2026.12.01"
    assert result["update_available"] is True


def test_check_update_does_not_offer_same_release(tmp_path, monkeypatch):
    _configured(tmp_path, monkeypatch, current="2026.12.01", latest="2026.12.01")
    result = json.loads(engine.check_update())

    assert result["ok"] is True
    assert result["update_available"] is False


def test_store_build_disables_engine_updates(tmp_path, monkeypatch):
    def unexpected_fetch(_url):
        raise AssertionError("store build must not contact the update endpoint")

    monkeypatch.setattr(engine, "_version", lambda: "2026.11.23")
    monkeypatch.setattr(engine, "_fetch", unexpected_fetch)
    engine.configure(str(tmp_path), store=True)

    result = json.loads(engine.check_update())

    assert result["ok"] is True
    assert result["enabled"] is False
    assert result["update_available"] is False



def test_failed_activation_restores_previous_engine_file(tmp_path, monkeypatch):
    calls = {"version": 0}

    def version():
        calls["version"] += 1
        if calls["version"] == 1:
            return "2026.01.01"
        raise RuntimeError("invalid downloaded zipapp")

    monkeypatch.setattr(engine, "_version", version)
    engine.configure(str(tmp_path), store=False)
    target = tmp_path / "ytdlp" / "yt-dlp"
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_bytes(b"previous-good-engine")
    calls["version"] = 0

    blob = b"invalid-but-checksummed-engine"
    checksum = hashlib.sha256(blob).hexdigest()

    def fetch(url):
        if url == engine._API_LATEST:
            return json.dumps({"tag_name": "2026.02.01"}).encode("utf-8")
        if url.endswith("/SHA2-256SUMS"):
            return f"{checksum}  yt-dlp\\n".encode("utf-8")
        raise AssertionError(f"unexpected URL: {url}")

    class FakeResponse:
        headers = {"Content-Length": str(len(blob))}

        def __enter__(self):
            return self

        def __exit__(self, *_args):
            return False

        def read(self, _size=-1):
            nonlocal sent
            if sent:
                return b""
            sent = True
            return blob

    sent = False
    progress = []
    monkeypatch.setattr(engine, "_fetch", fetch)
    monkeypatch.setattr(engine.urllib.request, "urlopen", lambda *_args, **_kwargs: FakeResponse())
    result = json.loads(engine.update(lambda percent, _speed: progress.append(percent) or False))

    assert result["ok"] is False
    assert progress[-3:] == [85.0, 88.0, 92.0]
    assert target.read_bytes() == b"previous-good-engine"
    assert not (target.parent / "yt-dlp.bak").exists()



def test_configure_recovers_backup_after_process_interruption(tmp_path, monkeypatch):
    monkeypatch.setattr(engine, "_version", lambda: "2026.01.01")
    folder = tmp_path / "ytdlp"
    folder.mkdir()
    target = folder / "yt-dlp"
    backup = folder / "yt-dlp.bak"
    target.write_bytes(b"new-engine-before-crash")
    backup.write_bytes(b"previous-good-engine")

    engine.configure(str(tmp_path), store=False)

    assert target.read_bytes() == b"previous-good-engine"
    assert not backup.exists()
