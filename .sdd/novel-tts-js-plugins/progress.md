# Novel TTS + external novel repos — progress ledger

Branch: `fix/preview-0.3.7` (Preview only; never stable/main).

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

## Pending
- Hardening pendiente de la auditoría (no bloquea 0.3.8): exigir HTTPS para repos/código JS, validar
  IP resuelta y redirects (hoy se bloquean loopback/LAN literales), límite de memoria/stack en
  QuickJS, estados de refresco/error en el catálogo JS, descargas masivas desde la biblioteca para
  fuentes no HTTP y "abrir sitio del plugin" en WebView para Cloudflare/login.
- Ya corregido de la auditoría: borrado de plugins por nombre exacto (no prefijo), orden/numeración
  de capítulos, cookies confinadas al host del plugin y cancelación de corrutinas re-lanzada.
- Audit security/UX of the new screens and TTS foreground service (manifest review: TTS service is
  `exported=false` + `mediaPlayback`; still needs a live pass).
- Device check: install TTS module, add LNReader repo, install one plugin, open a chapter; retest
  hero preview/player on the phone and WSA.
- Changelog/release note for 0.3.8. No local preview APK: there is no `preview.p12`/keystore here,
  so the signed build must come from CI or the machine that holds the key.

## Verification
- Version bumped to versionCode 92 / versionName 0.3.8 (still `fix/preview-0.3.7` branch, Preview only).
- `:app:testDebugUnitTest --tests ...` 25/25 PASSED (TTS document/queue/text + plugin models/repo).
- `spotlessApply` BUILD SUCCESSFUL; `git diff --check` clean.
- `:app:compilePreviewKotlin` BUILD SUCCESSFUL after the final hero/TTS edits.
- Still manual: install TTS module, play/pause, highlight, selection actions, resume, next chapter;
  add LNReader repo, install one plugin, browse/search, open a chapter; hero on phone/WSA.
