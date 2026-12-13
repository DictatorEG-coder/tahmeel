"""yt-dlp wrapper used by the Android app through Chaquopy.

Every public function returns a JSON string and never raises, so the Kotlin side only has
to parse one shape: {"ok": true, ...} or {"ok": false, "code": ..., "message": ...}.
"""
import hashlib
import html
import importlib
import ipaddress
import json
import shutil
import os
import re
import sys
import tempfile
import threading
import time
import traceback
import urllib.request
import zipfile
from html.parser import HTMLParser
from urllib.parse import urljoin, urlparse
from concurrent.futures import ThreadPoolExecutor

# Bumped whenever engine.py changes; signed engine updates only apply when newer than this.
ENGINE_VERSION = "1.4.8"

_RELEASES = "https://github.com/yt-dlp/yt-dlp/releases"
_API_LATEST = "https://api.github.com/repos/yt-dlp/yt-dlp/releases/latest"
_TIMEOUT = 15
# Total time one extraction (all YouTube clients together) may take before the user gets a reason instead of a spinner.
_EXTRACT_BUDGET = 75
# Fragments of HLS/DASH streams fetched at once; yt-dlp ignores this for plain single-file downloads.
_FRAGMENTS = 4
# The preview already extracted the link; the download right after it reuses that result.
_CACHE_TTL = 300
_DOWNLOAD_IDLE_TIMEOUT = 90
_cache = {}
_cache_lock = threading.Lock()
_data_dir = None
_qjs_path = None
_store = False
_data_saver = False
_curl_cffi_state = None
_curl_cffi_error = None
_curl_cffi_lock = threading.Lock()
# Never offered: Spotify audio is protected, and yt-dlp search pseudo-links are not something a person pastes.
_BLOCKED = ("spotify.com", "spotify.link", "ytsearch")
# The Google Play build also refuses YouTube.
_STORE_BLOCKED = ("youtube.com", "youtu.be", "youtube-nocookie.com")


class _Cancelled(Exception):
    pass


class EngineError(Exception):
    def __init__(self, code, message):
        super().__init__(message)
        self.code = code
        self.message = message


def configure(data_dir, qjs_path=None, store=False):
    """Puts a previously downloaded yt-dlp in front of the bundled one and records the QuickJS binary.

    The store build never loads downloaded code and refuses the sites in _STORE_BLOCKED.
    """
    global _data_dir, _qjs_path, _store
    _data_dir = data_dir
    _store = bool(store)
    _qjs_path = qjs_path if qjs_path and os.access(qjs_path, os.X_OK) else None
    path = _updated_path()
    if not _store and path:
        backup = path + ".bak"
        backup_tmp = backup + ".tmp"
        if os.path.isfile(backup):
            os.replace(backup, path)
        if os.path.isfile(backup_tmp):
            os.remove(backup_tmp)
        if os.path.isfile(path) and path not in sys.path:
            sys.path.insert(0, path)
        try:
            version = _version()
        except Exception:
            if path in sys.path:
                sys.path.remove(path)
            for name in [module for module in sys.modules if module == "yt_dlp" or module.startswith("yt_dlp.")]:
                del sys.modules[name]
            if os.path.isfile(path):
                os.remove(path)
            importlib.invalidate_caches()
            version = _version()
    else:
        version = _version()
    return json.dumps({"ok": True, "version": version})


def set_data_saver(enabled):
    """Reduce HLS/DASH parallel fragment requests when the user enables data saver."""
    global _data_saver
    _data_saver = bool(enabled)
    return _data_saver


def _updated_path():
    return os.path.join(_data_dir, "ytdlp", "yt-dlp") if _data_dir else None


def _check_allowed(url):
    low = url.lower()
    if any(h in low for h in _BLOCKED) or (_store and any(h in low for h in _STORE_BLOCKED)):
        raise EngineError("unsupported", "site not available in this build")


def _ytdlp():
    import yt_dlp
    return yt_dlp


def _version():
    return _ytdlp().version.__version__


def _classify(message):
    low = message.lower()
    if "impersonate target" in low or "curl_cffi" in low or "curl-cffi" in low:
        return "runtime"
    if "unsupported url" in low or "no suitable extractor" in low:
        return "unsupported"
    if any(k in low for k in ("registered users", "log in", "login", "sign in", "private", "not available", "unavailable", "removed", "age-restricted", "confirm your age")):
        return "private"
    if any(k in low for k in ("not found", "http error 404", "does not exist", "deleted", "no longer available")):
        return "missing"
    if any(k in low for k in ("urlopen", "timed out", "temporary failure", "connection", "network", "name resolution")):
        return "network"
    if any(k in low for k in ("cannot parse", "unable to extract", "unable to download webpage", "no video formats")):
        return "extractor"
    return "unknown"


def _safe(fn):
    def wrapper(*args, **kwargs):
        try:
            return json.dumps(fn(*args, **kwargs), ensure_ascii=False)
        except _Cancelled:
            return json.dumps({"ok": False, "code": "canceled", "message": "canceled"})
        except EngineError as e:
            return json.dumps({"ok": False, "code": e.code, "message": e.message})
        except Exception as e:  # noqa: BLE001 - last resort so Kotlin always gets JSON
            msg = str(e)
            return json.dumps({"ok": False, "code": _classify(msg), "message": msg[:300]})
    return wrapper


class _Collect:
    """yt-dlp logger that keeps its output so the app can show it when something fails on a real phone."""
    MAX_LINES = 500
    MAX_LINE = 400

    def __init__(self):
        self.lines = []
        self._t0 = time.time()
        self.check = None
        self.deadline = None

    def add(self, level, msg):
        # yt-dlp logs at every network step, so this is where a cancel gets noticed before any byte is downloaded.
        if self.check and self.check():
            raise _Cancelled()
        if self.deadline is not None and time.monotonic() > self.deadline:
            raise EngineError("network", "timeout: the site took too long to answer")
        if len(self.lines) >= self.MAX_LINES:
            if len(self.lines) == self.MAX_LINES:
                self.lines.append("... output truncated")
            return
        for part in str(msg).splitlines() or [""]:
            self.lines.append(f"+{time.time() - self._t0:6.1f}s {level}: {part[:self.MAX_LINE]}")

    def debug(self, msg):
        self.add("debug", msg)

    def info(self, msg):
        self.add("info", msg)

    def warning(self, msg):
        self.add("warn", msg)

    def error(self, msg):
        self.add("error", msg)

    def summary(self):
        # Never persist source URLs, signed media URLs, cookies, or local storage paths.
        phases = [line for line in self.lines if re.search(r"\b(phase|attempt|error|warn):", line)][-5:]
        traces = [line for line in self.lines if "traceback:" in line][-4:]
        lines = phases + traces
        safe = []
        for line in lines:
            line = re.sub(r"https?://\S+", "<url>", line)
            line = re.sub(
                r"(?i)\b(cookie|authorization|token|signature|sig|key|auth|expires)=([^&\s]+)",
                r"\1=<redacted>", line,
            )
            line = re.sub(r"(?i)(authorization|cookie):\s*\S+", r"\1: <redacted>", line)
            line = re.sub(r"/(?:data|storage|sdcard)/\S+", "<path>", line)
            safe.append(line[:180])
        return "\n".join(safe)[-1400:]


