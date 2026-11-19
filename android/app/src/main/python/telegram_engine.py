"""Local Telegram MTProto integration.

Authentication/session material is supplied by the Android layer and is never written
by this module. Callers encrypt the returned StringSession with Android Keystore.
"""
import asyncio
import json
import mimetypes
import os
import re
import time
from urllib.parse import urlsplit

from telethon import TelegramClient
from telethon.errors import SessionPasswordNeededError
from telethon.sessions import StringSession
from telethon.tl.types import PeerChannel


class TelegramError(Exception):
    pass


def _run(coro):
    # PyBridge invokes this module from a worker thread, so each call owns its event loop.
    return asyncio.run(coro)


def _client(api_id, api_hash, session):
    if not api_id or not api_hash:
        raise TelegramError("Telegram API ID and API hash are required")
    return TelegramClient(StringSession(session or ""), int(api_id), str(api_hash))


def _parse_link(url):
    parsed = urlsplit(url)
    if (len(url) > 8192 or parsed.scheme not in ("http", "https")
            or parsed.username or parsed.password
            or (parsed.hostname or "").lower() not in ("t.me", "www.t.me", "telegram.me", "www.telegram.me")):
        raise TelegramError("unsupported Telegram link")
    parts = [p for p in parsed.path.split("/") if p]
    if not parts:
        raise TelegramError("link a Telegram post or channel")
    if parts[0] == "s":
        parts = parts[1:]
    if parts[0].startswith("+") or parts[0] == "joinchat":
        raise TelegramError("invite links are not downloaded automatically; open the channel in Telegram first")
    if parts[0] == "c":
        if len(parts) >= 3:
            return PeerChannel(int(parts[1])), int(parts[2]), True
        return PeerChannel(int(parts[1])), None, True
    if len(parts) >= 2 and parts[1].isdigit():
        return parts[0], int(parts[1]), False
    return parts[0], None, False


def _title(message):
    file = getattr(message, "file", None)
    name = getattr(file, "name", None) if file else None
    caption = (getattr(message, "message", None) or "").strip()
    return name or caption[:100] or f"Telegram_{message.id}"


