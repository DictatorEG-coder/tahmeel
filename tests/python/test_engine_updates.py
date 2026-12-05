import json

import engine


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