def _curl_cffi_available():
    """Probe the exact yt-dlp impersonation path once; curl_cffi alone is not sufficient."""
    global _curl_cffi_state, _curl_cffi_error
    if _curl_cffi_state is not None:
        return _curl_cffi_state
    with _curl_cffi_lock:
        if _curl_cffi_state is not None:
            return _curl_cffi_state
        try:
            # A raw curl_cffi.Session(impersonate="chrome") can succeed while yt-dlp
            # has failed to register its curl_cffi request handler or target map.
            # Constructing YoutubeDL with the exact option exercises yt-dlp's own
            # _impersonate_target_available validation without making a network call.
            ytdlp = _ytdlp()
            probe = ytdlp.YoutubeDL({
                "quiet": True,
                "no_warnings": True,
                "impersonate": "chrome",
            })
            close = getattr(probe, "close", None)
            if callable(close):
                close()
            _curl_cffi_state = True
            _curl_cffi_error = None
        except Exception as e:  # noqa: BLE001 - optional native transport must never block other sites.
            _curl_cffi_state = False
            _curl_cffi_error = f"{type(e).__name__}: {str(e)[:140]}"
    return _curl_cffi_state


def _runtime_summary():
    """Checks the actual bundled transport without making a network request."""
    parts = []
    try:
        parts.append(f"yt-dlp={_version()}")
    except Exception as e:
        parts.append(f"yt-dlp=unavailable ({type(e).__name__}: {str(e)[:100]})")
    if _curl_cffi_available():
        try:
            import curl_cffi
            parts.append(f"curl_cffi={getattr(curl_cffi, '__version__', 'installed')}; chrome=available")
        except Exception:
            parts.append("curl_cffi=available; chrome=available")
    else:
        parts.append(f"curl_cffi/chrome=unavailable ({_curl_cffi_error or 'probe failed'})")
    parts.append(f"quickjs={'available' if _qjs_path else 'unavailable'}")
    return "; ".join(parts)


def _logged(always):
    """Returns a short, redacted diagnostic tail only when an operation fails."""
    def deco(fn):
        def wrapper(*args):
            lg = _Collect()
            try:
                return json.dumps(fn(*args, lg=lg), ensure_ascii=False)
            except _Cancelled:
                out = {"ok": False, "code": "canceled", "message": "canceled"}
            except EngineError as e:
                out = {"ok": False, "code": e.code, "message": e.message}
            except Exception as e:  # noqa: BLE001 - last resort so Kotlin always gets JSON
                lg.add("traceback", traceback.format_exc())
                out = {"ok": False, "code": _classify(str(e)), "message": f"{type(e).__name__}: {str(e)[:300]}"}
            if out.get("code") != "canceled":
                out["diagnostic"] = lg.summary()
                out["runtime"] = _runtime_summary()
            return json.dumps(out, ensure_ascii=False)
        return wrapper
    return deco


def _cache_get(url, client):
    with _cache_lock:
        hit = _cache.get((url, client))
        if hit and time.time() - hit[0] < _CACHE_TTL:
            return hit[1]
        _cache.pop((url, client), None)
    return None


def _cache_put(url, client, data):
    with _cache_lock:
        if len(_cache) >= 8:
            _cache.pop(min(_cache, key=lambda k: _cache[k][0]), None)
        _cache[(url, client)] = (time.time(), data)


def _deadline_check(lg, started):
    """Raises a clear timeout once an extraction has used its whole budget."""
    if time.monotonic() - started > _EXTRACT_BUDGET:
        raise EngineError("network", "timeout: the site took too long to answer")



class _EmbedParser(HTMLParser):
    """Collect common HTML player URLs without executing remote page scripts."""
    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.urls = []
        self.scripts = []

    def handle_starttag(self, tag, attrs):
        values = dict(attrs)
        if tag == "script" and values.get("src"):
            self.scripts.append(values["src"])
        if tag in ("iframe", "video", "source", "embed"):
            for key in ("src", "data-src", "data-url", "data-video", "data-embed"):
                if values.get(key):
                    self.urls.append(values[key])
        if tag == "meta":
            prop = (values.get("property") or values.get("name") or "").lower()
            if prop in ("og:video", "og:video:url", "og:video:secure_url", "twitter:player:stream"):
                if values.get("content"):
                    self.urls.append(values["content"])
        for key in ("data-src", "data-video", "data-embed", "data-url", "data-file", "data-hls", "data-dash"):
            value = values.get(key)
            if value and any(token in value.lower() for token in (".m3u8", ".mpd", "http")):
                self.urls.append(value)


def _candidate_url(base_url, value, allow_assets=False):
    """Resolve a candidate and reject non-web, local, or private-network destinations."""
    value = html.unescape(str(value)).replace("\\/", "/").strip().strip(chr(34) + chr(39))
    if not value or value.startswith(("data:", "javascript:", "blob:")):
        return None
    absolute = urljoin(base_url, value)
    parsed = urlparse(absolute)
    if parsed.scheme not in ("http", "https") or not parsed.hostname:
        return None
    host = parsed.hostname.rstrip(".").lower()
    if host in ("localhost",) or host.endswith((".localhost", ".local", ".internal")):
        return None
    try:
        address = ipaddress.ip_address(host)
        if not address.is_global:
            return None
    except ValueError:
        pass
    if not allow_assets and parsed.path.lower().endswith((".js", ".css")):
        return None
    return absolute


def _candidate_is_media(url):
    path = urlparse(url).path.lower()
    return path.endswith((
        ".m3u8", ".mpd", ".mp4", ".m4v", ".mov", ".webm",
        ".mkv", ".mp3", ".m4a", ".aac", ".ogg", ".opus",
    ))


