# Generic external resolver (yt-dlp) — design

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
- First share of a page link with no module: show one prompt (“Este enlace necesita el módulo”,
  install/cancel). Cancel must leave no partial state.
- The module stays updateable independently from ExtYomi.
- If the module cannot be built/signed here, the feature must remain “not installed” rather than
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
