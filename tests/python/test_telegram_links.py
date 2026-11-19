import importlib.util
import sys
import types
from pathlib import Path


def _load_telegram_engine(monkeypatch):
    telethon = types.ModuleType("telethon")
    telethon.TelegramClient = object
    errors = types.ModuleType("telethon.errors")
    errors.SessionPasswordNeededError = type("SessionPasswordNeededError", (Exception,), {})
    sessions = types.ModuleType("telethon.sessions")
    sessions.StringSession = lambda value: value
    tl = types.ModuleType("telethon.tl")
    tl_types = types.ModuleType("telethon.tl.types")

    class PeerChannel:
        def __init__(self, channel_id):
            self.channel_id = channel_id

    tl_types.PeerChannel = PeerChannel
    tl.types = tl_types
    telethon.errors = errors
    telethon.sessions = sessions
    telethon.tl = tl
    for name, module in (
        ("telethon", telethon),
        ("telethon.errors", errors),
        ("telethon.sessions", sessions),
        ("telethon.tl", tl),
        ("telethon.tl.types", tl_types),
    ):
        monkeypatch.setitem(sys.modules, name, module)

    source = Path(__file__).parents[2] / "android/app/src/main/python/telegram_engine.py"
    spec = importlib.util.spec_from_file_location("telegram_engine_test", source)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module, PeerChannel


def test_public_telegram_post_link(monkeypatch):
    module, _ = _load_telegram_engine(monkeypatch)
    peer, message_id, private = module._parse_link("https://t.me/public_channel/12345")
    assert peer == "public_channel"
    assert message_id == 12345
    assert private is False


def test_private_telegram_post_link(monkeypatch):
    module, PeerChannel = _load_telegram_engine(monkeypatch)
    peer, message_id, private = module._parse_link("https://t.me/c/987654321/12345")
    assert isinstance(peer, PeerChannel)
    assert peer.channel_id == 987654321
    assert message_id == 12345
    assert private is True


def test_channel_root_and_embed_style_links(monkeypatch):
    module, _ = _load_telegram_engine(monkeypatch)
    peer, message_id, private = module._parse_link("https://t.me/s/public_channel")
    assert peer == "public_channel"
    assert message_id is None
    assert private is False


def test_telegram_link_parser_rejects_non_telegram_hosts(monkeypatch):
    module, _ = _load_telegram_engine(monkeypatch)
    try:
        module._parse_link("https://t.me.evil.example/channel/123")
    except module.TelegramError:
        pass
    else:
        raise AssertionError("non-Telegram host was accepted")