def _embedded_candidate_records(page_url, ydl=None):
    """Discover a bounded graph of nested player pages and media URLs.

    At most five HTML pages, four same-origin scripts per page, 2 MiB per page,
    1 MiB per script, and twelve candidate URLs are inspected. Scripts are never
    executed. Each result carries the immediate parent URL for Referer propagation.
    """
    queue = [(page_url, None, 0)]
    visited = set()
    records = []
    seen_candidates = set()
    opener = getattr(ydl, "urlopen", None)

    while queue and len(visited) < 5 and len(records) < 12:
        current_url, parent_url, depth = queue.pop(0)
        if current_url in visited:
            continue
        visited.add(current_url)
        headers = {
            "User-Agent": "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36",
            "Accept": "text/html,application/xhtml+xml",
        }
        if parent_url:
            headers["Referer"] = parent_url
        request = urllib.request.Request(current_url, headers=headers)
        try:
            response = opener(request) if opener else urllib.request.urlopen(request, timeout=_TIMEOUT)
            with response:
                content_type = response.headers.get("Content-Type", "").lower()
                if content_type and "html" not in content_type:
                    continue
                raw = response.read(2 * 1024 * 1024)
        except Exception:
            continue

        page = raw.decode("utf-8", errors="replace")
        parser = _EmbedParser()
        try:
            parser.feed(page)
        except Exception:
            pass

        decoded = html.unescape(page)
        decoded = re.sub(r"\\u002[fF]", "/", decoded)
        decoded = re.sub(r"\\u003[aA]", ":", decoded)
        decoded = re.sub(r"\\u0026", "&", decoded, flags=re.I)
        decoded = decoded.replace("\\/", "/")

        script_texts = []
        page_host = (urlparse(current_url).hostname or "").lower()
        for script_src in parser.scripts[:4]:
            script_url = _candidate_url(current_url, script_src, allow_assets=True)
            if not script_url:
                continue
            parsed_script = urlparse(script_url)
            if (parsed_script.hostname or "").lower() != page_host:
                continue
            script_request = urllib.request.Request(script_url, headers={"Referer": current_url})
            try:
                response = opener(script_request) if opener else urllib.request.urlopen(script_request, timeout=_TIMEOUT)
                with response:
                    script_texts.append(response.read(1024 * 1024).decode("utf-8", errors="replace"))
            except Exception:
                continue

        searchable = (decoded + "\n" + "\n".join(script_texts)).replace("\\/", "/")
        values = list(parser.urls)
        manifest_pattern = r"""(?:https?:)?//[^\s"'<>\\]+?\.(?:m3u8|mpd)(?:\?[^\s"'<>\\]*)?"""
        values.extend(re.findall(manifest_pattern, searchable, re.I))
        keyed_pattern = r"""(?i)\b(?:file|src|source|url|hls|dash|playlist|manifest)\b\s*["']?\s*[:=]\s*["']([^"']{8,2048})["']"""
        values.extend(re.findall(keyed_pattern, searchable))

        for value in values:
            candidate = _candidate_url(current_url, value)
            if not candidate or candidate == current_url or candidate in seen_candidates:
                continue
            seen_candidates.add(candidate)
            records.append({"url": candidate, "referer": current_url})
            if len(records) >= 12:
                break
            if depth < 2 and not _candidate_is_media(candidate):
                queue.append((candidate, current_url, depth + 1))
    return records[:12]


def _embedded_candidates(page_url, ydl=None):
    """Compatibility helper returning only candidate URLs."""
    return [item["url"] for item in _embedded_candidate_records(page_url, ydl)]


class _GalleryParser(HTMLParser):
    """Collect likely chapter-page images from a public reader page."""
    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.images = []
        self.title = ""
        self._in_title = False
        self.reader_marker = False

    def handle_starttag(self, tag, attrs):
        values = dict(attrs)
        marker = " ".join(str(values.get(k) or "") for k in ("class", "id")).lower()
        if any(token in marker for token in ("reader", "chapter", "page-container", "reading")):
            self.reader_marker = True
        if tag == "title":
            self._in_title = True
        if tag == "meta":
            prop = (values.get("property") or values.get("name") or "").lower()
            if prop in ("og:title", "twitter:title") and values.get("content") and not self.title:
                self.title = values["content"].strip()
        if tag != "img":
            return
        if any(token in marker for token in ("logo", "avatar", "thumb", "thumbnail", "banner", "icon", "advert")):
            return
        width = int(values.get("width") or 0) if str(values.get("width") or "").isdigit() else 0
        height = int(values.get("height") or 0) if str(values.get("height") or "").isdigit() else 0
        if (width and width < 250) or (height and height < 250):
            return
        value = next((values.get(k) for k in ("data-original", "data-src", "data-lazy-src", "data-url", "src")
                      if values.get(k)), None)
        if not value and values.get("srcset"):
            choices = [part.strip().split()[0] for part in values["srcset"].split(",") if part.strip()]
            value = choices[-1] if choices else None
        if value:
            self.images.append(value)

    def handle_endtag(self, tag):
        if tag == "title":
            self._in_title = False

    def handle_data(self, data):
        if self._in_title and not self.title:
            self.title = data.strip()


class _GalleryLinkParser(HTMLParser):
    """Collect chapter links from a public manga/comic series page."""
    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.links = []
        self.title = ""
        self._in_title = False
        self._anchor = None

    def handle_starttag(self, tag, attrs):
        values = dict(attrs)
        if tag == "title":
            self._in_title = True
        if tag == "meta":
            prop = (values.get("property") or values.get("name") or "").lower()
            if prop in ("og:title", "twitter:title") and values.get("content") and not self.title:
                self.title = values["content"].strip()
        if tag == "a" and values.get("href"):
            self._anchor = {
                "href": values["href"],
                "title": values.get("title") or "",
                "marker": " ".join(str(values.get(k) or "") for k in ("class", "id")).lower(),
                "text": [],
            }

    def handle_data(self, data):
        if self._in_title and not self.title:
            self.title = data.strip()
        if self._anchor is not None:
            self._anchor["text"].append(data.strip())

    def handle_endtag(self, tag):
        if tag == "title":
            self._in_title = False
        if tag == "a" and self._anchor is not None:
            self.links.append(self._anchor)
            self._anchor = None


def _gallery_collection_info(page_url):
    """Return a selectable chapter list from a public manga/comic series page."""
    parsed = urlparse(page_url)
    path = parsed.path.lower()
    if any(token in path for token in ("chapter", "chap-", "reader", "read/")) or re.search(r"/\d+/?$", path):
        return None
    if not any(token in path for token in ("/manga/", "/comic/", "/comics/")):
        return None
    request = urllib.request.Request(page_url, headers={
        "User-Agent": "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36",
        "Accept": "text/html,application/xhtml+xml",
    })
    try:
        with urllib.request.urlopen(request, timeout=_TIMEOUT) as response:
            content_type = response.headers.get("Content-Type", "").lower()
            if content_type and "html" not in content_type:
                return None
            raw = response.read(2 * 1024 * 1024)
    except Exception:
        return None
    parser = _GalleryLinkParser()
    try:
        parser.feed(raw.decode("utf-8", errors="replace"))
    except Exception:
        return None
    items = []
    seen = set()
    for link in parser.links:
        candidate = _candidate_url(page_url, link["href"])
        if not candidate or candidate == page_url or candidate in seen:
            continue
        candidate_path = urlparse(candidate).path.lower()
        label = link["title"] or " ".join(part for part in link["text"] if part).strip()
        marker = link["marker"]
        if not (any(token in candidate_path for token in ("chapter", "chap-", "read/"))
                or any(token in marker for token in ("chapter", "chapters", "episode"))):
            continue
        seen.add(candidate)
        items.append({
            "url": candidate,
            "title": label or os.path.basename(candidate_path.rstrip("/")) or f"Chapter {len(items) + 1}",
            "duration": None,
            "thumbnail": None,
            "groupTitle": "Chapters",
        })
        if len(items) >= _MAX_ITEMS:
            break
    if len(items) < 2:
        return None
    title = parser.title or os.path.basename(path.rstrip("/")) or "Manga"
    return {
        "ok": True, "type": "playlist", "title": title[:160], "site": "Manga/Comic",
        "thumbnail": None, "items": items,
        "options": [{"id": "cbz", "kind": "document", "quality": 0, "label": "CBZ", "size": None}],
    }


