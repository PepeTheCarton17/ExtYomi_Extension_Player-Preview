# Animetail Nightly parity — progress ledger

Preview only. Never push stable. Never merge to `main` without the user's confirmation.
Versioning: stay on `0.3.x`; `versionCode` increases by one per release.

## Source of truth

- Animetail Nightly **r10049** is built from `Animetailapp/Animetail` `master`.
  `Animetail-preview` only hosts the workflow.
- Analysed commit: `b9881777ecd3108a37e5f8ea83488caf722d098a` (2026-12-11, `versionName 0.21.2.0`).
- Licence: Apache-2.0. Keep the Animetail copyright header on ported files.

## What ExtYomi already had

| Feature | State | Notes |
|---|---|---|
| Hoster list cache | Yes | `HosterCache` + `HosterCacheStore`, 24 h default. |
| Video link cache | Yes | keyed by source + hoster + episode; 2 h default. |
| Cache durations UI | Yes | `pref_hoster_list_cache_minutes`, `pref_hoster_cache_minutes`. |
| Clear link cache | Yes | `HosterCache.clear()`, global. |
| Server priority | Yes | global + per-source, `HosterPriority`, dialog. |
| Last played server/quality | Yes | `LastPlayedVideoStore`. |
| Intro/outro skip | Yes | `ChapterSkipPlanner` (ported from Animetail r10013). |
| Animetail-style Home feed | Yes | independent of the player. |

## Missing / incomplete

| Feature | State | PR |
|---|---|---|
| Cache correctness (loopback links, invalidation, write races) | Partial, fixed in 0.3.34 | 1 |
| Reset server priority | Missing | 1 |
| Priority editor names for sources without hosters | Missing | 1 |
| Cache size in settings | Missing | 1 |
| Remember subtitles/audio | Missing | 2 |
| Switch server on playback failure | Missing | 2 |
| Early end as error | Only fallback sessions | 2 |
| Play finished download | Missing | 2 |
| Preload next episode | Missing | 2 |
| Video option/quality priority | Missing | 2 (optional) |
| Video cache proxy + buffer/prefetch | Missing | 3 |
| Log viewer + sensitive log redaction | Missing | 4 |
| Cloud sync (SyncYomi) | Missing | 5 |
| Google Drive sync | Missing | 6 (needs `client_secrets.json`) |
| Cast | Missing; only Web Video Caster hand-off | 7 (large, needs decision) |

## Decisions

- Do not re-port the existing hoster cache; harden it and keep ExtYomi's per-episode video key
  (ExtYomi already fixed an Animetail bug there).
- Use ExtYomi's `Injekt` graph, not Animetail's Metro graph.
- Keep `Backup` proto numbers unchanged. ExtYomi uses `107` for novel categories.
- Cloud sync must not reuse `DeviceSyncStore`: P2P state stays isolated.
- Google Drive needs a user-owned OAuth `client_secrets.json`; SyncYomi only needs host + API key.
- Cast is the largest block (two backends, LAN proxy). Separate phase.

## 0.3.34 — server cache and priority (PR 1)

- Hoster cache no longer persists loopback links (TorrServer, Mega, local relays).
- Cache writes are serialised with a generation guard and unique temp files; a clear can no longer
  be resurrected by an older delayed write.
- Reloading hosters invalidates only the current episode, not the whole source.
- TTL 0 for video lists also skips hoster lists that embed videos.
- Priority editor learns server names from video titles for extensions without hoster lists.
- Reset priority from the settings, the per-source dialog and the player quality sheet.
- Cache size shown in the clear-cache row.
- Tests: `HosterCacheTest`, `HosterCacheStoreTest`, `HosterPriorityTest`.

## 0.3.35 — player behaviour parity (PR 2)

- Remember the subtitle/audio track picked in each source (`RememberedTracksStore`), including a
  deliberately disabled subtitle track.
- Playback failures (mpv error, stalled stream) mark the video as failed, drop its cached links and
  move to the next server/quality; if none is left, use the opt-in source fallback.
- A stream that ends long before its duration is treated as an error, not as watched.
- A download that finishes while the episode is playing switches to the downloaded file.
- Near the end of an episode, resolve the next one's hosters/links so it opens faster.
- Tests: `RememberedTrackTest`, `RememberedTracksStoreTest`, `PlaybackStallDetectorTest`,
  `PlaybackEarlyEndDetectorTest`.

