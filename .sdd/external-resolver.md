# Generic external resolver (yt-dlp) â€” design

## Decision

Do not add per-site code. No `youtubeId`, no TikTok/Instagram/Reddit branches, no
`fxtwitter` domain rewriting, no invisible WebView interception. Those are brittle, break when a
site changes, and do not cover yt-dlp's catalogue.

One generic resolver interface handles every supported page:

```kotlin
interface ExternalResolver {
    suspend fun resolve(url: String): ResolveResult
}

sealed interface ResolveResult {
    data class Media(val url: String, val headers: List<Pair<String, String>> = emptyList()) : ResolveResult
    data object ModuleMissing : ResolveResult
    data class Unsupported(val reason: String? = null) : ResolveResult
}
```

## Reuse from YTDLnis (accepted route)

YTDLnis is GPL-3.0 and is an app, not a library. Do not merge its UI or downloader into
ExtYomi. Reuse its runtime stack in a separate, clearly GPL-3.0 module APK:

- `io.github.deniscerri:ytdlnis_packages.python:3.14.10`
- `io.github.deniscerri:ytdlnis_packages.ffmpeg:9.0.2`
- `io.github.deniscerri:ytdlnis_packages.bash:1.0.0`
- `io.github.deniscerri:ytdlnis_packages.aria2c:3.1.0`
- The same package update logic as YTDLnis (`deniscerri/ytdlnis-packages`).
- The same yt-dlp update channels (stable/beta/nightly) and user-selectable yt-dlp source.
- JS runtimes / PO-token providers where a site needs them; no site-specific code in ExtYomi.

Proposed component layout (separate Gradle application module, package
`com.pepethecarton17.extyomi.resolver`):

```text
resolver/
  AndroidManifest.xml          # exported bound service, signature-protected
  aidl/IResolver.aidl          # resolve(url, options) -> JSON
  ResolverService.kt           # binds AIDL to YtDlpRunner
  YtDlpRunner.kt               # extracts Python/packages, runs: python yt-dlp -J -g ...
  PackageUpdater.kt            # ytdlnis-packages + yt-dlp update channels
  ResolverActivity.kt          # version, packages, update/delete, licenses
```

ExtYomi calls `bindService(Intent("...ResolverService"))`; if it is missing, it shows the
install prompt. The module is installed/updated as an APK, so the base app stays Apache-2.0
and does not carry Python or GPL code.

## Primary backend: optional yt-dlp module

- yt-dlp supports the broad catalogue (currently >1700 extractors), including YouTube and the
  social sites, so it is the only realistic generic backend.
- It needs Python. Do not bundle it in the base APK. Ship an optional module (separate APK or
  downloaded archive) under `Settings > Player > Advanced`, with install, update and delete.
- The module exposes a local service/API. ExtYomi only talks to `ExternalResolver`; it never knows
  site names.
- First share of a page link with no module: show one prompt (â€œEste enlace necesita el mÃ³duloâ€,
  install/cancel). Cancel must leave no partial state.
- The module stays updateable independently from ExtYomi.
- If the module cannot be built/signed here, the feature must remain â€œnot installedâ€ rather than
  emulate it with per-site hacks.

## Optional secondary backend: generic HTTP resolver

A user-configured Cobalt-compatible endpoint can be used as a service fallback:

- `POST {endpoint}` with `{ "url": ... }`, JSON response with a direct media URL.
- The endpoint is a setting, not hardcoded; no site logic in ExtYomi.
- This avoids shipping Python for users who already self-host/use such a service.
- It is optional and clearly marked as third-party; failures fall back to the module prompt.

## What was explicitly rejected

- **WebView + shouldInterceptRequest**: ad-heavy pages, anti-bot, DRM, app-only playback, multiple
  requests, no reliable `.mp4` for every site, and it is still a per-site DOM/network guess.
- **fxtwitter/vxtwitter domain replacement**: single-site metadata trick; not a generic resolver.
- **Hardcoded YouTube visitor/player logic**: exactly the unique-site support the URL section must
  avoid.

## Integration points

1. `ExternalUrlRouter` classifies only **direct** media by extension/content:
   video, image, EPUB, else `UNSUPPORTED`.
2. `UNSUPPORTED` -> `ExternalResolver.resolve(url)`.
3. `resolve` may download/extract to cache; the player/reader still receives a normal direct URL
   plus headers, so history and downloads keep working.
4. Settings entry with module state is the only UI that mentions the backend.

## Implemented in 0.3.59

- The module lives in the `resolver/` Gradle application module and is built as
  `extyomi-resolver-release.apk` by the manual `Resolver module` workflow.
- It embeds `io.github.junkfood02.youtubedl-android:library:0.18.1` and `:ffmpeg:0.18.1`
  (GPL-3.0), not the YTDLnis packages listed above. The service uses `Messenger` instead of AIDL:
  `MSG_RESOLVE` (1) carries `url`; `MSG_RESULT` (2) returns `{"status":"ok","url":...}`.
- The service is signature-protected (`com.pepethecarton17.extyomi.resolver.BIND`). The module APK
  must be signed with the same key as the ExtYomi build that uses it (the Preview key for
  `com.pepethecarton17.extyomi.preview`).
- `ExternalResolverClient` in the app binds, parses the response and feeds the URL + HTTP headers
  into `ExternalPlayback`, so History/downloads/cache-bypass keep working. If the module is absent
  the dialog offers the APK download; Settings > Player > Advanced shows its version and can
  install it in-app.
- Release asset: `resolver-v0.1.0/extyomi-resolver-<abi>-release.apk` in the Preview repository.
  The app opens the release page; it no longer downloads or installs the APK itself, because
  that path triggered Android's "can install unknown apps" warning. The module requests only
  INTERNET and ACCESS_NETWORK_STATE, so the warning is not from the module.