_GALLERY_EXTENSIONS = {".jpg", ".jpeg", ".png", ".webp", ".avif", ".gif"}
_GALLERY_MIME_EXT = {
    "image/jpeg": ".jpg", "image/png": ".png", "image/webp": ".webp",
    "image/avif": ".avif", "image/gif": ".gif",
}
_GALLERY_MAX_PAGES = 300
# ReaderParser currently caps structured archives at 50 MiB and reads the archive
# before decoding pages. Keep gallery archives below that limit for low-memory phones.
_GALLERY_MAX_PAGE_BYTES = 8 * 1024 * 1024
_GALLERY_MAX_TOTAL_BYTES = 48 * 1024 * 1024


def _gallery_info(page_url):
    """Recognize a public manga/comic chapter page with an ordered list of image pages."""
    parsed_url = urlparse(page_url)
    path = parsed_url.path.lower()
    query = parsed_url.query.lower()
    # Manga sites commonly use /manga/<slug>/<number>/ for a chapter without
    # spelling "chapter" in the URL. Treat a numeric final segment as a reader page,
    # otherwise the page can be mistaken for a series catalogue.
    numeric_chapter = bool(re.search(r"/\d+/?$", path))
    path_marker = numeric_chapter or any(token in path for token in ("chapter", "chap-", "reader", "read/"))
    collection_path = any(token in path for token in ("/manga/", "/comic/", "/comics/")) and not numeric_chapter
    query_marker = "chapter=" in query or "chap=" in query
    if not (path_marker or collection_path or query_marker):
        return None
    request = urllib.request.Request(page_url, headers={
        "User-Agent": "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36",
        "Accept": "text/html,application/xhtml+xml",
    })
    try:
        with urllib.request.urlopen(request, timeout=_TIMEOUT) as response:
            content_type = response.headers.get("Content-Type", "").lower()
            if content_type and "html" not in content_type:
                return None
            raw = response.read(2 * 1024 * 1024)
    except Exception:
        return None
    parser = _GalleryParser()
    try:
        parser.feed(raw.decode("utf-8", errors="replace"))
    except Exception:
        return None
    images = []
    for value in parser.images:
        candidate = _candidate_url(page_url, value)
        if not candidate:
            continue
        ext = os.path.splitext(urlparse(candidate).path.lower())[1]
        if ext not in _GALLERY_EXTENSIONS or candidate in images:
            continue
        images.append(candidate)
        if len(images) >= _GALLERY_MAX_PAGES:
            break
    if len(images) < 2:
        return None
    if not path_marker and not query_marker and not parser.reader_marker:
        return None
    title = parser.title or os.path.basename(path.rstrip("/")) or "manga_chapter"
    return {"title": title[:160], "thumbnail": images[0], "images": images}


def _gallery_filename(title):
    name = re.sub(r"[^\w.-]+", "_", str(title), flags=re.UNICODE).strip("._")
    return (name[:80] or "manga_chapter") + ".cbz"


def _download_gallery(page_url, out_dir, progress_cb, lg):
    """Download every discovered image page and package a complete CBZ; never keep a partial archive."""
    gallery = _gallery_info(page_url)
    if not gallery:
        raise EngineError("extractor", "no public chapter image pages were found")
    os.makedirs(out_dir, exist_ok=True)
    root = os.path.realpath(out_dir)
    temp_dir = tempfile.mkdtemp(prefix="gallery-", dir=root)
    archive_path = os.path.join(root, _gallery_filename(gallery["title"]))
    report = getattr(progress_cb, "onProgress", progress_cb)
    total_bytes = 0
    started = time.monotonic()
    try:
        with zipfile.ZipFile(archive_path, "w", compression=zipfile.ZIP_STORED) as archive:
            for index, image_url in enumerate(gallery["images"], 1):
                request = urllib.request.Request(image_url, headers={
                    "User-Agent": "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36",
                    "Referer": page_url,
                    "Accept": "image/avif,image/webp,image/apng,image/*,*/*;q=0.8",
                })
                response = urllib.request.urlopen(request, timeout=_TIMEOUT)
                page_bytes = 0
                ext = os.path.splitext(urlparse(image_url).path.lower())[1]
                try:
                    with response:
                        mime = response.headers.get("Content-Type", "").split(";", 1)[0].lower()
                        if mime and not mime.startswith("image/") and mime != "application/octet-stream":
                            raise EngineError("extractor", "chapter page did not return an image")
                        ext = _GALLERY_MIME_EXT.get(mime, ext if ext in _GALLERY_EXTENSIONS else ".jpg")
                        temp_path = os.path.join(temp_dir, f"{index:04d}{ext}")
                        with open(temp_path, "wb") as output:
                            while True:
                                if report(min(99.0, (index - 1) * 100.0 / len(gallery["images"])), 0.0):
                                    raise _Cancelled()
                                chunk = response.read(64 * 1024)
                                if not chunk:
                                    break
                                page_bytes += len(chunk)
                                total_bytes += len(chunk)
                                if page_bytes > _GALLERY_MAX_PAGE_BYTES or total_bytes > _GALLERY_MAX_TOTAL_BYTES:
                                    raise EngineError("output", "chapter images exceeded the safe download size limit")
                                output.write(chunk)
                                elapsed = max(0.001, time.monotonic() - started)
                                speed = total_bytes / elapsed
                                percent = min(99.0, ((index - 1) + min(0.99, page_bytes / _GALLERY_MAX_PAGE_BYTES)) * 100.0 / len(gallery["images"]))
                                if report(percent, speed):
                                    raise _Cancelled()
                        if page_bytes <= 0:
                            raise EngineError("extractor", "chapter page was empty")
                        archive.write(temp_path, arcname=f"{index:04d}{ext}")
                finally:
                    response.close()
                lg.add("phase", f"gallery page {index}/{len(gallery['images'])} bytes={page_bytes}")
                if report(index * 100.0 / len(gallery["images"]), total_bytes / max(0.001, time.monotonic() - started)):
                    raise _Cancelled()
        if not os.path.isfile(archive_path) or os.path.getsize(archive_path) <= 0:
            raise EngineError("output", "chapter archive is empty")
        return {"ok": True, "files": [archive_path], "title": gallery["title"], "audio_only": False}
    except BaseException:
        if os.path.exists(archive_path):
            os.remove(archive_path)
        raise
    finally:
        shutil.rmtree(temp_dir, ignore_errors=True)