## 0.3.36 - log viewer and sensitive data (PR 3)

- File log (`filesDir/logs/app.log`, 2 MiB x 4 rotations) written by `FileLogcatLogger`, so the
  in-app log survives process death and system logcat spam.
- `LogViewerScreen` with filters (errors, downloads, cast, player, network), search, copy, share
  and clear. Uses `AppLogTail` for incremental reads.
- Central `LogRedactor` masks Authorization/Cookie headers, bearer/basic credentials, token query
  parameters, JSON credentials and URL user info. The toggle is on by default and redacts both
  the file log and the system log.
- `CrashLogUtil` now shares the redacted app log instead of raw `logcat *:E`.
- Tests: `LogRedactorTest`, `AppLogEntryParserTest`.

## Pull requests (open, do not merge)

- #123 `fix/animetail-cache-priority-0.3.34` → `main` — CI green.
- #124 `feat/animetail-player-behavior-0.3.35` → #123 — CI pending.
- #125 `feat/animetail-log-viewer-0.3.36` → #124 — CI pending.

Merge only after the user confirms and in order (#123 → #124 → #125).

## Remaining phases

4. Video cache proxy (NanoHTTPD): `VideoCacheProxy`, `VideoCacheStore`, ranges, HLS rewrite,
   segment prefetch, buffer/prefetch/fast-start settings and per-source clear. New dependency
   `org.nanohttpd:nanohttpd:2.3.1`; needs cleartext localhost. Highest risk of the remaining work.
5. SyncYomi cloud sync, adapted to ExtYomi's `Backup` (novel categories at proto 107). Do not
   reuse `DeviceSyncStore`.
6. Google Drive sync: needs a user-owned `client_secrets.json`/OAuth client; blocked until provided.
7. Cast: two backends (Google Cast SDK + direct CastV2) and a LAN media proxy; ~20 files. Needs a
   separate decision and a device to verify.
## 0.3.37 - video cache proxy (PR 4)

- Ported the NanoHTTPD local proxy from Animetail: disk blocks of 1 MiB, range requests, HLS
  playlist rewriting, segment prefetch, retry of failed parts, LRU eviction by episode/source.
- Added `org.nanohttpd:nanohttpd:2.3.1`.
- Player settings: cache size (off/256/512/1/2/4 GiB), memory buffer, download ahead, fast start,
  retry failed parts, clear cache when done, clear cache with current usage.
- `PlayerActivity.setVideo` sends http(s) URLs through the proxy when the cache is enabled.
- Cache can be cleared per source/episode from the proxy API; seen/downloaded episodes are cleared
  when `clearVideoCacheWhenDone` is on.

## 0.3.38 — cast server port (PR 5)

- Local HTTP server (NanoHTTPD) that serves `content://` files to cast receivers and external
  players, with Range support.
- Player > Internal > "Cast server" group with the port (default 8181, validated 1024-65535) and
  a foreground-service notification while it runs.
- The service is idle until the cast/external path starts it; the Chromecast UI itself is not
  included.

## 0.3.39 — cloud sync, SyncYomi and Google Drive (PR 6)

- `SyncPreferences` with device-local app-state keys for service, host, API key, ETag, tokens and
  device id; content flags remain ordinary preferences.
- `SyncService` merge for manga/anime/categories/sources/preferences, including
  `backupNovelCategories` and `BackupManga.novelCategories`.
- SyncYomi backend: GET/PUT `/api/sync/content`, `X-API-Token`, ETag/If-Match/If-None-Match.
- Google Drive backend: `appDataFolder`, gzip+protobuf, refresh token and delete.
- `SyncManager`, `SyncDataJob`, `SyncNotifier`, OAuth login activity and Settings > Data section.
- `BackupCreator.createBackup(options)` exposes the in-memory model; sync restores only when the
  merged backup really changed.
- Tests: `SyncMergeTest`, `SyncCodecTest`, `SyncPreferencesTest`.

## Pending verification

- PR build check on GitHub Actions (spotless, assembleRelease, testReleaseUnitTest).
- No local compilation allowed.
