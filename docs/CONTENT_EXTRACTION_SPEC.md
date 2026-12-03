# Content extraction expansion — approved scope

Status: approved for implementation; not yet implemented or verified.

## Primary success criterion

A pasted public watch-page URL must resolve to a real downloadable media source and produce a complete, playable file on the user's Android device. A page preview, detected iframe, or discovered manifest alone is not a successful download. Track each stage separately: page recognized, source extracted, formats listed, transfer completed, output validated, and device playback verified.

## Supported content families

1. **Watch pages and streaming media**
   - Target sites supplied by the user: Anime4up, EgyBest, FaselHD (فاصل إعلاني), and Stardima.
   - Existing generic yt-dlp extractors and embedded-player fallback remain available.
   - Extract direct media and supported HLS/DASH manifests, preserve required page/player Referer and ordinary request headers, and expose available server/format choices.
   - Add isolated site adapters only where real sample URLs prove that the generic extractor is insufficient.
   - Site names are targets, not confirmed compatibility claims. Domain changes and per-server differences must be represented in tests and status notes.

2. **Series, seasons, and episodes**
   - Detect collections and expose seasons/episodes as a selectable tree.
   - Allow all seasons, one full season, or arbitrary selected episodes across seasons.
   - The user's approved example selection is: Season 1 (12 episodes), Season 2 (10 episodes), Season 3 (8 episodes). These are UI/spec examples, not metadata from a real Stardima title.
   - Queue each selected episode as an independent item, retain ordering and collection grouping, and report per-item failures without discarding successful items.

3. **Direct file hosts**
   - Recognize public direct-download and file-host URLs (including the supplied MegaMax sample) when a supported, authorized download endpoint is exposed.
   - Resolve filename, size, MIME type and resume capability before transfer when available.
   - Do not claim every host is supported from a URL pattern alone.

4. **Manga and comics**
   - Add a gallery/chapter extraction path for public pages that expose ordered image pages.
   - Present series/chapter/page selection; support one chapter, selected chapters, or all discovered chapters.
   - Preserve page order and validate each image. Package a chapter only after all selected pages are accounted for; clearly report missing pages.
   - Do not fetch private, paywalled, DRM-protected, or access-controlled material without authorization.

5. **Books and documents**
   - Download publicly accessible files in their original supported formats (at minimum PDF and EPUB where the source exposes a file).
   - Preserve original bytes and metadata; do not silently convert formats.
   - A page that only displays a protected reader is not automatically a downloadable book.

## Extraction architecture

- URL classifier routes a link to one bounded engine: existing yt-dlp path, direct HTTP file path, gallery/chapter path, or document path.
- Watch-page extraction is layered: native yt-dlp extractor -> supported embed/player extraction -> bounded generic metadata/manifest scan -> clear unsupported/blocked error.
- Provider adapters are small, independently testable modules. They must not execute arbitrary page JavaScript.
- HLS/DASH manifests are handled by a compatible engine only when the stream is not DRM protected and the device can produce the selected output.
- Carry only necessary public page/player headers (e.g. Referer) to the media request. Never scrape account credentials or export cookies.
- All engines reuse the existing native download queue, progress/cancel/error lifecycle, storage policy, and safe finalizer. Avoid a parallel unbounded queue.
- Bound response bytes, redirects, candidate count, concurrent requests, extraction time, transfer idle time, retry count, temporary disk usage, and diagnostic output.
- Validate URL schemes/hosts, redirect destinations, MIME type, file size, output path containment, and non-empty output. Reject localhost/private-network targets and unsafe paths to prevent SSRF/path traversal.
- Respect robots/site terms and authorization; no DRM, paywall, login, CAPTCHA, or access-control bypass.

## Required reliability gates

- Unit tests for URL classification, provider matching, manifest and iframe parsing, header/Referer propagation, collection hierarchy, episode selection, gallery page ordering, document type validation, URL/redirect safety, cancellation, timeout, and partial failures.
- Fixture-based regression tests for every site adapter; fixtures must not contain expiring signed URLs or credentials.
- CI: Python tests, Dart format/analyze/tests, Android ARM64 debug build.
- Device tests using the user's supplied URLs plus one known legal public test source per engine. Verify the resulting file is complete and playable, not merely that extraction returned a URL.
- Report per-site results as confirmed / partially supported / unsupported / not yet tested. Never mark a site confirmed based only on CI or a parser fixture.

## Out of scope

- DRM decryption, protected stream capture, paywall/login/CAPTCHA bypass, scraping credentials/cookies, private content without authorized access, and downloading from sources the user is not authorized to access.
- Promising universal support for every domain, player, server, quality, codec, or torrent.
- Publishing or merging without the user's separate explicit approval.