def _extract_with_embeds(ydl, page_url, lg):
    """Try the page, then a bounded nested-player graph with per-hop Referer headers."""
    original_error = None
    try:
        data = ydl.extract_info(page_url, download=False)
        if data and (data.get("formats") or data.get("entries") or data.get("subtitles") or data.get("automatic_captions")):
            return data
    except Exception as error:
        original_error = error

    for index, record in enumerate(_embedded_candidate_records(page_url, ydl), 1):
        candidate = record["url"]
        referer = record["referer"] or page_url
        lg.add("attempt", f"embedded player candidate {index}")
        params = getattr(ydl, "params", None)
        previous = None
        if isinstance(params, dict):
            previous = dict(params.get("http_headers") or {})
            params["http_headers"] = {**previous, "Referer": referer}
        try:
            data = _single(ydl.extract_info(candidate, download=False))
            if data and (data.get("formats") or data.get("entries")):
                data["_tahmeel_referer"] = referer
                return data
        except Exception as error:
            original_error = error
        finally:
            if isinstance(params, dict):
                if previous:
                    params["http_headers"] = previous
                else:
                    params.pop("http_headers", None)
    if original_error:
        raise original_error
    raise EngineError("extractor", "page has no supported downloadable player")



def _single(info):
    if info.get("_type") == "playlist":
        entries = [e for e in (info.get("entries") or []) if e]
        if not entries:
            raise EngineError("unsupported", "empty playlist")
        return entries[0]
    return info


_MUX_EXT = ("mp4", "m4v", "mov")
_AUDIO_EXT = ("m4a", "mp3", "aac", "opus", "ogg", "oga", "flac", "wav", "weba")
# Order of preference for "audio only": formats phones play everywhere first.
_AUDIO_PREF = {"m4a": 3, "mp3": 2, "aac": 2}


def _is_audio(f):
    return f.get("vcodec") == "none" or (f.get("vcodec") is None and f.get("ext") in _AUDIO_EXT)


def _quality(f):
    # Vertical videos report the long side as height, so the short side is what viewers call "720p".
    h, w = f.get("height"), f.get("width")
    if not h:
        # Some sites only describe the size in text: "1280x720", "720p", or a format id such as "hls-720p".
        text = " ".join(str(f.get(k) or "") for k in ("resolution", "format_note", "format_id"))
        m = re.search(r"(\d{3,4})x(\d{3,4})", text)
        if m:
            h, w = int(m.group(2)), int(m.group(1))
        else:
            m = re.search(r"(?<!\d)(\d{3,4})p(?!\w)", text)
            h = int(m.group(1)) if m else 0
    return min(h, w) if h and w else (h or 0)


def _size(*fmts):
    total = sum((f.get("filesize") or f.get("filesize_approx") or 0) for f in fmts if f)
    return total or None


def _muxable(f):
    # MediaMuxer on API 29 can put H.264/HEVC in an MP4, but not AV1 or VP9.
    codec = str(f.get("vcodec") or "")
    return f.get("ext") in _MUX_EXT and not codec.startswith(("av01", "vp9", "vp09"))


def _abr(f):
    return f.get("abr") or f.get("tbr") or 0


def _choices(formats):
    """Quality options the phone can finish: single files, or mp4 video + m4a audio it can remux."""
    formats = [f for f in formats if f.get("format_id") and f.get("ext") != "mhtml"]
    audios = [f for f in formats if _is_audio(f) and f.get("acodec") != "none"]
    videos = [f for f in formats if not _is_audio(f)]
    mux_audio = max((f for f in audios if f.get("ext") == "m4a"), key=_abr, default=None)
    best_audio = max(audios, key=lambda f: (_AUDIO_PREF.get(f.get("ext"), 1), _abr(f)), default=None)
    usable = [f for f in videos if _muxable(f) and (f.get("acodec") != "none" or mux_audio)]
    pool = usable or [f for f in videos if f.get("acodec") != "none"]
    choices = []
    by_quality = {}
    for f in pool:
        q = _quality(f)
        if q and (q not in by_quality or (f.get("tbr") or 0) > (by_quality[q].get("tbr") or 0)):
            by_quality[q] = f
    for q in sorted(by_quality, reverse=True)[:5]:
        v = by_quality[q]
        a = mux_audio if v.get("acodec") == "none" else None
        choices.append({"id": f"q{q}", "kind": "video", "quality": q, "label": f"{q}p", "video": v, "audio": a})
    if not choices:
        # Some sites (Instagram) give no picture size, and their format ids are meaningless numbers, so the
        # options are named by rank instead: tier1 is the best of them.
        ranked = sorted(pool, key=lambda f: f.get("tbr") or f.get("quality") or 0, reverse=True)[:3]
        for rank, f in enumerate(ranked, 1):
            choices.append({"id": f"f{f['format_id']}", "kind": "video", "quality": 0,
                            "label": f"tier{rank}", "video": f, "audio": None})
    if best_audio:
        choices.append({"id": "audio", "kind": "audio", "quality": 0, "label": "audio", "video": None, "audio": best_audio})
    return choices


def _options(formats):
    return [{"id": c["id"], "kind": c["kind"], "quality": c["quality"], "label": c["label"],
             "size": _size(c["video"], c["audio"])} for c in _choices(formats)]


def _pick(option_id, choices):
    """Exact option, or for playlists (where options are generic) the closest one not above the request."""
    videos = [c for c in choices if c["kind"] == "video"]
    if option_id == "audio":
        return next((c for c in choices if c["kind"] == "audio"), videos[-1] if videos else None)
    exact = next((c for c in choices if c["id"] == option_id), None)
    if exact or not videos:
        return exact
    if option_id.startswith("q") and option_id[1:].isdigit():
        limit = int(option_id[1:])
        return next((c for c in videos if c["quality"] and c["quality"] <= limit), videos[-1])
    return videos[0]


def _selector(option_id, formats):
    choice = _pick(option_id, _choices(formats))
    if not choice:
        return "ba/b" if option_id == "audio" else "b"
    ids = [f["format_id"] for f in (choice["video"], choice["audio"]) if f]
    return "+".join(ids) + "/b"


def _opts(extra=None, lg=None):
    opts = {
        "quiet": True,
        "no_warnings": True,
        "noplaylist": True,
        "socket_timeout": _TIMEOUT,
        "retries": 1,
        "fragment_retries": 2,
        "extractor_retries": 1,
        "concurrent_fragment_downloads": 1 if _data_saver else _FRAGMENTS,
        "continuedl": True,
        "restrictfilenames": True,
        "nopart": False,
        "noprogress": True,
    }
    # Never force impersonation when curl_cffi's Android native library cannot load.
    # yt-dlp then falls back to its normal transport instead of failing before extraction.
    if _curl_cffi_available():
        opts["impersonate"] = "chrome"
    if _qjs_path:
        # YouTube's signature and n-parameter challenges are solved by yt-dlp-ejs running inside QuickJS.
        opts["js_runtimes"] = {"quickjs": {"path": _qjs_path}}
    if lg is not None:
        opts.update({"logger": lg})
    opts.update(extra or {})
    return opts


