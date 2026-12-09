# Novel TTS + external novel repos — progress ledger

Branch: feature branches per release (currently `fix/preview-0.3.9`); Preview only, never stable/main.

## Scope
- TTS module for novels: system TTS engine (HayaiTTS recommended for offline neural voices),
  paragraph highlight, resume position, selection actions, TTS settings tab, auto-scroll coupled.
- LNReader-compatible JavaScript novel plugins: repo catalog, install/update/uninstall, source
  registration, browse/search/details/chapters/text.
- APK-compatible repos (Tsundoku, NovelSourcery, IReader/Shosetsu compatibility) remain supported.
- Mangayomi (Dart/Flutter) and native Shosetsu Lua runtimes are a later phase; the repo dialog must
  detect them and explain the limitation instead of silently adding a dead repo.

## Ownership
- Main: build/deps, QuickJS migration, manifest, i18n, integration, compile, audit.
- TTS core: TextViewer/TextWebView/ReaderPreferences + `ui/reader/tts/*`.
- TTS UI: TtsSettingsPage/ReaderSettingsDialog/ReaderAppBars/ReaderActivity.
- JS plugins: `novelplugin/*`, AndroidMangaSourceManager, AppModule.

## Completed
- `quickjs-kt` 1.0.0-alpha13 replaces `app.cash.quickjs` (single `libquickjs.so`).
- `JavaScriptEngine` migrated to quickjs-kt.
- Cheerio bundle asset copied to `app/src/main/assets/js/vendor/cheerio.bundle.js` + NOTICE.
- TTS strings (base/es), TTS queries/service in manifest, foreground media playback permission.
- `SourcePreferences.novelJsPluginRepos()` and `disabledNovelJsPlugins()`.

## Integrated
- TTS core: `ui/reader/tts/*` (service/controller/queue/language/document/runtime), TextViewer
  paragraph loading/highlight/progress/auto-advance/selection actions, sanitized WebView.
- TTS UI: 4th reader-settings tab, install dialog, top-bar play/pause/install, HayaiTTS link,
  engine/language/voice/speed/pitch/background controls.
- JS plugins: `novelplugin/*` (models, repo document, file store, manager, QuickJS runtime +
  Cheerio bridge, LNReader source), source-manager wiring, main AppModule registration.
- JS plugin UI: coffee-screen `NovelJsPluginsScreen` + model, "Plugins JS" action in Novel
  extensions, recommended repos header, format detector (APK / LNReader JS / Mangayomi reject /
  Shosetsu Lua reject).
- Reading path: `NovelHttpPageLoader` accepts any `MangaSource` novel, so JS plugins open chapters;
  `ChapterLoader` uses it before the HttpSource branch.
- Download actions are hidden for non-HttpSource sources (JS plugin downloads are a later phase).

## Hero/feed fixes from user report
- Hero preview now applies hoster `mpvArgs` as per-file `loadfile` options (same as the full
  player) instead of global options, resets `http-header-fields`, and caps each hoster attempt
  at 12 s.
- Player hand-off from the hero now explicitly releases libmpv and waits 650 ms before starting
  `PlayerActivity`, avoiding a black player on devices where the old surface was still attached.
- Featured auto-slide now re-checks `homeHeroAutoScroll` after its sleep, so turning the switch
  off cannot be overridden by an in-flight 30/60/120 s timer.
- TTS paragraph extraction fixed: `selector` included the element itself, so every chapter was
  collapsing into one paragraph. Leaf blocks now split correctly (tests cover this).

## 0.3.9 hardening (from the audit)
- `NovelNetworkPolicy`: blocks loopback/LAN/link-local literals and resolved DNS addresses, applied
  as a network interceptor so every redirect hop is validated (repos, plugin `fetch`, detector).
- JavaScript repos and plugin code now require HTTPS (validation, downloads, UI error).
- Broken optional plugin icons no longer invalidate the whole descriptor.
- QuickJS VMs get a 64 MB memory limit and 4 MB stack; plugin fetch cap reduced to 8 MB.
- Plugin calls are serialised per source (no interleaved evaluations/polling) and polling dropped
  from 25 ms to 100 ms; caches cap entries at 4 and skip results over 2M chars.
- Install downloads outside the catalog mutex; download loops honour coroutine cancellation.
- JS catalogue: real refresh indicator, visible per-repo errors instead of an empty screen, and
  available plugins resolve their relative icons against their repository.
- Repository detection unwraps `plugins`/`sources` envelopes and reports checking/added/HTTPS.
- Library bulk download is hidden for selections containing non-HttpSource sources, and the model
  skips them as a second guard.
- Reader "open in WebView" now works for JS plugin sources (opens the plugin site for Cloudflare
  or login), reusing the cookie bridge.
- Pausing TTS clears auto-scroll/keep-screen at settle time and keeps the media notification so
  playback can resume from the notification.
- Fetch logging redacts query strings.

## Pending
- Auditoría, pendientes mayores para una fase posterior: refresh de repos fuera del mutex, evicción
  de runtimes QuickJS inactivos, preparar HTML/TTS fuera del hilo principal y estado de colisión de
  source ids en la UI. No bloquean 0.3.9.
- Device check: install TTS module, add LNReader repo, install one plugin, open a chapter; retest
  hero preview/player on the phone and WSA.
- Changelog/release note for 0.3.9. No local preview APK: there is no `preview.p12`/keystore here,
  so the signed build must come from CI or the machine that holds the key.

## Verification
- Version bumped to versionCode 93 / versionName 0.3.9 (Preview only).
- `:app:testDebugUnitTest --tests ...` 27/27 PASSED (TTS + plugin models/repo/HTTPS/icon).
- `spotlessApply` BUILD SUCCESSFUL; `git diff --check` clean.
- `:app:compilePreviewKotlin` BUILD SUCCESSFUL after the 0.3.9 changes.
- Still manual: install TTS module, play/pause, highlight, selection actions, resume, next chapter;
  add LNReader repo, install one plugin, browse/search/open a chapter/open site; hero on phone/WSA.
