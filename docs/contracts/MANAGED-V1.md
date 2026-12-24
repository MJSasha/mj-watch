# Managed API v1 and data contract

All production routes are below HTTPS `/api/v1/`; redirects are disabled. JSON control bodies/responses are bounded. The app requires API 1 and `minClientApiVersion <= 1`. `/me`, `/config` and `/capabilities` advertise independent server/API/schema versions. Root `mjwatch version` and signed manifest use the same release version. No public remote-shell or TorrServer-settings endpoint exists.

| Routes | Access / behavior |
|---|---|
| `auth/login`, `auth/accept-invite`, `auth/refresh` | Rate-limited; single-use invite; rotating opaque access/refresh tokens; Argon2id password hashes |
| `me`, `auth/logout`, `devices[/id]` | Current identity; revoke own devices; tokens stored hashed server-side |
| `devices/self/profile` | Authenticated device profile types `phone`, `tablet`, `tv`, `web`; see [web gateway setup](WEB-GATEWAY.md) |
| `pairing`, `pairing/{id}`, `pairing/lookup`, `pairing/approve` | TV code + separate polling secret; expiration; explicit account/device preview |
| `snapshot`, `sync`, `mutations` | Per-user only; stable paginated snapshot watermark; revisions/cursors/idempotence |
| `history` DELETE | History epoch increment + tombstones; favorites remain separate |
| `playback`, `playback/{id}`, `playback/{id}/stream?file=N` | Owned opaque handle; magnet or bounded torrent upload; fixed loopback upstream, actual server file ID; Range/If-Range/HEAD; bounded streaming buffers |
| `metadata/home`, `metadata/search`, movie/TV/season/episode details, `metadata/images/...` | Authorized fixed-origin TMDB proxy, no client credentials; images retain authorization |
| `admin/status`, `admin/probe`, `admin/audit`, users/invites/devices | Admin ACL checked server-side; root string on device grants nothing |
| `admin/tmdb`, `/check`, `/credential`, `/cache` | HTTPS admin only; validate before rotation; no credential readback |
| `admin/settings`, `admin/backups` | Retention/schedule and encrypted backups; download reauthentication |

SQLite schema 1 contains users, devices, sessions, invites, pairing, entities, changes, mutation receipts, playback/request/job ownership, settings, bounded metadata cache, audit and materialized snapshot rows. Foreign keys and busy timeout apply per connection, WAL uses a local disk. Schema versions above the supported version are refused.

Entities are `opening`, `progress`, `favorite`, `preferences`; keys are scoped by authenticated user. Progress identity is infoHash + normalized full path + length unless explicit metadata correspondence exists. A torrent file ID is an API selector, not a global content identity. DTOs reject release URLs/passkeys and nested arbitrary payloads. Server assigns revisions and timestamps. Mutations carry UUID, base revision, server/history epoch, optional playback-session sequence. Duplicate IDs return durable receipts; stale revisions yield explicit conflicts. Deletes use tombstones and intentional restore requires a new mutation. Snapshot invalidates old epoch outbox into explicit conflict resolution; old offline progress cannot silently resurrect cleared history.

For conflicting history updates to the same active record, Android compares the saved `openedAt` or `updatedAt` timestamps when both are available. A strictly newer server timestamp wins. Otherwise Android retries the latest queued local update against the current server revision. The saved position follows the winning record, including after a rewind. Deletion, restoration and epoch conflicts require manual resolution.

Android Room schema 5 migrates 1→2→3→4→5 without resetting old records. Snapshot pages are staged by account and replace the local library in one transaction after the final page. Cache/outbox/cursor/token keys include serverId:userId. Legacy local history stays until an explicit keep/delete choice; managed import is separate and explicit. Config schema 3 retains the server URL, scoped account, demo selection, theme and search mode. Upgrading schemas 1–2 drops obsolete service addresses and provider credentials. A profile without a server account opens setup. Local demo playback does not update account history. Completed downloads retain their original profile and server binding.

Watch Later orders active favorites by ascending server change cursor. Queued additions follow in outbox order. Openings only affect history. For older caches and snapshots without individual cursors, Android reads up to four change pages per sync and saves the cursor for each matching favorite revision. This scan has its own checkpoint and never replays the historical values. Demo favorites use a local sequence, initially seeded from the insertion order of existing rows.

Starting with server 0.1.41, authenticated GET routes under `metadata/segments/` supply optional skip markers. The server accepts only `series/{imdb}/{season}/{episode}/{seconds}`, `mappings/{imdb}` and `anime/{mal}/{episode}/{milliseconds}`. The server chooses fixed provider origins, never forwarding account credentials. On older API 1 deployments without these endpoints the player continues without online markers. Locally saved markers remain available.

Control requests have finite deadlines; media has no total call timeout. A continuing stream checks session/device/user validity every five seconds and survives access-token rotation of its session. New streams need a valid access token. Client refreshes sessions before playback and periodically while active. Limits: two streams per user/four global; bounded concurrent playback preparation/uploads; paginated sync; bounded cache/body sizes. These are protective limits, not throughput benchmarks.

## TV connection settings file

Client-only JSON: `{"type":"mjwatch-tv","schema":1,"url":"https://host:port/","ca":"PEM or empty"}`.
The file carries public connection settings, never account credentials or an
invitation. The importer limits it to 64 KiB and validates HTTPS and CA format.
It previews the origin and requires an explicit CA fingerprint comparison against
the authenticated phone before storing trust for that exact origin. Empty CA uses
Android system trust. Import does not approve a TV or create a session: the existing
pairing code, phone device preview, explicit approval and separate polling secret
remain required. General config export continues to exclude CA and account secrets.

## QR bootstrap

The default TV path now starts a temporary local encrypted inbox. The scanned
`mjwatch://tv-connect?v=1&ip=PRIVATE_IPV4&port=EPHEMERAL&key=BASE64URL_32_BYTES`
invitation authenticates AES-GCM setup/status/cancel messages, bound to endpoint
and direction by associated data. It expires after five minutes and accepts one
phone nonce. The phone first verifies its managed session and transfers the
public TV settings packet, display name and public server/user IDs. TV verifies
those IDs against its authenticated `me` response before saving any session.
TV explicitly accepts the origin
and QR-authenticated phone proposal before saving CA trust. The existing managed
pairing code, server preview, explicit phone approval and separate TV polling
secret still gate session issuance. This is client-side bootstrap; backend API
and TLS/hostname verification are unchanged. See `docs/testing/TV-QR.md`.