_MAX_ITEMS = 200
# Generic options for a whole playlist; each item later resolves to its nearest real format.
_PLAYLIST_OPTIONS = [
    {"id": "best", "kind": "video", "quality": 0, "label": "best", "size": None},
    {"id": "q1080", "kind": "video", "quality": 1080, "label": "1080p", "size": None},
    {"id": "q720", "kind": "video", "quality": 720, "label": "720p", "size": None},
    {"id": "q480", "kind": "video", "quality": 480, "label": "480p", "size": None},
    {"id": "audio", "kind": "audio", "quality": 0, "label": "audio", "size": None},
]
_ITEM_MARK = "#tahmeel-item="
_AUDIO_SITES = ("soundcloud", "bandcamp", "mixcloud", "audiomack")


def _split_item(url):
    """Items of multi-video posts have no URL of their own, so they travel as post URL + index."""
    if _ITEM_MARK in url:
        base, idx = url.split(_ITEM_MARK, 1)
        return base, idx
    return url, None


def _thumb(entry):
    if entry.get("thumbnail"):
        return entry["thumbnail"]
    thumbs = entry.get("thumbnails") or []
    return thumbs[-1].get("url") if thumbs else None


def _flatten_playlist_entries(entries, group_title=None, depth=0):
    """Flatten already-expanded nested season/collection entries without network recursion."""
    for entry in entries or []:
        if not entry or not isinstance(entry, dict):
            continue
        nested = entry.get("entries")
        if nested and depth < 3:
            label = (entry.get("season") or entry.get("season_title") or entry.get("title")
                     or group_title)
            yield from _flatten_playlist_entries(nested, label, depth + 1)
        else:
            season = entry.get("season") or entry.get("season_title")
            if not season and entry.get("season_number") is not None:
                season = f"Season {entry.get('season_number')}"
            yield entry, group_title or (str(season) if season is not None else None)


def _playlist_payload(url, data, lg):
    flattened = list(_flatten_playlist_entries(data.get("entries") or []))
    entries = flattened[:_MAX_ITEMS]
    items = []
    for i, (e, group_title) in enumerate(entries, 1):
        item_url = e.get("webpage_url") or (e.get("url") if str(e.get("url", "")).startswith("http") else None)
        if not item_url:
            item_url = f"{url}{_ITEM_MARK}{i}"
        items.append({
            "url": item_url,
            "title": e.get("title") or f"{i}",
            "duration": e.get("duration"),
            "thumbnail": _thumb(e),
            "groupTitle": group_title,
        })
    lg.add("playlist", f"{len(items)} items")
    return {
        "ok": True, "type": "playlist", "title": data.get("title") or data.get("id") or "",
        "site": data.get("extractor_key"), "thumbnail": _thumb(data) or (items[0]["thumbnail"] if items else None),
        "items": items,
        "options": [o for o in _PLAYLIST_OPTIONS if o["kind"] == "audio"]
        if str(data.get("extractor_key", "")).lower().startswith(_AUDIO_SITES) else _PLAYLIST_OPTIONS,
    }


@_logged(always=False)
def info(url, lg):
    _check_allowed(url)
    base, item = _split_item(url)
    if not item:
        collection = _gallery_collection_info(base)
        if collection:
            lg.add("gallery", f"{len(collection['items'])} chapters")
            return collection
        gallery = _gallery_info(base)
        if gallery:
            lg.add("gallery", f"{len(gallery['images'])} pages")
            return {
                "ok": True, "type": "single", "title": gallery["title"],
                "thumbnail": gallery["thumbnail"], "duration": None, "site": f"Gallery · {len(gallery['images'])} pages",
                "options": [{"id": "cbz", "kind": "document", "quality": 0, "label": "CBZ", "size": None}],
            }
    yt_dlp = _ytdlp()
    extra = {"skip_download": True, "extract_flat": "in_playlist"}
    if item:
        extra.update({"noplaylist": False, "playlist_items": item})
    # Reuse the exact metadata already fetched for this URL; this avoids a second
    # network extraction when the user reopens a link or proceeds from preview.
    data = None if item else _cache_get(base, None)
    if data is None:
        lg.deadline = time.monotonic() + _EXTRACT_BUDGET
        try:
            with yt_dlp.YoutubeDL(_opts(extra, lg)) as ydl:
                data = _extract_with_embeds(ydl, base, lg)
        finally:
            lg.deadline = None
        if not item and data.get("_type") != "playlist" and data.get("formats"):
            _cache_put(base, None, data)
    if data.get("_type") == "playlist" and not item:
        entries = [e for e in (data.get("entries") or []) if e]
        flattened = list(_flatten_playlist_entries(entries))
        if len(flattened) > 1 or any(e.get("entries") for e in entries):
            return _playlist_payload(base, data, lg)
    data = _single(data)
    formats = data.get("formats") or []
    options = _options(formats)
    lg.add("options", json.dumps([(o["id"], o["label"], o["size"]) for o in options]))
    if not options:
        raise EngineError("extractor", "no downloadable formats")
    return {
        "ok": True,
        "type": "single",
        "title": data.get("title") or data.get("id") or "",
        "thumbnail": _thumb(data),
        "duration": data.get("duration"),
        "uploader": data.get("uploader") or data.get("extractor_key"),
        "site": data.get("extractor_key"),
        "options": options,
    }


# YouTube serves some clients URLs that answer 403 without a proof-of-origin token or a JS runtime,
# neither of which exists on a phone, so other clients are tried in turn when that happens.
_YT_CLIENTS = ("android_vr", "tv", "ios", "mweb")


def _is_youtube(url):
    return any(h in url for h in ("youtube.com", "youtu.be"))