def _sha256_file(path):
    import hashlib
    digest = hashlib.sha256()
    with open(path, "rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def _message_info(message, url):
    file = getattr(message, "file", None)
    if not file:
        raise TelegramError("this Telegram post has no downloadable file")
    mime = getattr(file, "mime_type", None) or mimetypes.guess_type(getattr(file, "name", "") or "")[0] or "application/octet-stream"
    size = getattr(file, "size", None)
    duration = getattr(file, "duration", None)
    return {
        "ok": True, "type": "single", "title": _title(message), "thumbnail": None,
        "duration": duration, "uploader": "Telegram", "site": "Telegram",
        "mime": mime, "options": [{"id": "best", "kind": "audio" if mime.startswith("audio/") else "video",
                                   "quality": 0, "label": "Original", "size": size}],
    }


async def _resolve(client, url):
    peer, message_id, private_link = _parse_link(url)
    if isinstance(peer, PeerChannel):
        # Private /c/ links carry no access hash. Loading the account's dialogs resolves
        # the channel only when this signed-in account is already a member.
        await client.get_dialogs(limit=None)
    entity = await client.get_entity(peer)
    if message_id is not None:
        message = await client.get_messages(entity, ids=message_id)
        if not message:
            raise TelegramError("Telegram post not found or not accessible to this account")
        return entity, [message], private_link
    # A channel URL without a message ID becomes a playlist of its latest media posts.
    recent = await client.get_messages(entity, limit=60)
    media = [m for m in recent if m and getattr(m, "file", None)][:30]
    if not media:
        raise TelegramError("no downloadable media found in this channel")
    return entity, media, private_link


async def info(url, api_id, api_hash, session):
    client = _client(api_id, api_hash, session)
    try:
        await client.connect()
        if not await client.is_user_authorized():
            raise TelegramError("connect a Telegram account in Settings to access this post")
        entity, messages, private_link = await _resolve(client, url)
        if len(messages) == 1:
            return _message_info(messages[0], url)
        username = getattr(entity, "username", None)
        channel_id = getattr(entity, "id", None)
        items = []
        for message in messages:
            item_url = f"https://t.me/{username}/{message.id}" if username else f"https://t.me/c/{channel_id}/{message.id}"
            items.append({"url": item_url, "title": _title(message), "duration": getattr(getattr(message, "file", None), "duration", None), "thumbnail": None})
        all_audio = all(
            (getattr(getattr(message, "file", None), "mime_type", None) or "").startswith("audio/")
            for message in messages
        )
        return {
            "ok": True, "type": "playlist", "title": getattr(entity, "title", None) or getattr(entity, "username", None) or "Telegram",
            "site": "Telegram", "thumbnail": None, "items": items,
            "options": [
                {"id": "best", "kind": "audio" if all_audio else "video", "quality": 0, "label": "Original", "size": None},
            ],
        }
    finally:
        await client.disconnect()


async def download(url, option_id, out_dir, progress_cb, api_id, api_hash, session):
    client = _client(api_id, api_hash, session)
    try:
        await client.connect()
        if not await client.is_user_authorized():
            raise TelegramError("Telegram session expired; reconnect in Settings")
        entity, messages, _ = await _resolve(client, url)
        message = messages[0]
        file = getattr(message, "file", None)
        if not file:
            raise TelegramError("this Telegram post has no downloadable file")
        os.makedirs(out_dir, exist_ok=True)
        name = getattr(file, "name", None) or f"telegram_{message.id}{getattr(file, 'ext', None) or '.bin'}"
        name = re.sub(r'[\\\\/:*?"<>|\\x00-\\x1f]', "_", os.path.basename(name))[:120] or f"telegram_{message.id}.bin"
        path = os.path.join(out_dir, name)
        total = getattr(file, "size", None)
        offset = os.path.getsize(path) if os.path.isfile(path) else 0
        if total and offset > total:
            os.remove(path)
            offset = 0
        start_offset = offset
        started = time.monotonic()

        def progress(current):
            elapsed = max(time.monotonic() - started, 0.001)
            speed = max(current - start_offset, 0) / elapsed
            percent = (100.0 * current / total) if total else 0.0
            report = getattr(progress_cb, "onProgress", progress_cb)
            if report(percent, speed):
                raise RuntimeError("download canceled")

        progress(offset)
        mode = "ab" if offset else "wb"
        with open(path, mode) as output:
            async for chunk in client.iter_download(
                message, offset=offset, request_size=512 * 1024, file_size=total
            ):
                output.write(chunk)
                offset += len(chunk)
                progress(offset)
        if not os.path.isfile(path) or (total and os.path.getsize(path) != total):
            raise TelegramError("Telegram download ended before the complete file was saved")
        mime = getattr(file, "mime_type", None) or mimetypes.guess_type(path)[0] or "application/octet-stream"
        return {"ok": True, "files": [path], "file_sizes": [os.path.getsize(path)], "sha256": [_sha256_file(path)], "title": _title(message), "mime": mime, "audio_only": mime.startswith("audio/")}
    finally:
        await client.disconnect()


async def send_code(api_id, api_hash, phone, session):
    client = _client(api_id, api_hash, session)
    try:
        await client.connect()
        sent = await client.send_code_request(phone)
        return {"ok": True, "session": client.session.save(), "phone_code_hash": sent.phone_code_hash}
    finally:
        await client.disconnect()


async def sign_in_code(api_id, api_hash, phone, code, phone_code_hash, session):
    client = _client(api_id, api_hash, session)
    try:
        await client.connect()
        try:
            await client.sign_in(phone=phone, code=code, phone_code_hash=phone_code_hash)
        except SessionPasswordNeededError:
            return {"ok": False, "code": "password_required", "session": client.session.save()}
        return {"ok": True, "session": client.session.save()}
    finally:
        await client.disconnect()


async def sign_in_password(api_id, api_hash, password, session):
    client = _client(api_id, api_hash, session)
    try:
        await client.connect()
        await client.sign_in(password=password)
        return {"ok": True, "session": client.session.save()}
    finally:
        await client.disconnect()


async def status(api_id, api_hash, session):
    if not session:
        return {"ok": True, "authorized": False}
    client = _client(api_id, api_hash, session)
    try:
        await client.connect()
        if not await client.is_user_authorized():
            return {"ok": True, "authorized": False}
        me = await client.get_me()
        name = " ".join(x for x in (getattr(me, "first_name", None), getattr(me, "last_name", None)) if x)
        return {"ok": True, "authorized": True, "name": name or getattr(me, "username", None) or "Telegram"}
    finally:
        await client.disconnect()


async def logout(api_id, api_hash, session):
    if not session:
        return {"ok": True}
    client = _client(api_id, api_hash, session)
    try:
        await client.connect()
        if await client.is_user_authorized():
            await client.log_out()
        return {"ok": True}
    finally:
        await client.disconnect()


def _call(fn, *args):
    try:
        return json.dumps(_run(fn(*args)), ensure_ascii=False)
    except Exception as exc:
        msg = str(exc)
        low = msg.lower()
        code = "private" if any(x in low for x in ("private", "not accessible", "auth", "login", "connect a telegram")) else "network" if any(x in low for x in ("timeout", "connection", "network")) else "unsupported"
        return json.dumps({"ok": False, "code": code, "message": msg[:220]}, ensure_ascii=False)


def info_json(url, api_id, api_hash, session):
    return _call(info, url, api_id, api_hash, session)


def download_json(url, option_id, out_dir, progress_cb, api_id, api_hash, session):
    try:
        return json.dumps(_run(download(url, option_id, out_dir, progress_cb, api_id, api_hash, session)), ensure_ascii=False)
    except Exception as exc:
        msg = str(exc)
        code = "canceled" if "canceled" in msg.lower() else "integrity" if any(x in msg.lower() for x in ("incomplete", "complete file", "saved file")) else "private" if any(x in msg.lower() for x in ("private", "not accessible", "auth", "login")) else "unsupported" if any(x in msg.lower() for x in ("no downloadable", "invite links", "unsupported telegram link", "link a telegram")) else "network"
        return json.dumps({"ok": False, "code": code, "message": msg[:220]}, ensure_ascii=False)


def send_code_json(api_id, api_hash, phone, session):
    return _call(send_code, api_id, api_hash, phone, session)


def sign_in_code_json(api_id, api_hash, phone, code, phone_code_hash, session):
    return _call(sign_in_code, api_id, api_hash, phone, code, phone_code_hash, session)


def sign_in_password_json(api_id, api_hash, password, session):
    return _call(sign_in_password, api_id, api_hash, password, session)


def status_json(api_id, api_hash, session):
    return _call(status, api_id, api_hash, session)


def logout_json(api_id, api_hash, session):
    return _call(logout, api_id, api_hash, session)
