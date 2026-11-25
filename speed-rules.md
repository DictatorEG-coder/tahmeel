# Speed rules — Tahmeel

Apply these rules to every future change in this repository.

1. **Database indexes:** index columns used repeatedly for filtering, lookup, and ordering. The downloads table uses its primary key for `id`, a composite `(status, created_at)` index for the queue, and `(batch_id, status)` for batch operations. Add migrations when adding indexes to existing installs.
2. **No N+1 queries:** fetch related data in a bounded number of queries; use JOINs or batched lookups when relationships are introduced. The current download store is a single-table SQLite store, so no per-row related-data requests are needed.
3. **No SELECT *:** select only columns consumed by the caller. Keep SQL projections explicit.
4. **Pagination:** lists of products or posts must load 20 items at a time and expose Load More. The current app has no product/post feed; do not paginate unrelated UI without a product requirement.
5. **Caching:** cache slowly changing reference data (such as categories and cities) with an explicit expiry. The current app has no such database-backed reference catalog; link preview metadata is already cached briefly in memory.

For download performance, bound metadata extraction and network retries, detect stalled transfers, preserve cancellation, and keep the UI informed of failures rather than leaving indefinite spinners.