@_logged(always=True)
def download(url, option_id, out_dir, progress_cb, lg):
    """progress_cb(percent: float, speed: float|None) -> bool. Returning True cancels."""
    _check_allowed(url)
    if option_id == "cbz":
        return _download_gallery(url, out_dir, progress_cb, lg)
    yt_dlp = _ytdlp()
    report = getattr(progress_cb, "onProgress", progress_cb)
    lg.check = lambda: report(-1.0, 0.0)
    base, item = _split_item(url)
    clients = (None,) + (_YT_CLIENTS if _is_youtube(base) else ())
    last = None
    started = time.monotonic()
    for client in clients:
        _deadline_check(lg, started)
        extra = {"extractor_args": {"youtube": {"player_client": [client]}}} if client else {}
        if item:
            extra.update({"noplaylist": False, "playlist_items": item})
        lg.add("phase", f"extract {base} item={item} option={option_id} client={client or 'default'}")
        try:
            data = None if item else _cache_get(base, client)
            if data is None:
                lg.deadline = started + _EXTRACT_BUDGET
                try:
                    with yt_dlp.YoutubeDL(_opts({"skip_download": True, **extra}, lg)) as probe:
                        data = _single(_extract_with_embeds(probe, base, lg))
                finally:
                    lg.deadline = None
                if not item:
                    _cache_put(base, client, data)
            referer = data.get("_tahmeel_referer")
            if referer:
                extra["http_headers"] = {**(extra.get("http_headers") or {}), "Referer": referer}
            return _download_info(data, option_id, out_dir, progress_cb, lg, extra)
        except (_Cancelled, EngineError):
            raise
        except Exception as e:  # noqa: BLE001 - only 403 moves on to the next client
            lg.add("attempt", f"client={client or 'default'} failed: {str(e)[:250]}")
            with _cache_lock:
                _cache.pop((base, client), None)
            if "403" not in str(e) and "forbidden" not in str(e).lower():
                raise
            last = e
    raise last



def _check_download_idle(last_activity, now=None):
    current = time.monotonic() if now is None else now
    if current - last_activity > _DOWNLOAD_IDLE_TIMEOUT:
        raise EngineError("network", "download stalled: no data received for 90 seconds")

def _download_info(data, option_id, out_dir, progress_cb, lg, extra=None):
    yt_dlp = _ytdlp()
    os.makedirs(out_dir, exist_ok=True)
    state = {}
    expected = [0]
    # Chaquopy hands over a Kotlin object exposing onProgress; the probe script passes a plain function.
    report = getattr(progress_cb, "onProgress", progress_cb)

    speeds = {}
    last_activity = {}
    guard = threading.Lock()

    def hook(d):
        if d.get("status") not in ("downloading", "finished"):
            return
        key = d.get("filename") or d.get("tmpfilename") or ""
        now = time.monotonic()
        with guard:
            downloaded = d.get("downloaded_bytes") or 0
            previous = state.get(key, (0, 0))[0]
            if downloaded > previous:
                last_activity[key] = now
            else:
                last_activity.setdefault(key, now)
            _check_download_idle(last_activity[key], now)
            state[key] = (downloaded,
                          d.get("total_bytes") or d.get("total_bytes_estimate") or 0)
            speeds[key] = float(d.get("speed") or 0.0) if d.get("status") == "downloading" else 0.0
            grand = max(sum(v[1] for v in state.values()), expected[0])
            percent = min(99.0, 100.0 * sum(v[0] for v in state.values()) / grand) if grand else 0.0
            speed = sum(speeds.values())
        if report(float(percent), speed):
            raise _Cancelled()

    selector = _selector(option_id, data.get("formats") or [])
    lg.add("phase", f"selector={selector}")
    extra = {k: v for k, v in (extra or {}).items() if k not in ("playlist_items", "noplaylist")}
    with yt_dlp.YoutubeDL(_opts({"format": selector, "skip_download": True, **extra}, lg)) as ydl:
        picks = ydl.process_ie_result(dict(data), download=False).get("requested_formats") or [None]
    expected[0] = sum((f.get("filesize") or f.get("filesize_approx") or 0) for f in picks if f)
    lg.add("phase", f"streams={[(f or {}).get('format_id') for f in picks]} expected_bytes={expected[0]}")

    # yt-dlp refuses to merge without ffmpeg, so each stream is fetched on its own and Kotlin
    # muxes video + audio with MediaMuxer. The video stream always comes first.
    lock = threading.Lock()

    def fetch(pick):
        fmt = pick["format_id"] if pick else selector
        suffix = f".f{pick['format_id']}" if pick and len(picks) > 1 else ""
        lg.add("phase", f"download stream {fmt}")
        opts = _opts({
            "format": fmt,
            "outtmpl": os.path.join(out_dir, "%(extractor)s_%(id).60B" + suffix + ".%(ext)s"),
            "progress_hooks": [hook],
            "overwrites": True,
            **extra,
        }, lg)
        with yt_dlp.YoutubeDL(opts) as ydl:
            result = ydl.process_ie_result(dict(data), download=True)
        got = [d["filepath"] for d in (result.get("requested_downloads") or [])
               if d.get("filepath") and os.path.isfile(d["filepath"])]
        lg.add("phase", f"stream {fmt} files={[(os.path.basename(f), os.path.getsize(f)) for f in got]}")
        return got

    # Video and audio are separate files, so they are fetched side by side; order of the results stays video first.
    files = []
    if len(picks) > 1:
        with ThreadPoolExecutor(max_workers=len(picks)) as pool:
            futures = [pool.submit(fetch, p) for p in picks]
            try:
                for fut in futures:
                    files += fut.result()
            except BaseException:
                for fut in futures:
                    fut.cancel()
                raise
    else:
        files = fetch(picks[0])
    if not files:
        raise EngineError("unknown", "no output file")
    return {
        "ok": True,
        "files": files,
        "title": data.get("title") or "",
        "audio_only": option_id == "audio" or not any(f.get("vcodec") not in (None, "none") for f in picks if f)
        and all(_is_audio(f) for f in picks if f) and any(picks),
    }


# ---- subtitles -------------------------------------------------------------------------------------
# Only formats that convert to SRT exactly are offered; a language with no such format is not listed.
_SUB_EXT = ("srt", "vtt")
_TIME = re.compile(r"(?:(\d+):)?(\d{1,2}):(\d{2})[.,](\d{1,3})")
_TAG = re.compile(r"<[^>]*>")


def _sub_tracks(data):
    tracks = []
    for auto, key in ((False, "subtitles"), (True, "automatic_captions")):
        for lang, fmts in (data.get(key) or {}).items():
            if lang == "live_chat":
                continue
            usable = [f for f in (fmts or []) if f.get("url") and f.get("ext") in _SUB_EXT]
            if usable:
                name = next((f.get("name") for f in usable if f.get("name")), None) or lang
                tracks.append({"lang": lang, "name": name, "auto": auto})
    return tracks


def _extracted(base, lg):
    """The link's full metadata, from the preview's cache when it is still fresh."""
    data = _cache_get(base, None)
    if data is None:
        with _ytdlp().YoutubeDL(_opts({"skip_download": True}, lg)) as ydl:
            data = _extract_with_embeds(ydl, base, lg)
        _cache_put(base, None, data)
    return data


def _ms(match):
    h, m, sec, frac = match.groups()
    return ((int(h or 0) * 60 + int(m)) * 60 + int(sec)) * 1000 + int(frac.ljust(3, "0")[:3])


def _stamp(ms):
    h, rest = divmod(max(0, int(ms)), 3600000)
    m, rest = divmod(rest, 60000)
    sec, milli = divmod(rest, 1000)
    return f"{h:02d}:{m:02d}:{sec:02d},{milli:03d}"


def _vtt_to_srt(text, auto=False):
    """WebVTT to SRT, keeping every cue's timing. Automatic captions repeat the previous line while it
    scrolls up, so lines already on screen are dropped and the earlier cue is stretched instead."""
    cues = []
    for block in re.split(r"\n\s*\n", text.replace("\r\n", "\n").replace("\r", "\n").lstrip("\ufeff")):
        lines = block.split("\n")
        at = next((i for i, l in enumerate(lines) if "-->" in l), None)
        if at is None:
            continue
        left, right = lines[at].split("-->", 1)
        a, b = _TIME.search(left), _TIME.search(right)
        if not a or not b:
            continue
        body = [html.unescape(_TAG.sub("", l)).strip() for l in lines[at + 1:]]
        body = [l for l in body if l]
        start, end = _ms(a), _ms(b)
        if auto and cues:
            fresh = [l for l in body if l not in cues[-1][2]]
            if not fresh:
                cues[-1][1] = max(cues[-1][1], end)
                continue
            body = fresh
        if body:
            cues.append([start, end, body])
    return "".join(f"{i}\n{_stamp(a)} --> {_stamp(b)}\n" + "\n".join(body) + "\n\n" for i, (a, b, body) in enumerate(cues, 1))


@_logged(always=False)
def subtitles(url, lg):
    """Lists the subtitle languages the source really offers; an empty list means none."""
    _check_allowed(url)
    base, item = _split_item(url)
    data = _extracted(base, lg)
    return {"ok": True, "title": data.get("title") or "", "tracks": _sub_tracks(data)}


@_logged(always=False)
def subtitle(url, lang, auto, lg):
    """One language as SRT text."""
    _check_allowed(url)
    base, item = _split_item(url)
    data = _extracted(base, lg)
    fmts = [f for f in ((data.get("automatic_captions") if auto else data.get("subtitles")) or {}).get(lang) or []
            if f.get("url") and f.get("ext") in _SUB_EXT]
    if not fmts:
        raise EngineError("missing", "this subtitle language is not available")
    fmt = next((f for f in fmts if f["ext"] == "srt"), fmts[0])
    with _ytdlp().YoutubeDL(_opts({"skip_download": True}, lg)) as ydl:
        raw = ydl.urlopen(fmt["url"]).read().decode("utf-8", "replace")
    srt = raw if fmt["ext"] == "srt" else _vtt_to_srt(raw, bool(auto))
    if not srt.strip():
        raise EngineError("missing", "the subtitle file is empty")
    return {"ok": True, "srt": srt, "title": data.get("title") or "", "lang": lang}


def _fetch(url):
    req = urllib.request.Request(url, headers={"User-Agent": "tahmeel"})
    with urllib.request.urlopen(req, timeout=_TIMEOUT) as r:
        return r.read()


def _version_key(value):
    return tuple(int(part) for part in re.findall(r"[0-9]+", str(value)))


def _latest_release_version():
    data = json.loads(_fetch(_API_LATEST))
    return str(data.get("tag_name") or "").strip()


@_safe
def check_update():
    """Checks upstream metadata only; never downloads or activates code."""
    if not _data_dir or _store:
        return {"ok": True, "enabled": False, "current": _version(), "update_available": False}
    current = _version()
    latest = _latest_release_version()
    available = bool(latest) and _version_key(latest) > _version_key(current)
    return {
        "ok": True,
        "enabled": True,
        "engine": "yt-dlp",
        "current": current,
        "latest": latest,
        "update_available": available,
    }


@_safe
def update(progress_cb=None):
    """Streams yt-dlp to a temporary file, verifies SHA-256, and rolls back on failure."""
    if not _data_dir or _store:
        raise EngineError("unknown", "engine updates are disabled")
    report = getattr(progress_cb, "onProgress", progress_cb)
    current = _version()
    latest = _latest_release_version()
    if not latest or _version_key(latest) <= _version_key(current):
        return {"ok": True, "version": current, "updated": False}

    sums = _fetch(f"{_RELEASES}/download/{latest}/SHA2-256SUMS").decode()
    expected = next(
        (line.split()[0] for line in sums.splitlines()
         if line.strip().endswith(" yt-dlp") or line.strip().endswith("*yt-dlp")),
        None,
    )
    if not expected:
        raise EngineError("network", "release checksum is missing")

    target = _updated_path()
    folder = os.path.dirname(target)
    os.makedirs(folder, exist_ok=True)
    backup = target + ".bak"
    backup_tmp = backup + ".tmp"
    had_previous = False
    replaced = False
    fd, tmp = tempfile.mkstemp(dir=folder)
    try:
        digest = hashlib.sha256()
        request = urllib.request.Request(
            f"{_RELEASES}/download/{latest}/yt-dlp",
            headers={"User-Agent": "tahmeel"},
        )
        with os.fdopen(fd, "wb") as output:
            with urllib.request.urlopen(request, timeout=_TIMEOUT) as response:
                total = int(response.headers.get("Content-Length") or 0)
                received = 0
                while True:
                    chunk = response.read(64 * 1024)
                    if not chunk:
                        break
                    output.write(chunk)
                    digest.update(chunk)
                    received += len(chunk)
                    if report:
                        percent = min(85.0, 85.0 * received / total) if total > 0 else 0.0
                        if report(float(percent), 0.0):
                            raise _Cancelled()
            output.flush()
            os.fsync(output.fileno())

        if report and report(88.0, 0.0):
            raise _Cancelled()
        if digest.hexdigest() != expected:
            raise EngineError("network", "checksum mismatch")
        if report and report(92.0, 0.0):
            raise _Cancelled()

        had_previous = os.path.isfile(target)
        if had_previous:
            shutil.copy2(target, backup_tmp)
            os.replace(backup_tmp, backup)

        os.replace(tmp, target)
        replaced = True
        if target in sys.path:
            sys.path.remove(target)
        sys.path.insert(0, target)
        for name in [module for module in sys.modules if module == "yt_dlp" or module.startswith("yt_dlp.")]:
            del sys.modules[name]
        importlib.invalidate_caches()
        activated = _version()
        if _version_key(activated) != _version_key(latest):
            raise EngineError("unknown", "downloaded yt-dlp version does not match the release")
        if os.path.exists(backup):
            os.remove(backup)
        if report:
            report(100.0, 0.0)
        return {"ok": True, "version": activated, "updated": True}
    except Exception:
        if os.path.exists(tmp):
            os.remove(tmp)
        if os.path.exists(backup_tmp):
            os.remove(backup_tmp)
        if replaced:
            if had_previous and os.path.exists(backup):
                os.replace(backup, target)
            elif os.path.exists(target):
                os.remove(target)
            for name in [module for module in sys.modules if module == "yt_dlp" or module.startswith("yt_dlp.")]:
                del sys.modules[name]
            importlib.invalidate_caches()
        elif os.path.exists(backup):
            os.remove(backup)
        raise


@_safe
def version():
    return {"ok": True, "version": _version(), "engine": ENGINE_VERSION}
