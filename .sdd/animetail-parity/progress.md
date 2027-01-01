# Animetail Nightly parity — progress ledger

Preview only. Never push stable. Never merge to `main` without the user's confirmation.
Versioning: stay on `0.4.x`; `versionCode` increases by one per release.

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

## 0.3.40 — HLS playback diagnostics (PR 7)

- `network-timeout` raised from 10 s to 60 s so slow HLS audio/segment requests are not dropped.
- Audio track falls back to the first real track instead of index 1; tracks/selected ids are logged.
- Early end now uses the episode duration when mpv has no duration (HLS) and treats an eof after
  real progress while loading as an error.
- Stall watchdog starts even when automatic server switching is off, so a dead stream surfaces a
  toast and clears the loading state instead of spinning forever.
- Playback errors and whether the video went through the local proxy are logged for diagnosis.

## 0.3.41 — settings crash and playback diagnostics (PR 8)

- Settings category taps no longer push/replace the screen that is already shown. Replacing it
  again gave AnimatedContent the same saveable-state key and crashed with
  `Key ...:transition was used multiple times`.
- Playback logs include the video title and playback id, the position/duration/track counts on
  error, and the target video when switching servers.
- WSA check with the video cache off: StreamWish/EarnVids HLS reaches mpv directly
  (`proxied=false`) and still fails with `Invalid NAL unit size`, so the corruption comes from the
  hoster/extension stream, not from the local cache proxy.

## 0.3.42 — extension HTTP servers, WebView, novels and FFmpeg 9

- Player upgraded to `mpv-android-lib 0.1.16` + `ffmpeg-kit-next 1.0.0` (FFmpeg 9, `Lavc63.1.102`).
  The new library removed the static `MPVLib` singleton, so `is.xyz.mpv.MPVLib` is now a small
  compatibility facade over the instance API (`MPV`) and `AniyomiMPVView` creates/initializes it
  (gpu-next, PiP, tracks, stats and the rest of the player stay on the same call sites).
- `MpvEnvironment` serializes player and hero preview; the player now releases the environment on
  destroy (`releaseIfOwner`), so the Home hero preview can start afterwards (the owner used to
  stay pointing at the destroyed player).
- `event(int, MPVNode)` is translated to the old observer interface; `file_error` triggers
  `efEvent` only when the file ends with an error, not on a normal EOF.
- Extensions can use a local HTTP server again: `HttpServer.PLACEHOLDER_URL`,
  `Video.usesHttpServer()`/`copyHttpServer()`, `Video.memo`, the ext-lib 16 constructors and
  `AnimeHttpSource.createHttpServer()` are back. The player starts the extension's server, rewrites
  `localhost:1`/`localhost:8080` to the real port before playing, and stops it on exit and on the
  next video. The NanoHTTPD keep rule is back in `source-api/consumer-proguard.pro`, so R8 doesn't
  strip local servers from extensions.
- WebView parity with the upstream: `setUserAgent()` updates the `Sec-CH-UA` client hints
  (`androidx.webkit`), popups are enabled, and the `origin` header is filtered before reaching the
  WebView (a mismatched origin can kill the renderer).
- Novels appear again in History and Updates. The novel feeds no longer depend on the Novel tab
  being in the bottom bar; they follow the Home sections mode, which is the setting that actually
  controls them.

## Pending verification

- PR build check on GitHub Actions (spotless, assembleRelease, testReleaseUnitTest).
- No local compilation allowed.
## 0.3.43 — hero con audio y hero ancho invertido

- El controlador del hero arranca con el sonido guardado (`homeHeroPreviewSound`) en vez de mudo;
  el primer attach ya suena y no depende de que el `LaunchedEffect` llegue después.
- En pantallas anchas (WSA/tablet), el reproductor del hero queda totalmente a la derecha y la
  portada pasa al panel izquierdo, pegado al reproductor, tanto en el estilo clásico como en
  Nekoyomi. El degradado horizontal se invierte para fundir la portada hacia el reproductor.
- El texto del hero clásico se mantiene sobre la portada con un scrim inferior para legibilidad.
- Solo se reutilizan tokens/componentes existentes; no se añaden colores ni tipografías nuevas.

## 0.3.61 - Instalacion manual del modulo

- Se elimina la descarga e instalacion del APK del modulo desde ExtYomi. Ese flujo usaba el
  instalador de paquetes de la app y disparaba el aviso "puede instalar aplicaciones daninas"
  (el mismo permiso que usan las extensiones, pero con un APK de otra app). Ahora Ajustes >
  Reproductor > Avanzado y el dialogo de URL abren la pagina del release; el APK se instala
  manualmente con el sistema.
- El permiso REQUEST_INSTALL_PACKAGES se mantiene para las extensiones. El modulo no lo pide:
  solo INTERNET y ACCESS_NETWORK_STATE, asi que el aviso no viene del modulo.

## 0.3.62 - Quitar el boton de descarga de Historial y corregir el crash externo

- Se elimina el boton de descarga que se habia anadido a las entradas de Historial y todo el
  handoff a YTDLnis. La descarga sigue siendo la del boton existente del anime/episodio, con su
  dialogo de calidades, subtitulos y pistas de audio. No se anade UI nueva para descargar.
- Se corrige el `NullPointerException` de `isSourceForTorrents` al abrir una entrada externa
  desde Historial: las fuentes que no son extensiones (ExtYomi externo) ya no usan `!!`.
- Se quita la visibilidad del paquete YTDLnis y el texto asociado, que ya no se usan.
- El enlace del modulo abre directamente el APK universal en el navegador/gestor, no el
  instalador de ExtYomi. El APK se instala fuera de la app y el gestor de extensiones lo reconoce.
- Se retira el permiso privilegiado UPDATE_PACKAGES_WITHOUT_USER_ACTION del manifest; no era
  utilizable por una app normal y solo anadia avisos de instalacion.

## 0.3.83 - API de carrusel preservada en R8 para extensiones

- Corregido el reconocimiento de extensiones del carrusel (Shorts): el manifiesto de la
  extension ya declaraba `tachiyomi.animeextension` y ExtYomi la detectaba, pero R8 del APK
  release eliminaba/inlineaba miembros de `CarouselAnimeSource` (`CarouselRailAction.Companion`,
  constructores con argumentos por defecto, getters y campos) y al instanciar `Shorts` se
  producia `NoSuchMethodError`; `AnimeExtensionLoader` devolvia Error y la extension quedaba
  fuera de instaladas.
- `source-api/consumer-proguard.pro` y `app/proguard-rules.pro` ahora preservan sin
  optimizacion la API publica `eu.kanade.tachiyomi.animesource.Carousel*` (interfaz,
  `CarouselConfig`, `CarouselRailAction` + Companion, `CarouselExtensionAction`,
  `CarouselSection`, `CarouselFeedItem`, `CarouselPage`).
- Reproducido en emulador 0.3.82 con Shorts 14.1: `NoSuchMethodError` en
  `CarouselRailAction$Companion.getDefaultActions()`, `Extension load error: Shorts` y la
  extension no queda registrada como instalada.
- Compilado en Actions y verificado en emulador 0.3.83 con Shorts 14.1: sin
  `Extension load error`, la fuente aparece con boton de carrusel y ExtYomi la muestra bajo
  "Installed" (sin boton Install).

## 0.3.84 - Carga del carrusel en segundo plano

- Al abrir el carrusel, el feed, la busqueda, la precarga y la carga del primer capitulo
  corrian en `viewModelScope.launch` (hilo principal); en Shorts la carga de hosters/videos
  lanzaba `NetworkOnMainThreadException` y el reproductor no iniciaba el capitulo.
- Los jobs del carrusel (`reloadCarouselFeed`, busqueda, busqueda al abrir, load more,
  reproduccion de item y prefetch) y la descarga de episodio pasan a `Dispatchers.IO`.
- Compilado en Actions y verificado en emulador 0.3.84: sin `NetworkOnMainThreadException`;
  la carga del feed y del primer short corre en IO (el emulador recibe `LOGIN_REQUIRED` de
  YouTube por la IP del centro de datos, ajeno a la app).

## 0.4.15 - Instalacion de extensiones y salto al siguiente episodio

- Extensiones: el `PendingIntent` de `PackageInstaller` volvia a llevar un URI de datos en el
  `Intent` base desde 0.4.14. El receptor dinamico solo declara la accion, y `IntentFilter` no
  casa un Intent con datos si el filtro no declara esquema, asi que el sistema descartaba en
  silencio los avisos `STATUS_PENDING_USER_ACTION`/`STATUS_SUCCESS`: no salia el dialogo del
  instalador y la extension quedaba en «Instalando». Se quita el URI del Intent base y el filtro
  de callbacks tardios usa `PackageInstaller.EXTRA_SESSION_ID` (presente en los avisos del
  sistema). Mismo arreglo en anime y manga/novelas.
- Reproductor: `BottomLeftPlayerControls` usaba `currentChapter!!` dentro del contenido de
  `AnimatedVisibility`. Al cambiar de episodio, `currentChapter` pasa a null y la animacion de
  salida recompone el contenido con null, lanzando `NullPointerException` y cerrando la actividad
  al terminar o saltar de episodio. Ahora usa `currentChapter?.let` y el manejador de errores
  inesperados muestra siempre un mensaje (nunca un toast vacio).
- App 0.4.15 / 200.

## 0.4.16 - Novedades solo al actualizar, sync Estable-Preview y aviso de actualizacion

- Novedades: al instalar desde cero se guarda en silencio el `versionCode` instalado y no se
  muestra ningun dialogo (tampoco durante el onboarding). Si ya habia una version guardada, solo
  se muestran las entradas con `versionCode` mayor que la anterior y menor o igual que la
  instalada; `changesSince(0)` devuelve vacio. La comprobacion espera a que el onboarding termine
  en lugar de taparlo.
- Sincronizacion Estable <-> Preview: cada app se identifica con su variante (`stable`/`preview`)
  y su politica de direccion en QR, mensajes de emparejamiento, mensajes cifrados y peers; se
  muestra la etiqueta de variante en candidatos y dispositivos vinculados. Preview usa el puerto
  estable 51828 para no chocar con Estable (51827) en el mismo equipo.
- Opciones entre versiones ocultas por defecto tras **Mas > Ajustes > Avanzado > Mostrar apartado
  de sincronizacion Estable-Preview**. El nuevo grupo de la pantalla de sync permite desactivar la
  sincronizacion automatica solo con la otra version (el boton manual sigue funcionando) y elegir
  direccion (`Ambas`, `Solo Estable -> Preview`, `Solo Preview -> Estable`). La direccion efectiva
  es la interseccion de ambos peers; los eventos rechazados se confirman sin aplicar y se avisa si
  hay direcciones incompatibles.
- Tests nuevos: `AppChangelogTest` y casos de politica/serializacion en `DeviceSyncFoundationTest`.
- App 0.4.16 / 201.

## 0.4.41 - Extensiones en segundo plano (evita ANR al abrir en WSA)

- `MangaExtensionManager` y `AnimeExtensionManager` ya no cargan las extensiones de forma sincrona
  en el constructor: la carga inicial corre en `Dispatchers.IO` con `ExtensionInitialization` y
  `isInitialized` solo pasa a `true` al terminar (tambien si falla). Injekt ya no retiene el lock
  del singleton mientras una extension inicializa WebView u otro codigo lento, que congelaba el
  hilo principal y los workers (ANR `SystemJobService` en WSA).
- `installedExtensionsFlow`/`untrustedExtensionsFlow` se actualizan junto a sus mapas bajo el mismo
  lock, y `AndroidMangaSourceManager`/`AndroidAnimeSourceManager` esperan
  `extensionManager.isInitialized` antes de publicar fuentes y marcarse como inicializados (sin
  emision vacia prematura).
- `MangaLibraryUpdateJob`/`AnimeLibraryUpdateJob`, las pantallas de Biblioteca e Historial esperan
  `sourceManager.isInitialized` antes de mapear fuentes; recargas completas serializadas con `Mutex`.
- Tests nuevos: `ExtensionInitializationTest`. App 0.4.41 / 226.
- Historial: se elimina por completo el gesto de deslizar para borrar (`HistorySwipeToRemove`,
  `HistoryRowSwipe` y `HistorySwipe`) en Compacto y Detallado, incluido el bloqueo del pager
  durante el arrastre. El swipe horizontal vuelve a cambiar de pestaña (Anime/Manga/Novelas) y el
  borrado sigue disponible desde la hoja de acciones, la selección múltiple y los botones.
- Biblioteca: `LibrarySelectionActionsPopup` ya no usa el fallback por encima de la entrada.
  Coloca el recuadro debajo si cabe sobre la barra inferior; si no, a la derecha o izquierda
  alineado con el borde superior de la entrada; y si no hay sitio, lo mantiene junto a la entrada
  justo encima de la barra. `calculateLibraryActionsPopupPosition` es pura y tiene
  `LibraryActionsPopupPositionTest` (5 casos).
- Crash externo `DeadSystemRuntimeException` (POCO, Android 15, 0.4.40): al morir
  `system_server`, `PackageManager.getPackageInfo` lanzó `DeadSystemException` durante la
  composición de `MangaSourceIcon` al leer el icono de una extensión. `MangaExtensionLoader` y
  `AnimeExtensionLoader` capturan fallos `RuntimeException` del `PackageManager` (también al listar
  paquetes o leer archivos privados) y devuelven null; `getAppIconForSource` ya no usa `!!` y
  tolera fallos al cargar el icono.
- Revisión del PR de ANR: `getInstalledExtensionSigners` protege también el archivo privado, y
  `AndroidMangaSourceManager`/`AndroidAnimeSourceManager` esperan la carga inicial con
  `awaitInitializedOrTimeout` (30 s) para que una extensión colgada no deje Biblioteca, Historial
  ni los jobs de actualización esperando para siempre; si vence el plazo publican las fuentes
  disponibles y se actualizan cuando llega la emisión de extensiones. Tests nuevos en
  `ExtensionInitializationTest`.

## 0.4.42 - Borrado multiple del Historial

- `HistoryRemovalCoordinator` persiste el borrado en cuanto se pulsa Eliminar (o se borra una fila)
  en lugar de esperar a que termine el snackbar de deshacer: oculta las filas al instante, encola
  el reset en un scope IO independiente del `screenModelScope` y deshace solo si se pulsa Deshacer,
  restaurando cada entrada con su `itemId` y `viewedAt` mediante `UpsertMangaHistory` /
  `UpsertAnimeHistory`. Si se sale de la pantalla con el snackbar visible el borrado ya quedó
  guardado; antes el commit se cancelaba con el modelo/actividad y las filas volvían a aparecer.
- Las operaciones de borrar/deshacer/confirmar se encadenan en orden para que un Deshacer inmediato
  no compita con el reset pendiente.
- `MangaHistoryTab` y `AnimeHistoryTab` recuerdan su `SnackbarHostState` con `remember` (antes se
  recreaba al recomponer la pestaña y el snackbar podía quedar desligado del host).
- Test nuevo: `HistoryRemovalCoordinatorTest` (borrado inmediato, deshacer tras borrar y deshacer
  parcial). App 0.4.42 / 227.

## 0.4.43 - Marca ExtYomi, README y creditos

- Iconos: Estable conserva su icono de play con puntero (foreground adaptativo original); se
  reconstruyen sus PNG legados. Preview conserva el icono de pausa. El README muestra ambos iconos
  por canal en lugar del logo antiguo. Los recursos sin fondo de notificacion y splash
  (`drawable-*/ic_ani.png` e `ic_splash_paw.png`) y las variantes gris y monocromo se generan desde
  los iconos de Estable (play con puntero) y Preview (pausa), conservando nombres y tamanos; Preview
  los sobrescribe en `app/src/preview/res`.
- Acerca de: el enlace de GitHub apunta al repositorio de la variante instalada (Preview o Estable)
  mediante `GITHUB_REPO` y se retira el enlace al Discord de Nekoyomi.
- Textos: las menciones visibles a Nekoyomi en todas las traducciones de `i18n` e `i18n-aniyomi`
  pasan a ser ExtYomi; los User-Agent de seguimiento usan ExtYomi y el de Bangumi apunta a
  `GITHUB_REPO`. La clave publica de OpenSubtitles registrada para Nekoyomi se conserva.
- README y documentacion: canales Estable y Preview con sus versiones y descargas propias, seccion
  de novelas en el lector, reproduccion de videos externos en la app sin mencionar URL, creditos a
  Nekoyomi, Aniyomi, Mihon, Tachiyomi y Animetail, y licencia con ExtYomi. CONTRIBUTING, plantillas
  de issues, fastlane y docs de apps independientes actualizados.
- App 0.4.43 / 228.

## 0.4.44 - Transmision, WebGPU, FlareSolverr y Descargas/Conversion

- Transmision completa: Google Cast (`play-services-cast-framework`), Direct Cast y DLNA con cola,
  mini-reproductor y burbuja, envio desde el reproductor (incluidos episodios en cola) y desde
  Descargas (episodio, seleccion multiple, cola completa), servidor local (`LocalHttpServerHolder`),
  `CastManager`, subtitulos propios y ajustes en Reproductor > Transmision. Se anaden Google Cast
  y `AMNIS` a Reproductor externo, `alwaysPlayOnCast`, y el modulo `i18n-tail` con compatibilidad
  `mihon.app.di.AppGraph` sobre Injekt.
- WebGPU: visor de alta calidad (`webgpuviewer`/`imagedecoder`, Coil 3.6.3) para paginas y tiras
  webtoon, con `WebGpuViewerSettingsState`, preferencias propias, `ReadingMode`,
  `ReaderSettingsScreenModel` y el interruptor de renderizador de alta calidad en Ajustes avanzados.
- Cloudflare: `FlareSolverrInterceptor` configurable en Ajustes avanzados, integrado en
  `NetworkHelper`/`CloudflareInterceptor`, con prueba de conexion y tests.
- Descargas y conversion: `AnimeDownloader` con descarga en paralelo, reintento con enlace nuevo y
  con otros servidores, lectura anticipada, restricciones del dispositivo, prioridades y
  condiciones; `DownloadStreamRelay`, `DownloadConverter`, `ConversionTarget`,
  `DownloadConversionPlan`, `FFprobe`, `KeptOriginalVideo`, presets de conversion y ajustes de
  Conversion. Biblioteca descargada con metadatos por episodio (`MatroskaMetadata`), miniaturas,
  progreso, vista lista/cuadricula con overlay, `AnimeDownloadIssuesScreen`, incidencias en la cola,
  reproduccion interna/externa y borrado de finalizados.
- Cast en Descargas: `DownloadsCastActions`, `DownloadedCastVideo`, `DownloadPlayback`, mini
  reproductor Cast/DLNA en biblioteca y titulo descargado, envio de episodio/seleccion/cola y menu
  de conexion, solo para anime.
- Validacion: GitHub Actions (spotless, assembleRelease, testReleaseUnitTest) y dispositivo real a
  cargo del usuario. App 0.4.44 / 229.

## 0.4.45 - Historial, WebGPU y textos

- Historial: restaurado el boton Reproducir en la seleccion de anime (una entrada abre el episodio;
  varias usan la cola local de `PlayerActivity.newQueueIntent`/`playbackQueue` en `PlayerViewModel`)
  y anadido Leer en la seleccion de manga/novelas para abrir el capitulo que se estaba viendo.
- WebGPU: el visor portado exige `Composer.shouldExecute` (Compose 1.8+); se actualiza la BOM de
  Compose a 2026.06.01 (Compose 1.11.4, Material3 1.4.0) manteniendo AGP 8.13.2, Kotlin 2.2.0,
  `compileSdk 37`, Coil 3.1.0 y `webgpuviewer:58` sin transitivas. Corrige el `NoSuchMethodError`
  al abrir el renderizador de alta calidad.
- Lector: restaurado el autoscroll en `WebGpuViewerContinuous` con `AutoScrollFrameClock`,
  velocidad de `webtoonAutoScrollSpeed`, pausa al tocar/gesticular y slider en ajustes WebGPU;
  el boton de autoscroll vuelve a mostrarse en la barra del lector.
- Textos: reemplazadas las menciones visibles a Animetail en `i18n-tail` por ExtYomi (incluida la
  configuracion de Transmision). App 0.4.45 / 230.
- Validacion: GitHub Actions y dispositivo real a cargo del usuario.

## 0.4.46 - Cierre al abrir Ajustes

- Voyager actualizado de `1.0.1` a `2.2.21-1.10.3`, que incluye
  `safeHandleLifecycleEvent` para no mover a `STARTED` un `AndroidScreenLifecycleOwner` ya destruido
  durante las transiciones de `AnimatedContent` (crash al abrir Ajustes con Compose 1.11).
- App 0.4.46 / 231.

## 0.4.47 - Pantalla negra del renderizador de alta calidad

- Lector: si WebGPU no esta disponible en el dispositivo (sin adaptador/dispositivo compatible o
  sin las funciones WGSL necesarias), `ReadingMode.toViewer` elige el visor estandar en lugar del
  visor WebGPU y avisa una vez mediante `pref_high_quality_renderer_fallback`.
- Si el renderizador falla en tiempo de ejecucion (`ImageViewerState.onRenderUnavailable` o
  `WebGpuRenderer.onDeviceLost`), `WebGpuViewer` avisa a `ReaderActivity`, que sustituye el visor
  WebGPU por el visor clasico conservando el capitulo y la pagina actuales; la sesion continua en
  el visor estandar.
- Portada: `MangaCoverDialog` usa la vista clasica cuando WebGPU no esta disponible y cambia a
  ella si el render falla.
- App 0.4.47 / 232. Validacion: GitHub Actions y dispositivo real a cargo del usuario.

## 0.4.48 - Novedades detalladas, Biblioteca inteligente, AV1, iconos y Cast

- Novedades: modo Detallado opcional portado de Animetail (agrupacion por dia/semana, hero/wide/tiles,
  filtros y filtros rapidos, seleccion, descargas y Cast) manteniendo el modo Compacto actual por
  defecto. Apariencia agrupa "Novedades e Historial" con selector de diseno y pagina dedicada
  (`UpdatesGridScreen`) para columnas vertical/horizontal; el modo automatico usa minimo de 2
  columnas (antes 3). Preferencias en `UpdatesPreferences`, dominio `mihon.domain.calendar` y tests.
- Biblioteca: actualizaciones inteligentes con `ExpectedReleaseDay`, `NothingDue`,
  `entryUpdateRestrictions(manual, checkEveryEntry)`, `manualUpdateIgnoresReleasePeriod`,
  `useTrackerAiringTime`, `notifySkippedUpdates`, `KEY_CHECK_EVERY_ENTRY`, notificacion/archivo de
  omitidos, toast de nada pendiente, intervalos personalizados/estimados y alineacion con airing;
  ajustes nuevos en Biblioteca (Removal/confirmLibraryRemoval, hideMissingChapters) y Advanced
  (`confirmDatabaseClear`). No se portaron secretCategories ni group update type por falta del
  sistema de categorias secretas/grupos en ExtYomi; banner de progreso omitido.
- Reproductor: conversion AV1 al vuelo (`Av1TranscodeMode` AUTO/ON/OFF, deteccion AV1 HLS/MP4,
  FFmpegKit a HLS creciente con NanoHTTPD local, seek reiniciando conversion) y espera de surface
  antes de `loadfile` para evitar `h264_mediacodec` sin surface; eliminado `subfont.ttf` inexistente.
- Interfaz/Cast: iconos `ic_ani` e `ic_splash_paw` reescalados a tamano equivalente al anterior;
  nuevo icono de app Honoka en Apariencia (alias `HonokaIcon`, recursos `ic_launcher_honoka*`);
  orden inicial de barra Anime, Manga, Novelas, Actualizaciones, Explorar, Mas; mini reproductor Cast
  con `navigationBarsPadding`; `CastManager` con cleanup en Home/controles expandidos y registro
  idempotente de listeners; navegacion segura `pushOnce`/`navigateOnce` por clase para evitar el
  crash de Ajustes por doble pulsacion.
- App 0.4.48 / 233. Validacion: GitHub Actions y dispositivo real a cargo del usuario.

## 0.4.40 - Historial nuevo adaptado a pantallas grandes

- Corrige 0.4.39: en pantallas grandes ya NO se vuelve al historial legacy; se adapta el diseno
  nuevo (Compacto y Detallado) con cuadricula adaptable (2 columnas desde 720dp, 3 desde 1120dp),
  uso de todo el ancho, cabecera de dia sin rail en cuadricula y fila horizontal de Continuar
  con varias tarjetas en pantallas anchas. Se quita el aviso de Apariencia que decia que se usaba
  el predeterminado. App 0.4.40 / 225.

## 0.4.39 - Historial en pantallas grandes y navegacion de Explorar

- Historial: en pantallas grandes (`isTabletUi()`) se usa automaticamente el historial
  predeterminado (legacy), mejor adaptado, con aviso en Ajustes > Apariencia > Diseno de Historial.
- Explorar: nuevo modelo `ExploreSection` (Inicio, fuentes/extensiones/migracion por tipo y Apps
  independientes) con prefs `exploreHiddenSections`, `exploreOrder` y `exploreDefaultSection`.
- Ajustes > Explorar: grupo Navegacion con `ExploreNavigationScreen` para arrastrar el orden y
  elegir el apartado predeterminado al abrir (solo muestra apartados visibles; sin desactivar).
- Ajustes > Apariencia > Explorar: `ExploreSectionsScreen` para ocultar/desactivar apartados,
  incluidos Inicio y Apps independientes; los ocultos desaparecen tambien de la navegacion y se
  impide dejar Explorar sin apartados visibles.
- `BrowseTab` respeta orden, ocultos, predeterminado y modo agrupado; App 0.4.39 / 224.

## 0.4.38 - Nuevo diseno de historial (Animetail) y cola de descargas

- Historial: portado el rediseno de Animetail latest (d23b15f0) con logica pura en `app/.../domain/history`
  y pantalla nueva en `presentation/history` (modo Compacto por defecto y Detallado con carrusel
  Continuar, timeline por dias, seleccion multiple, swipe con deshacer, hoja de acciones, marcar
  visto/leido, favoritos y detalles). Incluye novelas usando el mismo diseno de manga con
  `novelOnly`; el historial anterior sigue disponible desde Ajustes > Apariencia > Diseno de
  Historial (`HistoryDesign`: COMPACT por defecto, DETAILED, SYSTEM_DEFAULT).
- Datos: nuevas queries `getHistoryEntries`/`getAnimeHistoryEntries` (sin migracion de esquema),
  modelos `MangaHistoryEntry`/`AnimeHistoryEntry` con progreso/estado y `isNovel`, metodos
  `subscribeEntries`/`awaitEntries`; el historial legacy y la sincronizacion quedan intactos.
- Cola de descargas: pestanas Anime/Manga/Novelas con strings correctas (`label_manga` en vez de
  `manga`), `DownloadQueueTracker` para recordar la ultima descarga pulsada, apertura en esa
  pestana y seguimiento automatico de la cola hasta vaciarla (swipe/click manual lo desactiva),
  filtrado manga/novela por `manga.isNovel` con reordenado que conserva los huecos del otro tipo.
- App 0.4.38 / 223.

## 0.4.37 - Paridad WebView/Cloudflare con Mihon (2026-12-23)

Portado el bloque WebView/Cloudflare de `mihonapp/mihon@f0c8cca` conservando las particularidades
de ExtYomi (Voyager, plugins JS/Lua, headers solo al host de la fuente, bloqueo de `blob:`/`intent://`
y sin tocar el resolver externo).
- `WebViewUtil`: UA por defecto desde la version del WebView instalado (min. Chrome 149),
  `setAcceptThirdPartyCookies(this, true)` real, `setUserAgent` con version exacta, marcas GREASE y
  hints de dispositivo/form factor, guardas `WebViewFeature`; se conservan todas las APIs locales.
  `NetworkPreferences` usa ese UA por defecto; `AndroidCookieJar` toma `CookieManager` de forma lazy.
- `CloudflareInterceptor`: deteccion `cf-mitigated: challenge` + `Server`, lock RW por host con
  recheck de `cf_clearance`, listener `cloudflare-challenge` en mundo aislado con fallback
  `addJavascriptInterface`, raiz para peticiones no-GET, `onReceivedHttpError`, `onRenderProcessGone`,
  limpieza/destruccion y borrado de `cf_clearance` al fallar. Mantiene la firma local sin
  `CoroutineScope`; el puente/mundo se renombra a `extyomi`.
- `WebViewInterceptor`: `prepareWebView()` protegido (comprueba WebView y avisa con `launchUI`) y
  `createWebView()` existente.
- Pantalla WebView: `WebViewScreenContent` con pila de ventanas/popups, `onCreateWindow` con gesto
  de usuario, guards JS con `isActive`, `onRenderProcessGone`, `onDispose`, UA case-insensitive con
  fallback y headers solo al host fuente (se conservan `blob:http` e `intent://`).
  `WebViewActivity`/`WebViewScreenModel` construyen headers con `toWebViewHeaders()` en IO (sin
  `Origin`), usan `StateFlow`/`LoadingScreen`, conservan los SourceManager locales y pasan
  `defaultUserAgentProvider`; `WebViewScreen` comprueba `supportsWebView`.
- Plugins/Lua: `NovelPluginLibrary` (wrapper JS `fetch`) y `ShosetsuPluginRuntime` usan
  `NetworkHelper.client` (heredan el interceptor) y `CookieManager`; el wrapper JS ahora propaga
  `r.error` para no perder fallos de red/Cloudflare. No se toca `TextWebView` ni el resolver externo.
- Menores: `<queries>` declara `com.android.chrome` para el spoof de `X-Requested-With`; strings
  `information_webview_crashed` y `action_webview_close_tab` en base/es.
- Tests: `WebViewUtilTest` (marcas Chrome 157/158 y hints telefono/tablet/Windows/macOS/Linux).
- App 0.4.37 / 222.

## 0.4.36 - Errores de extensiones, pantalla de crash y borrado de registros

Causa raiz del cierre sin pantalla de crash en 0.4.35: R8 eliminaba el getter `HttpException.getCode()`
(la clase quedaba en `seeds.txt` pero el metodo desaparecia de `usage.txt`). Las extensiones compiladas
aparte capturan `HttpException` y leen `code` (llamada a `getCode()I`), asi que un 403/404/416 normal
de una extension (por ejemplo, consulta/filtro desconocido) lanzaba `NoSuchMethodError`, que es un
`Error` y no lo capturaba `catch (e: Exception)` de `SourcePagingSource`. Ademas, la pantalla de crash
de 0.4.26 anadia `verticalScroll` a un `Text` dentro del `Column` que ya tiene `verticalScroll` en
`InfoScreen`: el proceso `:error_handler` tambien moria por `IllegalStateException` y la app parecia
cerrarse sin crash.
- R8: `-keep class eu.kanade.tachiyomi.network.HttpException { *; }` en `app/proguard-rules.pro` y
  `source-api/consumer-proguard.pro` para conservar `getCode()` y el constructor que usan las
  extensiones.
- Paginacion manga/anime: `load` captura `Throwable` (repropagando `CancellationException`) para que
  un `Error` de una extension rota se muestre como error de la lista en vez de tumbar la app.
- Crash: `CrashScreen` elimina el scroll anidado y usa `fillMaxWidth`; la pantalla de crash vuelve a
  mostrarse y se puede compartir el registro.
- Visor de registros: la accion de borrar registro pasa de menu oculto a boton visible en la barra
  superior (con confirmacion).
- Compartir registro de fallos: `FileLogcatLogger.copyForSharing` usa `copyRecent`, que solo
  incluye entradas de las ultimas 24 h y como maximo 2 MB, conservando entradas completas (cabecera
  y stack trace juntos). El registro guardado se puede borrar desde la propia pantalla de crash y
  desde un acceso directo junto a "Compartir los registros de fallos" en Ajustes avanzados.
- Test nuevo: `FileLogcatLoggerTest` cubre el filtro por antiguedad y el recorte por tamano.
- App 0.4.36 / 221.

## 0.4.35 - mpv sigue activo tras fallos y cierre de AniSkip

Causa raiz encontrada en el log real de 0.4.34: la libreria mpv-android-lib crea el motor con
`idle=once`, asi que tras el primer archivo que termina o falla el bucle de reproduccion de mpv se
apaga; los `loadfile` siguientes (calidades, failover, episodio siguiente) se aceptan pero nunca se
reproducen y todo acaba en el error de 30 s. Ademas, la extension devolvia `/embed/novideo.mp4`
como marcador de YourUpload en episodios sin video y el hoster VOE siguiente nunca llegaba a abrir.
- mpv: `AniyomiMPVView` sobrescribe `idle=yes` tras crear la instancia para mantener vivo el motor
  durante toda la sesion (cambios de calidad, failover, autoplay). `handOffToMpv` envia el comando
  nativo bajo un lock propio sin mantener `playbackHandoffLock` durante la llamada a `MPV.command`,
  conservando el orden FIFO sin bloquear los eventos de la UI.
- Enlaces invalidos: `HosterLoader.normalizePlayableVideoUrl` rechaza URLs vacias, `null`, relativas
  o marcadores `/embed/novideo.mp4` antes de entregarlas a mpv; el failover pasa a la siguiente
  calidad al instante en lugar de esperar al error del reproductor.
- AniSkip: `AniSkipApi.getResultWithLength` conserva la duracion de subida del grupo elegido y el
  reproductor la usa como duracion de capitulos cuando ni mpv ni el episodio informan duracion, de
  modo que el salto de final cierra/avanza en vez de quedarse colgado; el boton de omitir final se
  oculta al saltar al final y el planner no lo vuelve a mostrar sobre el ultimo fotograma.
- Auditoria: la duracion de subida de AniSkip solo se usa si mpv y el episodio no dieron duracion,
  y se toma del grupo de ending (no mezcla aperturas de otro corte); el ending cerrado al final
  oculta el boton durante seeks lentos o muestras viejas hasta un seek manual; `handOffToMpv`
  siempre envia el `loadfile` tras encolarlo (nunca deja un id sin comando).
- Tests nuevos: URLs de relleno/relativas y esquemas locales en `HosterLoaderTest`, duracion de
  subida de AniSkip en `AniSkipApiTest` y final/seek lento en `ChapterSkipPlannerTest`.
- App 0.4.35 / 220.

## 0.4.34 - Errores falsos en HLS y fuentes alternativas

Investigado con 3 agentes el reporte de calidades HLS marcadas como fallidas aunque la extension
funciona y fuentes alternativas fallidas mientras reproducian:
- Fin anticipado falso en HLS: `onPlaybackRestart` recibia solo `duration.value` (null en HLS sin
  duracion) mientras `onPosition` usaba `effectiveDurationSeconds`; cualquier salto de reanudacion o
  AniSkip >30 s se tomaba como salto al ultimo frame, `jumpedFrom` envenenaba el resto del video y
  el EOF normal llamaba a `onPlaybackError` -> calidad ERROR y fallback. Ahora ambos usan la
  duracion efectiva, sin duracion conocida no se inventa salto al ultimo frame, un falso salto se
  limpia si la reproduccion continua desde su aterrizaje, y un seek explicito al final (ending)
  marca `seekingToEnd` para que el EOF posterior no sea error. Con duracion solo de metadatos se
  exige una diferencia >50% antes de declarar fin anticipado.
- Fuentes alternativas: `endFile` solo considera broken stream si el playback actual no avanzo
  (`hasPlaybackProgressed`), no por `loading` con pistas pendientes; `onFallbackPlaybackFailed`
  conserva la identidad fallback durante la busqueda y no se dispara por EOF normal.
- Calidades/failover: `withUntriedFailed` preserva READY (solo marca QUEUE); los errores de formato
  o enlaces caducados refrescan el hoster (incluido `NO_HOSTER_LIST`) en vez de saltar el refresco;
  el refresco usa siempre la lista fresca sin enlaces resueltos viejos; `mergeRefreshedState`
  resetea a QUEUE los fallos previos en auto-failover y conserva otros ERROR solo en retry manual;
  un set `attemptedVideosInFailover` evita repetir calidades en la misma cadena sin envenenar el
  estado visible; si el refresco falla se permite reintentar en otra calidad.
- Cache y errores: se elimino el cache de enlaces resueltos que mutaba la lista cruda y podia
  persistir/reutilizar URLs firmadas caducadas; al restaurar snapshots se descartan listas con
  videos `initialized=true`. `PlayerObserver` ya no concatena el ultimo log HTTP global a cualquier
  `END_FILE` (evitaba falsos 429 de otro archivo). `getResolvedVideo` reintenta una vez fallos
  transitorios de resolucion.
- FIFO/mpv: `START_FILE` vuelve a usar `currentPlaybackId` si el FIFO esta vacio, `handOffToMpv`
  agrega y envia el loadfile bajo el mismo lock, `FILE_LOADED` resincroniza al ultimo playback si
  mpv coalescio dos loadfiles, y al volver del fondo se recupera un `FILE_LOADED` perdido.
- AniSkip: `onSeekFinished` ya no pone `lastPosition=-Infinity` (no relanza seeks por time-pos
  redondeado), recibe la posicion real del restart y sube el abandono de seek lento a 6 s/12 s.
- Auditoria previa a publicar: no se limpian `attemptedVideosInFailover`/`refreshedHostersInFailover`
  en `PLAYBACK_RESTART` (evita que el ciclo A->B->A vuelva tras arrancar una calidad); se limpia la
  cadena al cargar hosters, cambiar episodio o elegir calidad manualmente. El resync de
  `FILE_LOADED` comprueba la ruta real de mpv contra la del playback actual y `START_FILE` solo usa
  `currentPlaybackId` si ese playback ya fue entregado a mpv; `onPlayerResumed` pasa la posicion real
  de mpv al planner.
- App 0.4.34 / 219. Tests nuevos/actualizados de `PlaybackEarlyEndDetector`, failover sin ciclo
  con exclusion de intentados, refresco fresco, preservacion de READY, cache y planner.

## 0.4.33 - Fin del bucle de calidades, fallback real y cierre de AniSkip

Regresion de 0.4.32 investigada con 3 agentes (ciclo de failover, fuente alternativa y AniSkip):
- Ciclo de calidades: `mergeRefreshedState` y `orderedStates` de `refreshHosterForRetry` reseteaban a
  `QUEUE` las calidades que ya estaban `ERROR`, asi que el failover hacia ping-pong y nunca agotaba
  el hoster ni llegaba al fallback. Ahora `ERROR` es pegajoso durante la cadena, solo el retry
  manual baja a `QUEUE` la calidad clicada, el estado aplicado sale directamente de
  `mergeRefreshedState` y se refresca como maximo una vez por hoster; 429/formato no soportado
  salta el hoster compartido (marcando todas sus calidades) sin tocar el contenedor sin hoster-list.
- Fuente alternativa: `resetState` ponia `_currentVideo=null` y `loadVideo` lanzaba excepcion al
  fallar la resolucion antes de que `runHosterVideoLinks` decidiera el fallback. Ahora devuelve
  false, se agota el failover y se ejecuta `tryPlayFromFallbackSource`. Se guarda el anime/episodio
  real del `EpisodeSourceFallback.Result` y se usa para cargar/refrescar hosters, cache de video,
  invalidacion y ultima calidad. Si el refresco falla se invalida la lista resuelta del hoster.
- Cache: `rememberResolvedVideo` deja la entrada solo en memoria (`persisted=false`); los enlaces
  firmados resueltos no se escriben en disco, mientras la lista cruda sin resolver si se persiste
  al refrescar (manteniendo el orden de la extension).
- Handoff mpv: `START_FILE` se procesa aunque la actividad este pausada (`isExiting`), consume el
  FIFO sin fallback a un id nuevo si la cola esta vacia, y el FIFO no se desincroniza al salir.
- AniSkip apertura/final: `ChapterUtils.mergeChapters` se reescribio para unir intervalos tipados
  solapados por familia entre capas (mantiene la cola larga del ending/apertura), descarta `Other`
  interiores de la misma capa y fuera de tramos tipados, e infiere tipo por nombre (Opening/Ending/
  Recap, espanol/ingles). `AniSkipApi` baja la tolerancia de agrupacion a 2 s, desempata longitud
  desconocida por el corte mas largo, y extiende el final del ED hasta la duracion real si el ED
  terminaba en el `episodeLength` de su subida (hasta +30 s).
- Saltos: `ChapterSkipPlanner` marca el seek en vuelo (`onSeekStarted/onSeekFinished` desde
  `seekToInternal`/`PLAYBACK_RESTART`) y no gasta reintentos ni relanza seeks mientras el seek
  exacto tarda; al agotar intentos muestra boton sin marcar el capitulo como hecho; `END_TOLERANCE`
  sube a 2 s; `applyAniSkipTimestamps` fusiona+resetea+evalua con `pos.value`; `fileLoaded` tolera
  fallos de `setupDownloadSegments` y fija `chaptersReadyPlaybackId` antes de pistas.
- Cierre del ending: el `EndOfEpisode` sin autoplay y `playNextEpisodeAfterEnding` usan la mayor
  duracion conocida (`playbackEndSeconds`) para no dejar cola ni marcar visto con duracion 0.
- Auditoria posterior (4 majors): la seleccion final de `runHosterVideoLinks` ya no descarta el
  `Boolean` de `loadVideoSelection`: itera candidatos hasta cargar uno y recien entonces decide
  fallback o error (limpiando `isLoadingEpisode`). `seekInFlight` se libera si el seek no emite
  `PLAYBACK_RESTART` (timeout de 10 s, avance de posicion vieja >= 2.5 s o reanudacion de la
  actividad) y reintenta; `resetState` limpia la sesion de fallback y un token de generacion invalida
  busquedas de fallback en vuelo al cambiar de episodio/carrusel. `ChapterUtils` une intervalos
  solapados por familia de forma independiente y resuelve solapes entre apertura y final recortando
  el intervalo posterior, sin sombras ni shims dentro de otro tramo tipado.
- Segunda reauditoria: `loadHosters` actualiza `_currentSource` y `resetState` restaura la fuente
  primaria del anime, asi el episodio siguiente tras un fallback no conserva la fuente alternativa.
  `onFallbackPlaybackFailed` ya no retorna con la cola vacia: muestra `no_available_videos` y limpia
  `isLoadingEpisode` cuando se agotan los candidatos. El token de sesion y el commit del fallback se
  protegen con `fallbackLock` (sin mantenerlo durante `tryOne`) para que un reset no pueda ser
  sobrescrito por una busqueda vieja.
- Tests nuevos: solapamientos de capas/ending, `Other` interior/nombrado, agrupacion real de
  AniSkip y extension ED, seek lento en planner, failover que termina sin repetir, ERROR pegajoso y
  retry manual, snapshot sin enlaces resueltos.
- App 0.4.33 / 218.

## 0.4.32 - Recuperacion de calidades, cache y AniSkip HLS

Auditoria con 3 agentes de exploracion (cascada de fallos, cache y AniSkip/HLS):
- Cascada de fallos: `onPlaybackError` invalidaba la lista cacheada del hoster pero el auto-cambio
  seguia usando el `HosterState` viejo (URLs caducadas), y `withUntriedFailed` marcaba `READY`
  como `ERROR`. Ahora solo se marca la calidad fallida, se refresca el hoster afectado
  (`refreshHosterForRetry`, con `EpisodeLoader.getHosters`+`loadHosterVideos(force=true)` para
  `NO_HOSTER_LIST`) y `HosterLoader.mergeRefreshedState` conserva las calidades `READY` con su
  enlace resuelto. `retryFailedVideo` ya no invalida todo el episodio; solo refresca su hoster.
- Errores tardios: `PlayerActivity` registra el `playbackId` desde `MPV_EVENT_START_FILE` y
  `PlayerObserver.efEvent` se procesa en la cola UI; errores/EOF del archivo anterior ya no matan
  al candidato nuevo. `loadVideo` actualiza el `HosterState` mas reciente (sin pisar ERROR/LOAD_VIDEO
  concurrentes), las selecciones de `runHosterVideoLinks` pasan por `videoSelectionMutex`, y
  `resetState` limpia `_currentVideo`/seleccion pendiente.
- Ultima calidad recordada: `lastVideoChoice`, `LastPlayedVideoStore` y el enlace resuelto en
  `HosterCache` se guardan solo tras `PLAYBACK_RESTART` (no al resolver una calidad que luego
  falla; un enlace muerto no queda cacheado). `loadEpisode` prefiere el video recordado del
  episodio y usa el del episodio anterior como respaldo.
- Auditoria: el handoff a mpv encola los `playbackId` en FIFO y `START_FILE` consume el id
  correspondiente (un evento viejo ya no se atribuye a la calidad nueva); 429/formato no soportado
  sigue saltando las calidades `QUEUE` del mismo hoster preservando las `READY`; un seek manual
  cancela el auto-salto pendiente; la generacion de peticiones AniSkip evita respuestas viejas; el
  cache refrescado conserva el orden crudo de la extension; SeekBar sin duracion estima escala o
  no dibuja segmentos fuera de rango.
- Cache: `HosterCache.rememberResolvedVideo` guarda el enlace resuelto de cada calidad; al refrescar
  se fusiona y persiste la lista con los `READY` conservados. `VideoCacheProxy.checkedInfo` solo
  borra bytes con evidencia confirmada (longitud positiva distinta o primeros bytes distintos);
  403/429/errores de red/longitud desconocida conservan la cache. `videoCacheKey` usa indices/
  titulos de respaldo si la seleccion esta vacia.
- Duracion: `Episode.total_seconds` esta en milisegundos; se crea `episodeDurationSecondsFromMillis`
  y se usa en AniSkip, `effectiveDurationSeconds`, `onEndOfFile`, EOF/auto-avance y SeekBar. Antes
  HLS sin duracion consultaba AniSkip con ~1.440.000 s y un EOF normal se marcaba como fin prematuro.
- AniSkip/HLS: la peticion se marca hecha solo tras fusionar timestamps, reintenta una vez si falla y
  se permite refinar con la duracion real; las capas de capitulos se serializan (`@Synchronized`).
  `AniSkipApi` agrupa por longitud por separado para apertura y final.
- Saltos: `ChapterSkipPlanner` mantiene el salto pendiente hasta superar el fin del capitulo, ignora
  muestras transitorias/retrocesos durante el seek, reintenta con limite y no lo mata al instante.
  `seekTo` usa `absolute+exact` cuando es preciso. `ChapterUtils` elimina capitulos interiores al
  tramo tipado. El SeekBar usa la duracion efectiva, muestra capitulos con duracion 0 y ya no
  duplica segmentos.
- Novelas JS: `require('@libs/pluginError')` devolvia `{}` (default desconocido), asi que plugins
  oficiales que llaman `checkResponse/createPluginError` fallaban con `TypeError: not a function`.
  Se implementa el modulo `@libs/pluginError` (PluginError, createPluginError, httpError,
  checkResponse, isChallengeHtml, assertNoChallenge, isPluginError), se anaden constantes a
  `@/types/constants`, el default desconocido devuelve `undefined` (activa fallbacks del bundle) y
  `htmlparser2.Parser` tiene `pause/resume` no-op para plugins que leen capitulos con streaming.
  JS del runtime validado con Node (`node --check` + require real).
- Tests: `PlaybackDurationTest`, `VideoCacheProxyCheckedInfoTest`, `HosterLoaderTest`/`HosterCacheTest`
  (merge refrescado, cache resuelta), planner/capitulos AniSkip.
- App 0.4.32 / 217.

## 0.4.31 - Saltos automaticos fiables con AniSkip

- El salto automatico usaba `seekToWithText`, que respeta `playerSmoothSeek` (por defecto
  `absolute+keyframes`): al saltar al final de la apertura mpv podia caer en un keyframe anterior
  y seguir dentro del capitulo; `ChapterSkipPlanner` ya lo habia marcado como hecho y no volvia a
  intentarlo. Ahora los saltos de capitulo usan busqueda precisa (`precise = true`).
- `ChapterSkipPlanner` mantiene un salto automatico pendiente hasta que la posicion sale del
  capitulo; si el seek se ignoro o quedo corto, lo reintenta en la siguiente actualizacion. Al
  salir del capitulo se marca como hecho; volver atras sigue mostrando solo el boton.
- `ChapterUtils.mergeChapters` elimina capitulos de otra capa (mpv, fuente previa) que caian
  dentro de un tramo tipado (AniSkip/fuente); antes uno sin tipo lo tapaba, el planner veia
  `Other` y no saltaba.
- La duracion para planificar usa `duration.value`, luego la duracion de AniSkip/capitulos o
  `total_seconds` del episodio, para que tambien funcionen finales en calidades sin duracion.
- `AniSkipApi` agrupa por longitud de episodio por separado para aperturas y finales: la API puede
  devolver la apertura de un corte y el final de otro y antes se elegia un unico grupo.
- Tests nuevos: reintento de AutoSkip mientras sigue dentro del capitulo y capitulos sin tipo
  dentro de AniSkip; update de `ChapterSkipPlannerTest` y `ChapterUtilsTest`.
- App 0.4.31 / 216.

## 0.4.30 - Reproduccion continua, misma calidad y AniSkip

- Auto-siguiente: `setupTracks` solo llamaba `onFinishLoadingTracks` directo si no habia pistas
  externas; con audio/subtitulos externos dependia del evento `track-list`, que podia llegar antes
  de poner `isLoadingTracks=false` o perderse al cambiar de episodio. Entonces `isLoadingEpisode`
  quedaba en true: mpv seguia pausado, saltaba el watchdog de 30 s, se marcaba la calidad ERROR y
  el cambio automatico fallaba todas las calidades. Ahora `setupTracks(playbackId)` llama
  `loadTracks()` explicitamente al terminar de agregar pistas y repite a los 500 ms si el archivo
  sigue siendo el actual. `setVideo`/`changeEpisode` cancelan antes los trabajos del archivo
  anterior.
- Misma calidad: se guarda en `lastVideoChoice` el ultimo servidor/calidad cargado con exito y
  `loadEpisode` lo hereda en el siguiente episodio (con el guardado por episodio como respaldo y
  coincidencia de titulo sin distinguir mayusculas).
- AniSkip: si la calidad no informa duracion, se consulta igual con la duracion del episodio o 0;
  `AniSkipApi` agrupa por longitud tambien con 0 y, cuando mpv informa la duracion real, se
  refresca una vez. La espera de 15 s al inicio se elimina.
- Saltos: el capitulo se marca listo en `onChaptersReady` al instalar las capas del archivo nuevo,
  sin esperar a que terminen de cargar las pistas externas (`chapterSkippingReady`). `seekTo`
  limita el destino a la duracion en vez de ignorar el salto si se pasa por un segundo.
- Watchdog: `PlaybackStallDetector` tambien desactiva el aviso si la posicion avanza desde la
  primera muestra aunque un `playback-restart` viejo haya dejado una posicion alta; test nuevo en
  `PlaybackStallDetectorTest`.
- App 0.4.30 / 215.

## 0.4.29 - Consulta SAF directa para carpetas

- 0.4.28 no basto en dispositivos reales: seguian clonandose todas las carpetas de la raiz
  (`local`, `localanime`, `localnovel`, `mpv-config`, `standalone`, `autobackup`, `downloads`).
  `UniFile.listFiles()` devuelve un arreglo vacio cuando la consulta del proveedor falla, asi que
  `ensureDirectory` creia que no existia nada y volvia a crear; la limpieza tampoco veia los hijos.
- `StorageManager` consulta ahora los hijos SAF directamente con `ContentResolver` +
  `DocumentsContract.buildChildDocumentsUriUsingTree` (columnas `document_id`, `_display_name`,
  `mime_type`, con reintento sin proyeccion). Si la consulta falla devuelve `null` y no se crea
  nada; si funciona, reutiliza la carpeta existente por nombre.
- Si el proveedor renombra la carpeta nueva a `nombre (1)`: se busca la original, se borra la
  copia; si no aparece, se intenta `renameDocument` al nombre exacto y, si falla, se elimina la
  copia. Nunca se devuelve ni se deja una copia numerada nueva. Para `file://` se usan `File`
  directos (`isDirectory`/`mkdir`).
- La limpieza (raiz por nombres administrados y recorrido en segundo plano hasta 5 niveles) usa
  la misma consulta directa, por lo que ahora si ve y borra las copias vacias existentes.
- Todos los llamadores de `ensureDirectory` pasan `context` (descargadores, proveedores de
  descargas, importador local, editor de mpv).
- App 0.4.29 / 214.

## 0.4.28 - Carpetas duplicadas vacias en el telefono

- Causa: en proveedores SAF con ids opacos u ocultos, `findFile()`/`listFiles()` no ven la carpeta
  existente y `createDirectory()` devuelve una copia numerada (`downloads (1)`, `titulo (2)`...).
  Los descargadores llamaban `createDirectory()` directo para carpetas temporales y de episodio,
  `ensureDirectory` devolvia la copia numerada cuando no encontraba la original, y la limpieza solo
  miraba el nivel raiz, asi que en el telefono las copias se acumulaban y no se borraban.
- `ensureDirectory` prueba `listFiles()` y luego `findFile()` antes de crear; si el proveedor
  devuelve una copia numerada, busca la carpeta original (relistando) y borra la copia; nunca
  devuelve ni conserva una copia numerada nueva.
- Descargadores de anime y manga usan `ensureDirectory` para las carpetas `.tmp` y de episodio en
  lugar de `createDirectory()`.
- Limpieza: ademas de la raiz, un recorrido en segundo plano (hasta 5 niveles, saltando carpetas
  con archivos reales) borra copias numeradas vacias cuyo hermano original existe, incluyendo
  `.nomedia` y `.nomedia (N)` como unicos archivos. Test `StorageManagerTest` para la base del
  nombre numerado.
- App 0.4.28 / 213.

## 0.4.27 - Reintentar calidad fallida y aviso de cambio

- Reproductor: al fallar una calidad en una fuente sin lista de servidores, el aviso de cambio
  automatico muestra el titulo de la siguiente calidad/servidor en vez del nombre interno
  `no_hoster_list`. Helper `HosterLoader.switchTargetName` con test JVM.
- Reproductor: tocar una calidad marcada como fallida ya no se ignora; se invalidan los enlaces
  del episodio, se vuelven a extraer y se reproduce la misma calidad con enlaces nuevos. Si la
  extraccion falla se avisa con un toast. La seleccion manual cancela el cambio automatico en
  curso y comparte el mutex para no competir con el; si se cancela una resolucion se restaura el
  estado de la lista.
- Reproductor: el boton de recargar servidores invalida el episodio completo (incluida la lista
  con videos embebidos de fuentes sin servidores) para obtener enlaces frescos.
- App 0.4.27 / 212.

## 0.4.26 - Crash reports, PullRefresh y busqueda de subtitulos

- Crash: `GlobalExceptionHandler` guarda el informe completo en `files/last_crash.txt` (evita el
  limite de Intent) con hora, proceso, hilo, actividad actual, ultima pantalla y stack trace
  completo; `CrashActivity`/`CrashScreen` muestran esos detalles y `CrashLogUtil` los adjunta sin
  anadir frames falsos del deserializador. Se quita la mencion a Discord de la pantalla de error.
- PullRefresh: se reemplaza el modificador de Material3 (fallaba en `animateToThreshold` al
  desmontarse el nodo) por un nested scroll propio estable en todas las pantallas.
- Subtitulos: al abrir el dialogo se usa primero la busqueda clasica por titulo+episodio;
  al buscar desde el campo de titulo se intenta la busqueda con relevancia y, si queda vacia,
  se vuelve a la clasica para no quedarse sin resultados.
- App 0.4.26 / 211.

## 0.4.25 - Textos de novedades limpios

- Se quita de las novedades de la app cualquier mencion a la correccion del modulo URL y a
  servicios externos; 0.4.24 solo conserva la entrada de subtitulos automaticos.
- App 0.4.25 / 210.

## 0.4.24 - Subtitulos automaticos por descargas

- Subtitulos: la descarga automatica vuelve a usar `searchByDownloads` con la consulta simple
  (titulo del anime, episodio visible y `season=null`) y elige el resultado con mas descargas,
  como antes de 0.4.22. El dialogo manual conserva la busqueda mejorada y el campo de titulo.
- URL Module 14.8.1 (1408001): se corrige la apertura de enlaces de video compartidos para que
  no caigan en la portada como foto (cambio publicado en el modulo, no listado en la app).
- App 0.4.24 / 209.

## 0.4.23 - Titulo exacto por delante de secuelas

- Subtitulos: en busquedas de una sola palabra (`Naruto`), la coincidencia exacta de
  `feature_details.parent_title` recibe una bonificacion mayor que un titulo que solo contiene la
  palabra; la serie exacta queda por delante de `Naruto Shippuden` y `Boruto`. Verificado en
  emulador con 0.4.22 (dialogo editable, resultados con SxxExx y seleccion sin crash). Test nuevo
  en `OpenSubtitlesSearchTest`.
- App 0.4.23 / 208.

## 0.4.22 - Busqueda de subtitulos OpenSubtitles

- Subtitulos: `OpenSubtitlesSearch` limpia titulos con temporada (`2nd Season`, `Season 4`),
  prueba el titulo completo y luego el prefijo antes de `:`, extrae temporada/episodio del
  release o de `feature_details`, descarta resultados de otras series y ordena por coincidencia,
  temporada, episodio, idioma del dispositivo y descargas.
- El proveedor pide 100 resultados por pagina, reintenta sin filtro de temporada si hace falta y
  evita llamadas extra cuando ya hay coincidencias suficientes. La busqueda manual y la descarga
  automatica usan la temporada y el episodio reales del anime/episodio.
- Dialogo: el titulo es editable y se puede relanzar la busqueda; cada resultado muestra
  temporada/episodio cuando esta disponible. Tests: `OpenSubtitlesSearchTest` y URL canonica en
  `SubtitleProviderTest`.
- App 0.4.22 / 207.

## 0.4.21 - Aviso de actualizacion, descarga de compartidos y subtitulos OpenSubtitles

- Actualizaciones: `MainActivity` comprueba siempre al abrir la app (`forceCheck = true`, sin
  notificacion duplicada) y muestra un dialogo con la version, las notas del release y los
  botones "Actualizar ahora" / "Mas tarde". "Mas tarde" silencia esa version durante 24 horas.
- Videos compartidos: `ExternalDownloadPolicy` decide si un episodio externo necesita URL Module.
  Los archivos locales compartidos (`file://`) se copian directamente a Descargas y los enlaces
  directos siguen la descarga normal; solo las paginas web resueltas usan el modulo.
  Tests: `ExternalDownloadPolicyTest`.
- Subtitulos: corregida la regex MicroDVD que fallaba al inicializar `SubtitleProviderKt` en
  Android al añadir un subtitulo descargado; las busquedas usan URL canonica y las consultas
  demasiado cortas devuelven lista vacia. Tests: `SubtitleProviderTest`.
- App 0.4.21 / 206.

## 0.4.20 - Origen de repositorio ocultable y deteccion automatica de webtoons

- Repositorios: ocultar un repositorio ya no elimina sus extensiones disponibles de la lista.
  Ahora solo se oculta la etiqueta de origen (nombre del repositorio) bajo cada extension en
  Anime, Manga y Novelas; las extensiones siguen visibles e instalables. `hiddenExtensionRepos`
  se combina en las pantallas de extensiones y `ExtensionRepoOrigin` centraliza la comprobacion
  normalizada. Test: `ExtensionRepoOriginTest`.
- Lector: nueva opcion global "Detectar webtoons automaticamente" en Ajustes > Lector. Detecta
  series por generos (webtoon/manhwa/manhua/long strip...), por nombre de fuente o midiendo las
  primeras paginas listas; las abre en tira vertical continua sin huecos y guarda el veredicto
  en `viewerFlags` para no repetirlo. Un modo de lectura elegido en la serie o categoria siempre
  prevalece; las novelas quedan excluidas. Tests: `WebtoonDetectionTest`.
- App 0.4.20 / 205.

## 0.4.19 - Inicio que carga al deslizar, Novelas, Populares/Recientes por extension y apps generadas limpias

- Inicio/Paginacion: se anade un centinela al final de la lista que dispara la carga de la
  siguiente tanda de filas al acercarse al final, ademas del flujo de scroll existente. Las
  tareas pendientes que fallan o expiran se reintentan una vez sin obligar a refrescar, y una
  paginacion fallida deja de bloquear la fila/siguiente seccion.
- Pestanas de Inicio: nueva pestana Novelas entre Anime y Manga; Manga excluye novelas y Novelas
  incluye fuentes de novelas y formatos WEBNOVEL/LIGHT_NOVEL. Populares y Recientes muestran una
  fila horizontal por cada extension activa (populares y ultimos lanzamientos respectivamente),
  con las filas globales como respaldo mientras cargan; se amplian las filas latest por tipo.
- Apps independientes: el registro de APKs generados se limpia al abrir/volver a la pestana,
  descartando entradas cuyo APK ya no existe y colapsando versiones antiguas duplicadas por
  extension/fuente para conservar solo la mas reciente. Al regenerar/actualizar tambien se
  reemplazan las entradas antiguas de la misma fuente. Tests: `StandaloneAppsRegistryTest` y
  `HomeFeedFormatTest`.
- App 0.4.19 / 204.

## 0.4.18 - Categorias activas, Peliculas/Series por extension y extensiones confiables en Migrar

- Inicio: las categorias activas se leen directamente de ajustes al iniciar el refresco (sin
  esperar al descubrimiento de filtros), se respetan solo las habilitadas y su orden guardado.
  Las filas iniciales de categoria se cargan de inmediato con reintentos por fuente y tiempo de
  espera alineado con la pagina.
- Filtros y formatos: se consultan todos los origenes instalados, priorizando los de nombre o hook
  de peliculas/series, y las filas de formato se encolan en cuanto llega cada respuesta. Las
  tareas de categoria/formato se agotan automaticamente sin esperar a que el usuario desplace, con
  proteccion atomica de lotes y claves en vuelo para no duplicar ni atascar la cola. Las filas de
  formato forzado ya no heredan el formato del nombre de la extension.
- Extensiones: se reparan las huellas de firma vacias o `NOFINGERPRINT` desde el indice del
  repositorio (incluidos repositorios de novelas) al arrancar o al buscar extensiones, y se
  recargan las instaladas para que Migrar deje de mostrarlas como no instaladas. Se evitan
  conflictos de huella duplicada al actualizar repositorios.
- Tests: casos de nombres de fuente (NetMovie, Cinejoy, Dramanice, MyAsianTV) y de que el genero
  Drama no convierta anime normal en serie.
- App 0.4.18 / 203.

## 0.4.17 - Inicio mas rapido con anime, manga y novelas; Peliculas/Series y extensiones estables

- Inicio: la primera pintura carga en paralelo una tira popular del primer origen de anime,
  manga y novela, y el plan inicial mezcla populares y recientes de los siguientes origenes.
  El descubrimiento de filtros corre en segundo plano con limite de fuentes y tiempo de espera,
  y las filas de categorias y formatos se encolan por prioridad. Las sugerencias de AniList se
  piden en paralelo y se muestran al instante; la resolucion contra la extension ocurre al tocar.
- Paginacion: la cola de filas pendientes se vacia por lotes pequenos al llegar al final, con
  reintento automatico si un lote no devuelve filas, y las paginas siguientes se piden por fila.
  El carrusel de hero conserva una alternativa con las filas cargadas si AniList falla.
- Categorias y formatos: los nombres en espanol e ingles se normalizan sin acentos ni
  mayusculas (Accion/Action, Ciencia ficcion/Science Fiction, Peliculas/Movies, Series/TV...).
  Las filas de Peliculas y Series usan el filtro de la extension con el formato forzado o se
  derivan del formato detectado (hook de la extension o generos), y las tarjetas de AniList
  llenan las pestanas de Peliculas y Series.
- Extensiones: se guarda el repositorio de origen por paquete instalado y las comprobaciones de
  disponibilidad ya no lo pisan; solo cambia tras una instalacion/actualizacion real. La
  confianza se guarda por paquete y huella de firma normalizada, manteniendo validas las
  entradas antiguas que estaban ligadas a una version concreta.
- Tests: `AppChangelogTest` usa el `versionCode` actual para comprobar solo el tramo instalado.
- App 0.4.17 / 202.

## 0.4.14 - Cancelar y reintentar actualizaciones de extensiones sin quedarse atascado

- Instalador de extensiones (anime, manga y novelas): cada descarga tiene ahora una sesion con
  id propio y todas las transiciones del estado se hacen bajo lock. Cancelar marca el flujo como
  terminal (`Idle`) y el colector de la pantalla se limpia al instante; al reintentar o
  reinstalar, la limpieza de la sesion antigua ya no puede borrar la nueva porque solo toca su
  propio id. Los errores de descarga ya no pisan un estado cancelado.
- Cola de instalacion: cancelar un id que aun se esta descargando ya no cancela por error la
  instalacion activa de otra extension; se puede cancelar de verdad una entrada activa
  (PackageInstaller abandona la sesion, Shizuku cancela el trabajo y la actividad legada termina
  su entrada) y la cola avanza a la siguiente sin quedarse bloqueada. Las respuestas tardias de
  una sesion abandonada se ignoran y el servicio marca las entradas pendientes como `Idle` si se
  destruye.
- "Actualizar todas": se instala de una en una y se ignoran paquetes ya no pendientes o en
  curso; la pantalla usa un token por descarga para que un colector antiguo no borre el estado
  nuevo. Mismo comportamiento en anime, manga y novelas.
- App 0.4.14 / 199.

## 0.4.13 - Normalizacion de errores de reproduccion por URL y URL Module como extension normal

- Errores de URL: el modulo devuelve codigos estables (`extension_update`, `unsupported_url`,
  `error`) y mensajes cortos en lugar del texto crudo de yt-dlp; la app los traduce a
  «Se necesita actualizar la extension», «URL sin soporte» o el error generico. Los mensajes
  antiguos del extractor (version desactualizada, cookies, login, formato no disponible) se
  clasifican igual en la app para no mostrar detalles internos.
- URL Module: se elimina la pantalla propia y la actividad de lanzador; queda como una
  extension de anime normal con solo el servicio enlazado. Ajustes abre Extensiones para
  actualizarla. Se retira el puente legado YTDLnis y las menciones en docs/README.
- Limpieza de textos: se quitan referencias de sitios en documentacion y changelog antiguo;
  el README del modulo ya no lo presenta como app ni lista funciones ajenas a ExtYomi.
- Version del modulo: 14.8.0 (1408000). Tests: `ResolverErrorTest`.
- App 0.4.13 / 198.

## 0.4.12 - Series personalizadas estables en copias/sync y plegadas al buscar

- Series personalizadas: las pertenencias se guardaban como `<idLocal>:<serie>`, por lo que al
  restaurar una copia o sincronizar con otro dispositivo el mismo id numerico podia pertenecer a
  otro anime/manga/novela. Ahora se guardan con la identidad estable `(source, url)` (`v2:`);
  los datos antiguos con id local se migran una vez contra la biblioteca actual y se siguen
  resolviendo mientras tanto.
- Copias de seguridad: al exportar se normalizan los grupos a la identidad estable; al restaurar
  una copia antigua se traducen los ids usando los ids de las entradas del propio backup (anime y
  manga; los grupos de manga sin id en copias muy antiguas se descartan en vez de asignarse mal).
  Tambien se incluye el id local en `BackupManga` para copias nuevas.
- Sync entre dispositivos: los conjuntos de grupos usan la identidad estable; un evento remoto
  antiguo con ids locales se ignora (o se queda solo con sus entradas estables) para no pisar los
  grupos correctos.
- Busqueda en biblioteca: anime, manga y novelas mantienen plegadas las carpetas de serie cuando
  la busqueda coincide con un miembro o con el nombre de la carpeta, y `matches` tambien busca por
  nombre de serie. Tests: `SeriesGroupingTest`, `LibraryFolderSearchTest`,
  `DeviceSyncSettingsTest` y casos nuevos en `PreferenceRestorerTest`.
- App 0.4.12 / 197.

## 0.4.11 - Conservar el cambio mas reciente entre dispositivos y formato de subtitulos

- Sync de conflictos: el aplicador comparaba cada evento remoto solo contra el ultimo evento
  remoto aplicado (`applied`/`applied-revisions`), no contra los cambios locales. Al hacer las
  marcas de capitulos autoritativas, dos ediciones casi simultaneas se pisaban en ambos sentidos
  (el dispositivo con el cambio mas reciente lo perdia y cada lado terminaba con el estado del
  otro). Ahora `recordLocalChanges` registra la generacion ganadora local (revision, timestamp y
  autor en `applied-authors.json`) para entradas, tombstones y filtros; el aplicador acepta un
  evento remoto solo si su orden total (revision, updatedAt, autor) supera el ultimo watermark
  local o remoto. Un empate exacto se resuelve por autor de forma determinista.
- Revision Lamport: los escaneos sin cambios ya no incrementan ni persisten `revision` (se
  descarta el estado pendiente en `DeviceSyncSnapshotBuilder`), por lo que el contador vuelve a
  reflejar eventos reales. `drainInbox` espera (acotado) a que termine un escaneo local pendiente
  antes de aplicar eventos remotos, cerrando la ventana de 350 ms en la que una edicion local
  podia sobrescribirse antes de registrar su watermark. Los filtros locales usan un timestamp
  monotono mayor que el ultimo aplicado.
- Backup de estado: incluye `appliedAuthors` para conservar los desempates al restaurar.
- Subtitulos: OpenSubtitles derivaba la extension del ultimo punto del nombre de lanzamiento
  (`...x264-Ioroid` -> `264-ioroid`), guardando el archivo con una extension invalida para mpv.
  Ahora se limita a extensiones conocidas y `attachRemoteSubtitle` detecta el formato real por
  contenido (SRT/ASS/VTT/SUB, con BOM UTF-8/UTF-16) antes de escribir el archivo.
- App 0.4.11 / 196.

## 0.4.10 - Sincronizar desmarcar visto/leido y borrado de historial

- Sync de capitulos: el aplicador ahora trata la generacion mas nueva como autoritativa para
  `seen`/`read`, `bookmark`, `fillermark`, posicion, contador e historial (`readAt`). Antes hacia
  union OR/max y solo hacia upsert de historial, por lo que desmarcar visto/leido, quitar
  bookmark/relleno, reiniciar progreso y borrar historial nunca llegaban al otro dispositivo.
  `readAt = 0` reinicia la fila de historial remota y un timestamp positivo no retrocede una
  lectura mas reciente; tambien se sincronizan `name`, `dateUpload` y `thumbnailUrl`, y los
  contadores se fijan exactos con `setWatchCount`/`setReadCount`.
- Deteccion local: los observadores de biblioteca incluyen titulo, portada, estado, fechas,
  contadores de relleno/repeticiones; se anaden senales de escritura constantes sobre episodes,
  chapters y las tablas de historial (sin recorrer todas las filas), observadores de metadatos de
  entradas vistas/leidas fuera de la biblioteca y de preferencias de biblioteca sincronizadas,
  para detectar borrados de historial, desmarcados y cambios de posicion/metadatos aunque no
  cambie el ultimo `last_seen`/`last_read`.
- `DeviceSyncMerge` y sus tests se alinean con el comportamiento LWW por generacion (limpiar
  marcas e historial gana a la generacion vieja).
- App 0.4.10 / 195.

## 0.4.9 - Espacio total y libre reales en la tarjeta de Descargas

- Almacenamiento: `DiskUtil` resuelve `UniFile`/URIs `file://` y SAF (`primary:` / UUID de SD /
  `raw:` / `home:`) a una ruta real existente o su ancestro antes de `StatFs`; la tarjeta de
  Descargas usa esas cifras para total y espacio libre en vez de `uri.path` (que fallaba en SAF).
- App 0.4.9 / 194.

## 0.4.8 - Fix crash al cambiar pestanas de Descargas con carrusel

- Descargas: `DownloadFeatureCarousel` conservaba el `PagerState` al cambiar de pestana
  (`rememberPagerState` en el mismo slot de composicion). Si Manga estaba en la pagina 2 y
  Novelas tenia un solo titulo destacado, el pager pedia `titles[1]` sobre una lista de tamano 1
  (`Collections$SingletonList.get(1)`). Ahora el carrusel se recrea con `key(kind, ids)` y se
  protege el indice con `getOrNull`, `coerceIn` y `LaunchedEffect(titles.size)`.
- App 0.4.8 / 193.

## 0.4.7 - Sincronizacion mas rapida, sin ecos, backup de estado y escaner QR

- Sincronizacion: cache compartida del outbox (eventos y tamanos ya parseados) e `enqueueAll`
  para registrar cambios locales en bloque sin releer/escribir miles de JSON por lote. El
  applier agrupa applied/appliedRevisions/categoryStates y persiste una vez por lote; los filtros
  actualizan `setting-hashes` para no reenviarse como eco.
- Sin carreras de eco: `recordLocalChanges` se serializa con el drenaje de la bandeja remota y
  se difieren los cambios locales detectados durante la aplicacion remota hasta que la bandeja
  queda vacia. `refreshAppliedHashes` reconstruye solo las claves afectadas en vez de toda la
  biblioteca. El drenaje acelera el backlog (250 ms / 150 ms) y agrupa ACKs por peer.
- Conexion: WSA/mailbox encola varios lotes EVENTS por sesion con tope de caracteres y lotes;
  el envio directo admite mas lotes por tick. El transporte atiende conexiones en paralelo con
  timeout y limite de concurrencia, codifica los segmentos del relay y acota `pollAckIds`.
- Backup: nueva opcion (activada por defecto en copias manuales, desactivada en sync en la nube)
  `device_sync_state` guarda baseline/hashes/revisions/estado y outbox pendiente sin secretos de
  emparejamiento. Al restaurar, un nuevo emparejamiento reanuda desde esa base en vez de emitir
  toda la biblioteca.
- Escaner QR: el analisis ZXing corre en un executor de fondo, se selecciona camara trasera o
  frontal, se muestra estado de arranque/error y aviso claro cuando el dispositivo (WSA) no tiene
  camara, manteniendo el pegado manual del enlace.
- Seguridad/consistencia: opIds validados con allowlist antes de usarse como nombre de archivo
  (outbox, inbox, backup), cola del buzon rechaza excesos en vez de expulsar mensajes ya
  confirmados, sockets con watchdog/timeout/limite de conexiones, `SYNC_END` drena todos los lotes
  antes de certificar, y el backup P2P solo se guarda/restaura con biblioteca y categorias
  completas, serializado con los locks del motor. La cache de outbox guarda solo metadatos.
- App 0.4.7 / 192.

## 0.4.6 - Deteccion de Discord en repositorios con indice v2

- Repositorios: `ExtensionRepoService` leia primero `repo.json` y se quedaba con los metadatos
  antiguos, ignorando `index_v2`. Ahora sigue `index_v2` (URL absoluta o relativa, JSON o
  protobuf, con o sin gzip) para obtener `contact.discord` y el resto de metadatos del indice
  nuevo; si falla, conserva el `repo.json` como respaldo.
- Repositorios: la fila comprueba el repo oculto con la URL normalizada para que el estado
  oculto/mostrar coincida con el guardado por la pantalla.
- App 0.4.6 / 191.

## 0.4.5 - Biblioteca de descargas (anime, manga y novelas), repos con Discord/ocultar e iconos

- Descargas: nueva biblioteca con pestanas Anime/Manga/Novelas, buscador, carrusel de destacados,
  tarjeta de almacenamiento y detalles, filtros por biblioteca/fuente y por estado, orden,
  seleccion multiple, borrado y reproductor/lector directo de lo descargado. Usa el diseno de la
  biblioteca de descargas de Animetail adaptado a las APIs de descargas de ExTYomi y ampliado a
  novelas.
- Descargas como fuente local: la entrada "Descargas" sale de Mas (encima de Cola de descargas) y
  pasa a Fuentes (anime, manga y novelas) solo si se activa "Agregar Lista de descargas como fuente
  local" en Ajustes > Descargas. Se quitaron las fuentes falsas de descargas del source manager y de
  la busqueda global para que "Descargas" no aparezca como extension/fuente al buscar.
- Repositorios: ExtensionRepo guarda `contact_discord` (index.json/index.pb, migraciones 40 y 140),
  la pantalla de repositorios muestra boton de Discord cuando existe y un boton para ocultar/mostrar
  el repo. Los repos ocultos se excluyen de las listas de extensiones disponibles (manga/anime) y la
  preferencia `hidden_extension_repos` los recuerda.
- Iconos: se anadieron los Material Symbols Rounded usados por Animetail (descarga, ajustes, carpeta,
  visibilidad, etc.) y se aplicaron a descargas, extensiones, reproductor, lector y Mas.
- App 0.4.5 / 190.

## 0.4.4 - Autoscroll fluido, aviso de actualizaciones y AniSkip por calidad

- Lector e Inicio: `WebtoonViewer` y `TextViewer` usan `Dispatchers.Main.immediate` en el scope del
  autoscroll, asi que `AutoScrollFrameClock` reanuda el bucle dentro del callback de
  `Choreographer` en el mismo frame en lugar de rebotar por un mensaje del Handler (que anadia
  stutter visible). El hero de Inicio ya no reinicia/cancela la rotacion cuando cambia la vista
  previa: el efecto de autoavance no depende de `playing`/`preview` y la resolucion de previews usa
  `pagerState.settledPage`, de modo que la animacion de cambio de pagina termina completa y el
  video no se destruye a mitad del deslizamiento.
- Extensiones: el badge de Anime se calcula con la misma lista filtrada que muestra la pantalla
  (como Manga/Novelas) y ya no lee el contador compartido `animeext_updates_count`. El chequeo de
  inicio (`AnimeExtensionApi.checkForUpdates` y `MangaExtensionApi.checkForUpdates`) delega en
  `findAvailableExtensions()` del manager y usa sus flags `hasUpdate`/`installedExtensionsWithUpdate()`,
  con la seleccion canonica por firma de repositorio. Antes elegia la version mas alta de cualquier
  repo y escribia su propio contador, dejando un badge falso que desaparecia al abrir Extensiones.
- Reproductor / AniSkip: los capitulos se reconstruyen por capas (mpv, timestamps de la fuente,
  segmentos descargados y AniSkip). `onVideoHandedToPlayer()` y `fileLoaded()` limpian las capas del
  video anterior y vuelven a leer los capitulos del archivo actual; un evento tardio `chapter-list`
  reconstruye sin borrar los stamps tipados. `fileLoaded` es un unico job cancelable con guardas por
  `playbackId` y la peticion AniSkip se guarda por `playbackId`, se cancela al cambiar de calidad y
  tambien se dispara cuando `duration` llega tarde. Asi una respuesta lenta de una calidad anterior
  no mezcla tiempos en la nueva ni deja capitulos huerfanos.
- `ChapterSkipPlanner`: AutoSkip/countdown ya no marcan un capitulo como procesado si no se pudo
  calcular el final (p. ej. duracion 0); se reintenta al conocer la duracion. El observer `duration`
  reevalua `setChapter` en la posicion actual.
- Tests: `ChapterSkipPlannerTest` cubre el reintento de AutoSkip cuando la duracion llega despues.
- App 0.4.4 / 189.

## 0.4.3 - Instalacion de extensiones, URL Module visible, novelas restauradas y flecha unificada

- Instalar extensiones desde repos fallaba con `Downloaded APK package 'X' does not match X-...`:
  `GetMangaExtensionsByType`/`GetAnimeExtensionsByType` reemplazaban `pkgName` por una clave
  sintetica de UI (`pkg-sourceId-lang@repo`) al expandir una extension por fuente. Esa clave
  llegaba al instalador y a la validacion de paquete, y ademas impedia ocultar las instaladas de
  la lista disponible. Ahora `pkgName` queda siempre el paquete real; la clave de fila vive en
  `uiKey` (`Available` de manga y anime) y se usa solo para las keys de Compose y `distinctBy`.
- URL Module no aparecia en la lista de extensiones: `extensionLanguage()` sacaba `com` de
  `com.pepethecarton17.extyomi.resolver` (sin `.extension.`), asi que el filtro de idiomas lo
  ocultaba. Ahora las extensiones sin convencion de idioma se clasifican como `all` y los
  repos `index.pb`/`index.json` usan el helper; `GetAnime/MangaExtensionsByType` dejan ver `all`.
  `Module_Extension/index.pb` actualizado al fingerprint nuevo `27b1c1...` (antes tenia el viejo
  `b79a51...` en el protobuf).
- Biblioteca unificada: al estar dentro de `UnifiedLibraryTab` con los tabs Anime/Manga/Novelas
  ocultos de la barra inferior, `fromMore` era true para Novelas y mostraba flecha de retroceso
  en `LibraryToolbar`; ahora `fromMore` ignora esos tabs cuando `LocalUnifiedLibraryCategoryTabsVisible`
  esta activo (mismo arreglo en Anime y Manga).
- Restaurar backup en un dispositivo sin biblioteca unificada metia novelas en Manga hasta
  reiniciar: `BackupManga` no guardaba `is_novel`; al restaurar se insertaba con false y
  `reconcileNovelFlags` solo lo corregia al reabrir la app. Ahora `BackupManga` guarda
  `isNovel` (campo 111), `MangaBackupCreator` lo escribe, `BackupManga.getMangaImpl` lo deriva
  tambien de `novelCategories`/`NovelSourceCompat.isNovelSource(source)` para backups viejos, y
  `MangaRestorer` fusiona con OR y persiste via `mangas.setIsNovelById`.
- Tests: `SyncCodecTest` incluye `isNovel`, `ExtensionLanguageTest` cubre el helper.
- App 0.4.3 / 188.

## 0.4.2 - Carpetas duplicadas: apps independientes con SAF y limpieza

- Causa en WSA: las apps independientes viejas del paquete anterior
  (`com.pepethecarton17.extyomi.preview.standalone.*`) seguian instaladas y su proveedor de sync
  apunta al host viejo (`...preview.standalonesync`), ya desinstalado. Ademas, al restaurar un
  respaldo, `HostStandaloneSyncManager` las despertaba cada 30 s intentando sincronizarlas. Esas
  apps tenian guardado el arbol SAF `primary:Extyomi` del host pero sin permiso persistente; al
  arrancar, `ensureDirectory` no podia listar y pedia `createDirectory("downloads")`, que el
  proveedor convertia en `downloads (1)`, `downloads (2)`... (y lo mismo con `autobackup`,
  `local`, `localanime`, `localnovel`, `mpv-config`). En el celular no pasa porque usa la ruta
  `file://` por defecto, sin SAF.
- `StorageManager.getBaseDir` rechaza URIs `content://` sin permiso real de lectura/escritura;
  `ensureDirectory` no crea nada si no puede listar el padre. Asi ninguna app (ni una standalone
  vieja con el codigo nuevo) vuelve a pedir carpetas numeradas sin acceso.
- `StandaloneScope.adoptDownloadsRoot` solo guarda el arbol del host tras obtener permiso
  persistente real; `StandaloneScope.initializeFromAssets` y `StandaloneSyncClient` lo usan.
- `HostStandaloneSyncManager.syncAll` solo sincroniza apps independientes cuyo paquete empieza
  por el `applicationId` actual, para no despertar ni tocar apps de identidades anteriores.
- Limpieza al iniciar: se eliminan duplicados numerados (`downloads (N)`, `mpv-config (N)`, ...)
  cuyo arbol entero solo contiene carpetas vacias y archivos `.nomedia`; si hay contenido real se
  deja intacto.
- Las apps independientes viejas (`preview.standalone.*`) hay que desinstalarlas en WSA; no pueden
  sincronizar con preview3 y hay que regenerarlas desde Preview 0.4.2 si se quieren usar.
- App 0.4.2 / 187.

## 0.4.1 - Nueva identidad (firma + preview3) y URL Module 14.7.0

- Play Protect siguio bloqueando 0.4.0 aunque solo cambiaba `versionName` (mismo `versionCode`
  185, misma firma y codigo de 0.3.101), asi que se rota la identidad completa:
  - Clave nueva en `C:\Users\1784f\.extyomi\extyomi-preview-2026-preview3.p12` (alias `extyomi`,
    RSA 4096, valida hasta 2054); SHA-256 del certificado
    `27b1c1b0e84a02a68e0601ce518646eef9b5d8673a07501be0a40c4b20c2379b`.
  - Secrets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS` y `KEY_PASSWORD` del repo Preview
    actualizados a la clave nueva (solo Preview; stable sin tocar).
  - Preview pasa a `applicationIdSuffix = ".preview3"`
    (`com.pepethecarton17.extyomi.preview3`), `versionCode = 186`, `versionName = "0.4.1"`.
  - `ResolverActivity.openExtYomi` reconoce `preview3` (y conserva los paquetes anteriores como
    respaldo). `ExternalResolverClient.ensureExtensionRepo` borra y vuelve a crear el repo actual
    de `Module_Extension` para reemplazar un fingerprint viejo restaurado de un backup.
- URL Module pasa a 14.7.0 (1407000), firmado con la clave nueva; `Module_Extension` actualiza
  `repo.json` al fingerprint nuevo, `index.pb` a resolver-v14.7.0 y el README avisa que hay que
  desinstalar el modulo anterior (firma vieja) antes de instalar 14.7.0.
- La instalacion nueva de Preview no actualiza sobre `preview2`: hay que desinstalar la app
  anterior, instalar `preview-v0.4.1`, restaurar backup y reinstalar URL Module.
- App 0.4.1 / 186.

## 0.4.0 - Mismo codigo que 0.3.101 con versionName nuevo (prueba Play Protect)

- Se conserva el DNS sobre HTTPS personalizado y el resto de cambios de 0.3.101/0.3.100; solo
  cambia `versionName` de `0.3.101` a `0.4.0` manteniendo `versionCode = 185`, sin tocar firma
  (`b79a51a7...`), applicationId (`com.pepethecarton17.extyomi.preview2`), permisos ni manifiesto.
- Release nueva `preview-v0.4.0` para comprobar si Play Protect sigue bloqueando la actualizacion
  o si solo estaba marcada la version anterior.
- La URL se valida al guardar (URL valida y esquema https; avisos `error_doh_custom_invalid` y
  `error_doh_custom_must_use_https`) y cada host de arranque se valida con `InetAddress`
  (`error_doh_custom_bootstrap_invalid`). Los campos solo se muestran cuando el proveedor es
  Custom y recuerdan que hay que reiniciar la app.
- `DohProviders.dohCustom()` construye `DnsOverHttps` con la URL indicada y los
  `bootstrapDnsHosts` opcionales; `NetworkHelper` lo aplica cuando `PREF_DOH_CUSTOM` esta
  seleccionado y cae al DNS del sistema si la URL falta o no es https valida.
- App 0.4.0 / 185.

## 0.3.100 - Repositorios Mihon nuevos, DNS y descarga X/Twitter

- Repositorios: el fallo "la direccion URL del repositorio no parece ser correcta" al anadir los
  repos actuales de Mihon era porque `ExtensionRepoService` solo leia `repo.json` (formato
  antiguo). Ahora prueba en orden `repo.json`, `index.pb` (gzip + `ExtensionStoreMetaProtoDto` con
  campos 1-4 de `NetworkExtensionStore`) e `index.json` (`ExtensionStoreMetaDto`), manteniendo la
  normalizacion de `ExtensionRepoUrl` (quita `index.min.json`, `index.json` e `index.pb` antes de
  pedir esos archivos). Sirve para repos como Keiyoushi que solo publican `index.pb`/`index.json`
  y hace que `Update*ExtensionRepo` deje de fallar con 404 al iniciar.
- Alta de repos: `CreateMangaExtensionRepo`/`CreateAnimeExtensionRepo` devuelven `FetchFailed`
  cuando la URL es valida pero no se pudo leer el repo, en vez de `InvalidUrl`; las pantallas
  muestran el nuevo aviso `error_repo_fetch_failed` y `ExtensionRepoService` registra la URL en
  el error.
- Anime: `AnimeExtensionApi` anade el indice `index.json` del formato nuevo (despues de
  `index.min.json` y antes de `index.pb`), con DTOs propios y serializador explicito para R8.
- Ajustes > Avanzado > Red: se quita el proveedor DoH de Mullvad (`PREF_DOH_MULLVAD`,
  `dohMullvad()` y la entrada del selector); la migracion `RemoveMullvadDohMigration` (version
  184) borra el id antiguo 9 para que las instalaciones afectadas vuelvan al DNS del sistema.
- URL Module 14.6.0 (1406000): `ResolverService.download()` ahora hace los intentos en
  directorios separados y, si falla yt-dlp con un enlace X/Twitter, obtiene la URL directa del
  video desde `api.vxtwitter.com` (posts sensibles/edad) y reintenta con
  `twitter:api=syndication` si no hay video; antes la descarga usaba solo yt-dlp sin los
  fallbacks de la resolucion, por eso los posts marcados como sensibles no descargaban.
- App 0.3.100 / 184.

## 0.3.99 - Carrusel: feed vacio, favoritos del perfil, gestos y D-pad

- Feed vacio / scroll atascado: `CarouselFeedState.Empty` salia cuando todas las paginas
  consultadas quedaban filtradas por el historial de vistos del carrusel; `Reintentar` repetia
  el mismo filtro y no recuperaba nada. `reloadCarouselFeed` guarda la primera pagina sin
  filtrar y cae a ella (activando `carouselAllowWatched` para la sesion) si no queda nada
  visible; `onCarouselRetry` activa ese modo antes de recargar; `launchCarouselSearch` hace lo
  mismo con resultados ya vistos; `onCarouselLoadMore` recorre varias paginas (hasta 4) hasta
  encontrar elementos nuevos, cae a los vistos si todas estan filtradas y conserva el
  `hasNextPage` parcial. Claves estables (`carouselStableKey`, `feedItemId` o
  `entryUrl|episodeUrl`) para deduplicar y para `VerticalPager`. El `LaunchedEffect` del pager
  espera a que termine cualquier scroll y depende tambien de `itemCount` para recolocarse tras
  una recarga.
- Favoritos: `CarouselPreferences` gana `pref_carousel_favorites_v1`
  (`CarouselFavoriteEntry`: sourceId, entryUrl, animeId, titulo, portada). El riel
  (`onCarouselToggleLibrary`) ya no escribe `anime.favorite` en la biblioteca normal: alterna el
  favorito de la extension y actualiza `isFavorite` desde esas preferencias al reproducir y al
  cargar metadatos (`refreshFavorite` completa animeId/titulo/portada). El perfil (`Mi lista`)
  fusiona `anime.favorite` con los favoritos de la extension (por animeId o URL).
- Perfil: `CarouselProfileEntryCard` usa `combinedClickable`; mantener pulsada una entrada
  (`onCarouselProfileEntryLongPress`) carga las categorias de anime existentes y abre el
  `ChangeCategoryDialog` reutilizado del lector; al confirmar aplica `SetAnimeCategories` y
  `UpdateAnime.awaitUpdateFavorite(id, true)` (sin categorias de usuario guarda directo en la
  biblioteca por defecto). Estado del dialogo en `CarouselSourceProfile.categoryDialog`.
- Gestos/UI: `CarouselSubtitle` cambia `Surface` por `Box` con fondo/forma para no bloquear el
  long-press de acciones rapidas (Surface añade un pointerInput vacio). Con `holdSpeed != null`
  `CarouselActivePage` oculta scrim, barra superior, riel, caption, seekbar y navegacion y deja
  solo el subtitulo abajo. `CarouselCaption` detecta desborde de titulo/descripcion con
  `onTextLayout` y muestra `carousel_show_more` / `carousel_show_less` (Ver mas/Ver menos).
  El riel usa `carousel_favorite` / `carousel_favorited`.
- D-pad en emulador: `PlayerActivity.dispatchKeyEvent` intercepta `KEYCODE_DPAD_UP`/`DOWN` en
  el feed del carrusel (sin perfil/busqueda/hoja) y llama `onCarouselPrevious` /
  `onCarouselNext`; en el ultimo video, abajo dispara `onCarouselLoadMore` y avanza al cargar
  (`carouselPendingAdvance`).
- Buffer atascado: `startStallWatchdog` sigue vigilando en el carrusel despues del arranque.
  Si la posicion no avanza 8 s sin pausa/carga/perfil/busqueda/hoja: primer intento hace
  `seek` absoluto +0.25 s; el segundo invalida `HosterCache`, limpia `currentHosterList` y
  relanza el item con `carouselPendingResumeMs` (`setVideo(position)`); el tercero muestra
  `itemError` para reintentar. El contador se reinicia al cambiar de item o tras 3 s de
  progreso.
- Seguidos en el feed: `reloadCarouselFeed` reune `followedEntryUrlsForSource` y
  `getCarouselFollowedProfiles` en `carouselFollowedEntryUrls`; `filterUnwatchedCarouselItems`
  conserva los items de canales seguidos aunque esten en el historial de vistos.
- Acciones rapidas y no recomendar: el menu de tres puntos (`CarouselTopBar`) agrega
  `carousel_quick_actions` que abre la hoja local; `CarouselQuickActionsSheet` agrega
  "Dejar de recomendar este canal/video". `CarouselPreferences` guarda
  `pref_carousel_not_interested_v1` (`CarouselNotInterestedEntry`); `applyCarouselRecommendationFilter`
  oculta videos silenciados y reduce canales silenciados a ~1/8 determinista (con respaldo si
  vaciara la pagina). `onCarouselNotInterested` reacciona en el feed y avisa a la extension;
  `reloadCarouselFeed` tambien lee `getCarouselMutedChannels()` para sumar canales silenciados
  por la extension; el perfil muestra "Restablecer recomendaciones (N)" si hay silenciados y
  `onCarouselResetRecommendations` limpia local y `clearCarouselMutedChannels`.
- API de extensiones (`source-api`): `CarouselAnimeSource.onCarouselNotInterested(item, muteChannel)`,
  `getCarouselMutedChannels()`, `clearCarouselMutedChannels()` y `CarouselMutedChannel`, con
  keeps en `app/proguard-rules.pro` y `source-api/consumer-proguard.pro`.
- App 0.3.99 / 183.

## 0.3.98 - Hero ancho, riel del carrusel, busqueda y subtitulos

- Hero en pantallas grandes (`HeroVisual`): el banner vuelve a ocupar todo el hero cuando el
  preview no esta reproduciendo (cargando, en pausa o haciendo scroll), y el overlay ancho de
  titulo solo se usa mientras `videoVisible`. Con el video activo ocupa la mitad izquierda,
  anclado al borde izquierdo (`Alignment.CenterStart`) para mostrar la parte izquierda del banner
  ancho en vez del centro, con degradado en ambos bordes; al pausar se tapa el fotograma con el
  banner completo y al tocar la derecha se reanuda el mismo mpv sin recargar.
- Carrusel: `CarouselActionRail` sin background; avatar del perfil con `ItemCover.Square` (antes
  `Book` 2:3 dentro de un cuadro fijo, que lo comprimia). Busqueda: `showingResultsInFeed` en
  `CarouselSearchUiState`, barra "Resultados de: <consulta>" con "Salir de busqueda" y el tab
  Inicio del nav inferior vuelve al feed normal (`onCarouselExitSearchResults` ->
  `reloadCarouselFeed`). Subtitulos: se observan `sub-start`/`sub-end` (doble) y se leen al recibir
  `sub-text`; `PlayerViewModel` muestra el texto solo dentro de la ventana de la linea actual con
  tolerancia de 0.15 s y lo limpia al cambiar de video/pista. Como `time-pos` se observa como
  entero, la posicion para el filtro se lee como double de mpv para no truncar el inicio de linea.
- Verificado en emulador 0.3.98: hero ancho (banner completo al cargar y en pausa; vista dividida
  con video a la derecha al reproducir y al reanudar sin recargar), riel sin fondo y avatar
  circular, resultados de busqueda con salida por boton/Back/Inicio, y subtitulos reales de Shorts
  apareciendo, cambiando y desapareciendo en los huecos del dialogo.
- App 0.3.98 / 182.

## 0.3.97 - Actualizaciones de extensiones y plugins JS

- Extensiones: al haber varios repos con el mismo paquete, la pantalla comprobaba la actualizacion
  con el primero (`find`) pero instalaba el ultimo (`associateBy`), pudiendo descargar un APK mas
  viejo o con otra firma y fallar siempre. `AnimeExtensionManager` elige ahora un unico candidato
  por paquete (prioriza el repo cuya firma coincide con la extension instalada y la version mas
  alta) y lo usa para estado, badge, descarga e instalacion; `checkForUpdates` y el equivalente de
  manga tambien deduplican y solo marcan actualizacion si el `versionCode` sube (o es igual con
  `libVersion` mayor), evitando "actualizaciones" que el sistema rechaza por degradacion. La
  descarga de APK usa `CacheControl.FORCE_NETWORK`, valida que el paquete del APK coincida con la
  extension y se crea la sesion de PackageInstaller con el tamano ya fijado. Se elimino el estado
  de error persistente/boton de reintento de las listas de extensiones y los toasts duplicados.
- Novelas: los plugins JS instalados se renderizan dentro de la seccion Instaladas de la pestana
  de extensiones de novela (misma lista que las extensiones nativas), con cabecera Instaladas de
  respaldo si solo hay plugins JS; los disponibles siguen en su seccion propia. El estado se lee
  dentro de las lambdas para que instalar/quitar actualice la lista en vivo.
- Novedades de la app: se reescribieron todas las cadenas `changelog_0_3_*` (base y es) en lenguaje
  no tecnico, sin nombres de extensiones/repositorios ni WSA; las pantallas grandes se mencionan
  como tales. Las notas tecnicas quedan solo en GitHub.
- App 0.3.97 / 181.

## 0.3.96 - Descargas HTTPS, AniSkip, backup y extensiones

- Descargas: `AnimeDownloader` fallaba en `getDuration`/FFmpeg con el OpenSSL de ffmpeg-kit-next
  (sin tienda de certificados de Android) al abrir cualquier URL HTTPS. `FfmpegTls` arma un bundle
  PEM con los certificados del sistema que se pasa con `-ca_file` a ffprobe/ffmpeg (con reintento
  `-tls_verify 0` si el host falla), pero el demuxer HLS no propaga opciones TLS a los hijos
  (`init-v1.mp4`, `seg-*.m4s`) y `SSL_CERT_FILE` tampoco surte efecto en el OpenSSL embebido. La
  descarga ahora reescribe video, audio y subtitulos remotos a traves de `VideoCacheProxy` local
  (OkHttp si confia en el almacen de Android; sin cache), asi FFmpeg solo consume HTTP local.
  `getDuration` ya no aborta la descarga, `-v error` y mensajes de error reales en el notificador,
  se recrea el `.tmp` antes de reintentar; si fallan pistas externas se reintenta solo con el
  video; `HosterLoader.getVideoForDownload` evita los placeholders `solo audio` y lee la
  resolucion del titulo. INbox 14.40: relé con LRU de 4096 entradas (antes `entries.clear()` a
  las 64) y subtitulos locales por OkHttp.
- AniSkip: `AniSkipApi` siempre envia `episodeLength` numerico (el fallback sin parametro ahora da
  HTTP 400), reintenta con `episodeLength=0` agrupando por duracion mas cercana y fusiona segmentos
  solapados (`op`+`mixed-op`, `ed`+`mixed-ed`); `ChapterUtils.mergeChapters` ya no inserta capitulos
  Other dentro de solapes; `setChapter` deja de depender de `updatePlayBackPos`/detector de final
  temprano (no latch), se resetea el planner/posicion al cambiar de video, se evalua al terminar la
  carga y se reconcilian los modos legacy con `pref_opening_skip_mode`/`pref_ending_skip_mode`
  (tambien en DeviceSync y backup).
- Backup: `BackupRestorer` espera la restauracion de categorias antes de preferencias/biblioteca;
  `MangaRestorer.copyFrom` conserva `viewerFlags`/`chapterFlags`; `PreferenceRestorer` remapea
  `category_reading_modes` por id->nombre->id local.
- Extensiones: instalador de anime con descarga OkHttp (sin DownloadManager), errores visibles y
  reintento; el estado instalado se refresca desde PackageManager, se limpian contador/notificacion
  al no haber actualizaciones y se elimina el `hasUpdate` obsoleto; `loadExtensions` elige la copia
  compartida/privada de mayor version; `source-api` agrega `AnimeRelation`, `SAnimeEpisodeUpdate`,
  `SAnimeSeasonUpdate` y metodos nuevos compatibles con extensiones lib 16; URLs jsDelivr se
  reescriben a raw para APKs.
- Verificado en emulador 0.3.96: descarga HLS de TioAnime (Episodio 10, 167 MB MKV) via proxy
  local; actualizacion INbox 14.39->14.40 y AniZone 16.16 con el instalador nuevo; AniSkip
  auto-salto de opening 55-145 s; restauracion de backup con `category_reading_modes` (id nuevo y
  remapeo id->nombre->id local); reproduccion INbox 14.40 en `PlayerActivity`.
- App 0.3.96 / 180.

## 0.3.95 - Calidades y subtitulos en carrusel, historial separado e INbox 14.39

- Calidades en carrusel: `loadHosters` ahora marca `isLoadingHosters` en falso al terminar
  (antes la hoja de Calidad quedaba girando para siempre). `CarouselUiState.currentQualityTitle`
  muestra la calidad actual como chip en la barra superior y como valor en Acciones rapidas;
  tocar abre la hoja de Calidad con la lista de calidades y la actual resaltada.
- Subtitulos: el carrusel agrega las pistas externas (`sub-add`), selecciona la pista recordada o
  preferida (`ensureCarouselSubtitleSelected`) y oculta el render de mpv (`sub-visibility=no`).
  Se observa `sub-text` de mpv y se dibuja en Compose arriba del autor (`CarouselSubtitle`), con
  ancho maximo acotado (`padding.extraLarge * 10`) en movil y pantallas grandes; al salir se
  restaura la visibilidad de subtitulos.
- Historial: el carrusel deja de escribir `animehistory` (`saveEpisodeHistory` fuera de
  `persistCarouselEpisode`); el Historial del perfil de la fuente combina el historial normal con
  `carouselPreferences.historyForSource(sourceId)`. El Historial normal ya no se llena con shorts.
- Extensiones en Box Yuzono: Shorts 14.6 (clientes actualizados, VISIONOS id 101/visionOS 26.5 y
  fallback IOS_PRODUCER) e INbox 14.39 con el mismo arreglo. App 0.3.95 / 179 (incluye
  `isLoadingHosters` reseteado al cancelar/cambiar de item, seleccion determinista de subtitulos
  tras `onCarouselTracksReady`, etiqueta de calidad limpia sin mojibake, subtitulos max 4 lineas y
  proteccion contra fuga de historial al cambiar de un intent de carrusel a uno normal).

## 0.3.93 - Buscador limpio con recientes y teclado al enviar

- `onCarouselSearchOpen` reinicia query/resultados/error al abrir y muestra las recientes
  persistentes; `onCarouselSearchClose` cancela el job de busqueda. Al enviar o tocar una
  reciente se oculta el teclado para ver la grilla; `volumeControlStream = STREAM_MUSIC` para que
  las teclas de volumen muestren/controlen multimedia. App 0.3.93 / 177.

## 0.3.92 - Buscador usable, atras correcto, barras del sistema y sugerencias mezcladas

- `CarouselSearchOverlay`: `FocusRequester` + `LocalSoftwareKeyboardController` enfocan el campo
  y abren el teclado al entrar; al salir se oculta el teclado. Contenido centrado con ancho maximo
  en pantallas grandes, icono de lupa y grilla adaptable con token de padding.
- Busquedas recientes persistidas por fuente en `CarouselPreferences` (`pref_carousel_recent_searches_v1`)
  y cargadas en `startCarousel`, `startCarouselEntry` y apertura del buscador; se graban al buscar.
- Atras: `PlayerActivity.onBackPressed` comprueba perfil/busqueda del carrusel antes del modo PiP
  o cerrar la actividad, ademas del `BackHandler` de Compose.
- `onStart` ya no oculta las barras del sistema en modo carrusel: `applyCarouselSystemBars` las
  muestra (y quita `IMMERSIVE_STICKY`/`LOW_PROFILE`) para que se vean los botones del sistema y el
  panel de volumen; en reproductor clasico sigue inmersivo. `hideControls` no oculta la barra de
  estado en carrusel.
- Shorts 14.5: las sugerencias de perfiles seguidos se mezclan despues de cada 5 elementos base
  (max 3 sugerencias, 1 por perfil) en vez de poner todo un canal al inicio del feed.
- Version app 0.3.92 / 176; Shorts 14.5 / code 5.

## 0.3.91 - Fix R8 de CarouselFollowedProfile y pestana Siguiendo visible

- `CarouselFollowedProfile` se colaba en R8 (faltaba en `app/proguard-rules.pro` y
  `source-api/consumer-proguard.pro`), asi que `Shorts.setCarouselFollow` fallaba con
  `NoSuchMethodError: getEntryUrl()` y el `+` volvia a Follow. Se agrego el keep y se probo
  seguir/dejar de seguir con Shorts 14.4.
- La pestana Siguiendo pasa a segundo lugar en `CarouselProfileTab` para que sea visible sin
  desplazar la fila de pestanas en telefono; los seguidos antiguos usan titulo del historial si
  el nombre de la extension era solo el id del canal. Panel lateral con scroll para fontScale 2.
- App 0.3.91 / 175 (Shorts 14.4 sin cambios).

## 0.3.90 - Seguidos reales, descarga de Shorts y perfil/WSA adaptables

- Seguir (`+`) ahora guarda el perfil en la extension (`CarouselAnimeSource.setCarouselFollow` /
  `getCarouselFollowedProfiles` en `source-api` y `lib/carouselapi`); Shorts 14.4 persiste titulo,
  avatar y descripcion, mezcla videos de hasta 3 perfiles seguidos al inicio del feed y expone la
  lista de seguidos. El perfil de la fuente anade la pestana `Siguiendo` con tarjetas de perfil y
  boton `Dejar de seguir`; `CarouselPreferences` guarda metadatos locales y enriquece follows
  antiguos con el historial del carrusel. En Shorts 14.4 la pestana 5 y el diseno se adaptan:
  riel de navegacion y panel lateral + grilla adaptable en pantallas grandes, contenido centrado
  con ancho maximo en medianas y pestanas desplazables en telefono.
- Descarga de Shorts: `AnimeDownloader` fallaba en FFmpeg (`certificate verify failed`) al abrir
  los subtitulos directos de YouTube timedtext porque el OpenSSL de FFmpegKit no confia en el CA
  de Android. Shorts 14.4 registra los subtitulos en `StreamRelay.registerSubtitle`: OkHttp los
  descarga una vez y el rele los sirve localmente en `text/vtt`; la descarga completa video,
  audio y subtitulos.
- WSA/pantallas grandes: ademas de no trasladar la superficie, `PlayerActivity` centra el
  `AniyomiMPVView` en un escenario vertical 9:16 cuando el carrusel corre en una ventana WSA o
  mayor a 600 dp (`applyCarouselVideoBounds`), y `CarouselInactivePage` deja de dibujar la portada
  a pantalla completa en esos tamanos. Evita el frame gigante que tapaba el reproductor.
- Version app 0.3.90 / 174; Shorts 14.4 / code 4.

## 0.3.89 - Perfil de la fuente, historial real, pausa al deslizar y recuperacion de hosters

- La barra inferior Perfil vuelve a ser el Perfil de la fuente del mock: cabecera con version e
  idioma, stats reales y pestanas Mi lista (`anime.favorite`), Descargados (conteo real de
  descargas), Guardados (`episode.bookmark`) e Historial (`animehistory`/progreso de episodios).
  Tocar una entrada abre `AnimeScreen` real en su tarea y vuelve al carrusel.
- El carrusel persiste progreso e historial del episodio (`saveEpisodeProgress` +
  `saveEpisodeHistory`) al deslizar, pausar, abrir perfil o salir; mantiene ademas el filtro de
  vistos propio del carrusel para no repetir shorts. El perfil de fuente pausa el audio al abrirse
  y lo reanuda al volver; abrir el perfil real de entrada tambien pausa y reanuda al regresar.
- El boton central de pausa solo se muestra una vez al inicio de la sesion y cuando el usuario
  pausa; deja de reaparecer tras deslizar. El `+` rojo de seguir va encimado en el borde inferior
  del avatar del riel.
- `recoverCarouselHosters` invalida `HosterCache` de la entrada y reintenta cuando `init` falla o
  la lista de hosters queda vacia; Reintentar invalida la entrada, limpia `currentHosterList` y
  reproduce de nuevo. `EpisodeLoader.getHostersOnHttp` descarta y no guarda listas de hosters sin
  ningun video (el placeholder `NO_HOSTER_LIST` vacio), evitando que una cache envenenada deje
  todos los videos sin hosters hasta reiniciar el proceso.
- En WSA `setCarouselVideoTranslationY` mantiene la superficie fija (0) para no dejar el frame
  fantasma del compositor; en moviles sigue acompanando el desliz.
- `CarouselProfileOverlay` reescrito con grilla de 3 columnas, estados loading/empty/error y
  contadores derivados de las mismas listas.
- Audio del carrusel tras un video fallido: `resetTracksForVideoLoad` limpia las listas de pistas
  antes de cada `loadfile`; en carrusel `setupTracks` pone `aid=auto` antes de agregar el audio
  externo con `select`, y `ensureCarouselAudioSelected` vuelve a seleccionar una pista real si mpv
  dejo `aid` en `no` o en un id del archivo fallido. En la extension Shorts 14.3
  (`StreamRelay`) las entradas del relé ya no se borran todas al llegar a 64: se expulsan solo las
  menos usadas con un tope de 4096, evitando que la precarga o un reintento dejen en 404 las
  pistas de audio ya resueltas de los demas videos.

## 0.3.88 - Carrusel sin esperar pistas externas y subtitulos sin auto-seleccion

- En emulador 0.3.87 el video precargado abria `file-loaded` ~0.4 s despues de `Loading video`
  (cache hit), pero el spinner seguia hasta 2-7 s porque `setupTracks` agregaba todas las pistas
  externas del DASH de Shorts (hasta 9 audios y 8 subtitulos por video) y `onFinishLoadingTracks`
  esperaba a que mpv las abriera.
- `PlayerActivity.setupTracks`: en modo carrusel pone `sid=no`, agrega solo la primera pista de
  audio con `select` y llama `onCarouselTracksReady` (sin esperar pistas externas ni subtitulos).
- `PlayerViewModel.onFinishLoadingTracks`: si no hay pista de subtitulos recordada/preferida que
  coincida, deja `sid=-1` en vez de elegir la primera pista arbitraria; si estaban desactivadas
  siguen desactivadas. Logs de precarga de `CarouselPrefetcher` subidos a INFO.

## 0.3.87 - Precarga de los siguientes videos del carrusel

- `CarouselPrefetcher` resuelve hosters/videos del mismo hoster que elegiria la reproduccion
  (`NO_HOSTER_LIST` usa la primera entrada; el resto usa `preferred` si existe), acepta cualquier
  `AnimeHttpSource` (tambien listas de episodios de una entrada) y funciona sin proxy cuando la
  cache esta apagada.
- `PlayerViewModel.scheduleCarouselPrefetchAndCleanup` prepara las 2 entradas siguientes: inicia
  la materializacion del perfil en paralelo con el calentamiento de hosters/videos y la descarga
  del inicio del video a la cache; empieza a los 500 ms y usa el indice esperado correcto para
  cada elemento. Se quitaron las llamadas duplicadas que cancelaban la precarga al cargar el
  hoster actual. Al deslizar, la materializacion ya esta en la cache en memoria y el proxy sirve
  los primeros MB desde disco.
- Objetivo: al deslizar tras unos segundos de reproduccion, la materializacion ya esta en la
  cache en memoria y el proxy sirve los primeros MB desde disco sin esperar a la red.
- `CarouselMaterializer` ya no falla con `Episode not found` cuando la lista de episodios de la
  fuente (p. ej. la pestana Shorts de un canal paginada) no contiene el video del feed: si la
  lista existe se agrega el episodio del feed a la sincronizacion, y si la lista falla o viene
  vacia se inserta solo ese episodio en la base sin borrar los existentes.

## 0.3.86 - Orientacion del carrusel aplicada desde el intent

- `PlayerActivity` aplica la orientacion del carrusel al recibir el intent (`applyCarouselOrientation`)
  y en `onCreate` si el intent trae `carousel_source_id`, sin esperar a `fileLoaded`; si el
  primer video falla/carga lento ya no se queda en horizontal. En WSA sigue usando
  `SCREEN_ORIENTATION_UNSPECIFIED` para conservar la ventana.
- Detectado en emulador al reabrir el carrusel tras un error de reproduccion de un short.

## 0.3.85 - Carrusel: video al deslizar, UI fija, historial propio y navegacion

- Swipe vertical: el `VerticalPager` solo pinta la pagina activa transparente y las portadas
  inactivas; el chrome (top bar, riel, caption, seekbar, nav) se compone una sola vez fijo
  sobre el pager y se traduce `AniyomiMPVView.translationY` con el offset de la pagina activa,
  asi se mueve el video y no la UI. Se resetea al asentar/cambiar de item/salir.
- Boton central de pausa: se autooculta a los 2 s reproduciendo; queda visible en pausa,
  carga o error; el tap central sigue alternando pausa.
- Caption/riel/perfil: nombre de entrada/author clickeable en lugar del bloque con portada;
  descripcion en `bodySmall`; se quita el toggle Seguir del caption; el riel Perfil usa el
  avatar circular (`coverUrl`) con un `+` rojo debajo para seguir; el raiz de perfil ya no
  abre una entrada de video sino el canal/perfil (Shorts).
- Navegacion inferior Inicio/Buscar/Perfil restaurada con `NavigationBar`; Perfil abre un
  overlay con datos actuales e historial propio del carrusel por entrada; Buscar y Perfil
  comparten la barra.
- Historial/filtro propio: `CarouselPreferences` persiste vistos por fuente+entrada+episodio
  (sin escribir `animehistory`/progreso/seen normal en modo carrusel); el feed y la busqueda
  filtran vistos y saltan paginas si la pagina queda vacia; el historial de perfil muestra
  los vistos del carrusel. Follow tambien se persiste en preferencias del carrusel.
- Perfil real: `MainActivity.openAnimeScreen(..., fromCarousel=true)` abre la `AnimeScreen`
  real en su propia tarea; atras/volver cierra esa tarea y regresa al `PlayerActivity` con
  ViewModel/mpv intactos; `onPause`/`onResume` pausan y reanudan el video si estaba en play y
  se reprograma el prefetch.
- Subtitulos/WSA: en carrusel retrato se guarda y aplica `sub-scale * 0.55` (se restaura al
  salir); en WSA no se fuerza `SENSOR_PORTRAIT` (se deja la orientacion de la ventana) y
  `VideoAspect.Stretch` usa `resources.displayMetrics` en vez de `getRealMetrics`; se pide
  relayout al cambiar configuracion.
- Extension Shorts 14.2 en Box-yuzono: feed/busqueda Shorts reales con `PARAMS_SHORTS` y
  shortsLockupViewModel, filtro de canal, pestana Shorts de canal, entrada=canal/autor con
  avatar y episodios=shorts del canal, descripcion sin autor duplicado. Compilacion y
  verificacion pendientes via Actions/emulador.

## 0.3.82 - Carousel player integrado en el reproductor real (PR #146)

- `CarouselAnimeSource : AnimeCatalogueSource` opcional en `source-api` (feed, secciones,
  busqueda, follow, config de riel); `LIB_VERSION_MAX` a 17. Boton de carrusel en Fuentes
  solo para fuentes que declaran la interfaz; tap normal conserva el catalogo clasico.
- Overlay vertical sobre el unico `AniyomiMPVView` en `PlayerActivity`; `PlayerControls`
  mantiene las hojas reales y oculta controles clasicos en carrusel. Cambio a reproductor
  normal restaura loop/orientacion; swipe derecha-izquierda abre la `AnimeScreen` real;
  seleccionar episodio desde una entrada carousel abre el carrusel con la playlist de esa
  entrada. Sin indicador "Repitiendo"; velocidad de hold arriba; Seguir como toggle pequeno
  bajo el perfil; riel con Perfil/Biblioteca/Descargar/Compartir y hojas reales de
  velocidad/subtitulos/audio/calidad/Mas; busqueda con apartados, Filtrar y
  `SourceFilterAnimeDialog`.
- Sesion carrusel en `PlayerViewModel`: guarda/restaura `loop-file`/A-B, neutraliza
  autoplay/skip/preload/marcado repetido en bucle, materializa entradas remotas con
  `NetworkToLocalAnime`/`SyncEpisodesWithSource`, descarga/biblioteca/follow reales.
- Cache: `VideoCacheProxy.prefetchStart` suspend/cancelable con cliente preview separado,
  clave canonica, precarga de siguientes inicios, eviccion cableada y limpieza de previews
  antiguas tras avanzar; `CarouselPrefetcher` y cancelacion en pausa/salida.
- Solo compilacion y APKs; sin pruebas en la app por indicacion del usuario.

## 0.3.81 - Recuadro de acciones extra junto a la ultima entrada seleccionada

- El recuadro con anclar, agrupar/desagrupar en serie, portada del grupo y asignar
  categorias ya no vive en la barra horizontal inferior ni la agranda: es un `Popup`
  independiente (`LibrarySelectionActionsPopup`) anclado a la ultima entrada seleccionada.
  Se coloca debajo de ella si cabe, si no a su derecha o izquierda, y como ultimo recurso
  encima; evita tapar la barra inferior midiendo su borde superior.
- `LibrarySelectionAnchorState` + `Modifier.librarySelectionAnchor` registran la ultima
  entrada seleccionada (click, rango, seleccionar todo/invertir con fallback a la ultima de
  la seleccion) y los limites en ventana de su item en las rejillas y lista de manga,
  novela y anime (los tres modos de visualizacion). Si el item sale de pantalla el recuadro
  se oculta hasta que vuelve a estar visible.
- La barra inferior conserva en linea horizontal marcar como leido/no leido, descargar y
  eliminar; en modo normal sigue mostrando todas las acciones como antes. Solo compilacion
  y APKs; sin pruebas en la app por indicacion del usuario.

## 0.3.80 - Acciones extra de biblioteca en recuadro compacto

- Corregido el modo de acciones de biblioteca: ya no muestra todas las acciones como una
  lista vertical de pantalla completa. La barra inferior mantiene en linea horizontal marcar
  como leido/no leido, descargar y eliminar; anclar, agrupar/desagrupar en serie, portada del
  grupo (cuando aplica) y asignar categorias van en un recuadro pequeno sobre la barra,
  alineado a la derecha y con botones compactos de icono + etiqueta en dos columnas.
- La preferencia de Ajustes > Apariencia se renombra a "Acciones extra de biblioteca en
  recuadro compacto" (misma clave `pref_library_actions_as_list` para conservar la eleccion).
- Solo compilacion y APKs; sin pruebas en la app por indicacion del usuario.

## 0.3.79 - Repos de novela separados, fuentes/subtitulos automaticos y bucles

- Repositorios: los repos APK de novela ya no se guardan como filas espejo en la tabla de repos
  de manga. Su huella de confianza vive en `novel_repo_fingerprints` y `TrustMangaExtension` la
  consulta junto a la tabla de manga. La migracion `163f` mueve las huellas de espejos antiguos
  y borra esas filas; backups/restauracion y sync de dispositivos ya no las tratan como manga.
- Fuentes de subtitulos: el selector de tipografia del reproductor incluye las fuentes
  importadas/descargadas en el lector de novelas (`NovelFontStore`) ademas de las de mpv-config.
  `PlayerActivity` copia ambas fuentes a la carpeta de fuentes de mpv y limpia copias obsoletas.
  Ajustes > Reproductor > Subtitulos reutiliza el gestor de fuentes de novela para importar,
  descargar (Google Fonts), seleccionar y borrar fuentes de subtitulos.
- Subtitulos automaticos: nueva preferencia global `pref_auto_subtitles` (por defecto
  desactivada) y override por serie (`pref_auto_subtitles_series_enabled/disabled`) con una
  cuarta pestana en los ajustes de episodios/temporadas. Si un episodio termina de cargar sin
  pistas de subtitulos y esta activo para la serie, se busca en OpenSubtitles y se anade/autoselecciona
  el mejor resultado una vez por episodio/video, en silencio si falla.
- Reproductor > Mas: seccion "Repetir y bucle" con interruptor de `loop-file=inf/no` para repetir
  el capitulo indefinidamente y bucle A-B en segundos (`ab-loop-a`/`ab-loop-b`) con botones para
  fijar A/B en la posicion actual, aplicar (valida y limita al final) o "Sin bucle".
- Solo compilacion y APKs; sin pruebas en la app por indicacion del usuario.

## 0.3.78 - Changelog localizado, repos y X/Twitter

- Changelog en la app al abrir tras actualizar: dialogo desplazable con los cambios legibles de
  las versiones nuevas (base en ingles y traduccion espanola; el resto de idiomas cae al base).
  Se guarda `last_shown_changelog_version_code` y solo se muestra si hay cambios nuevos.
- Biblioteca en modo lista: al seleccionar uno o varios elementos aparece automaticamente la
  lista vertical completa de acciones (sin boton "Mas"); en modo normal se mantiene la fila.
- Ajustes > Explorar: el contador de repositorios de novela suma los cinco formatos (APK, JS
  LNReader, Mangayomi, IReader y Shosetsu).
- Repositorios: normalizacion compartida (`ExtensionRepoUrl`) con sufijos `index.min.json`,
  `index.json` e `index.pb` sin distinguir mayusculas y limpiando query/fragmento; se conserva la
  URL exacta pegada en copiar y en backups (campo protobuf opcional 6 `sourceUrl`). Los
  restauradores normalizan y reparan filas duplicadas/mal formadas, y la migracion `162f` limpia
  tablas, `repo_source_urls` y repos APK de novela. Los `.pb` de novela se verifican por HTTP
  antes de aceptarse. El dialogo de alta compara por URL canonica.
- URL Module 14.5.0 (1405000): yt-dlp devuelve listas `type=playlist` con todos los videos de un
  post (ExtYomi crea un anime con un episodio por video) y galerias con `images` + `videos`.
  Para X/Twitter se reintenta con `twitter:api=syndication`; si falla, se consulta el endpoint
  publico de metadatos `api.vxtwitter.com` (posts con restriccion de edad y deteccion de medios
  mixtos). ExtYomi pregunta si abrir imagenes o reproducir video cuando el post tiene ambos.
- Solo compilacion y APKs; sin pruebas en la app por indicacion del usuario.

## 0.3.77 - Banda negra al hacer zoom en el lector webtoon

- El `translationY` de `WebtoonRecyclerView` se usaba a la vez para el paneo/zoom y para el
  desplazamiento subpixel del autoscroll. Al hacer zoom hacia fuera (`scale < 1`) el recycler
  necesita una altura mayor (`originalHeight / scale`) y un `translationY` negativo para quedar
  pegado arriba; cualquier arrastre o frame de autoscroll lo sobrescribia con 0 y dejaba una banda
  negra solida en la parte superior (y a veces inferior). Ahora el offset de zoom y el del
  autoscroll se guardan por separado y se combinan en `applyTranslation()`.
- El cambio de altura por zoom se centraliza en `setScaleRate()` (tambien durante las animaciones)
  y la animacion de zoom recalcula la traslacion con la escala actual, evitando saltos al salir o
  entrar de `scale < 1`; `zoomOutDisabled` y el doble toque dejan de dejar alturas incoherentes.
- `WebtoonFrame` avisa cambios reales del viewport (rotacion, pantalla completa, barras del
  sistema) para actualizar `originalHeight` y recolocar el zoom, en vez de conservar la primera
  altura medida.
- Solo compilacion y APK; sin pruebas en la app por indicacion del usuario.

## 0.3.76 - Resolucion rapida, calidades multiples y share con estado

- URL Module 14.4.0 (1404000): la resolucion ya no encadena procesos Python. Mientras yt-dlp
  trabaja se lanza gallery-dl de forma especulativa tras 1.5 s (se cancela si yt-dlp devuelve
  video); si yt-dlp falla, gallery-dl, la pagina HTTP y el respaldo de playlist de yt-dlp corren
  en paralelo. Los timeouts de pagina/playlist bajan y `OpenGraph` usa solo la cabecera HTML.
- Cancelacion real: ExtYomi envia `MSG_CANCEL` con un id de peticion y el modulo mata el proceso
  Python/yt-dlp en curso (`ResolveCancellation`), liberando el worker para reintentos.
- Multiples calidades: el modulo lee el JSON crudo de yt-dlp y devuelve `qualities` con etiquetas
  detectadas (`1080p`, `720p`, `480p`, ...) y una entrada `ONLY AUDIO:` con la mejor pista de
  audio; el campo superior `url`/`audio` se conserva para clientes antiguos. ExtYomi las convierte
  en videos del hoster externo (la 720p preferida se carga primero) y el selector de calidad del
  reproductor permite cambiar entre resoluciones o solo audio.
- Share: dialogo modal mientras se resuelve el enlace o se prepara el archivo, con Cancelar;
  error con Reintentar/Cerrar. Tocar fuera o el boton Atras no descarta el lanzamiento pendiente.
- Galeria: `ExternalShareActivity` abre un descriptor del `content://` mientras el permiso
  temporal sigue vigente y `MainActivity` copia el video/imagen a cache/almacenamiento propio; se
  acaba el "permiso denegado" al abrir el reproductor o al reabrir desde historial. El video
  copiado genera una miniatura JPEG con `MediaMetadataRetriever` y la imagen compartida usa su
  propio archivo como portada.
- Solo compilacion y APKs; sin pruebas en la app por indicacion del usuario.

## 0.3.75 - Actualizador de la propia app restaurado

- Los APK 0.3.72, 0.3.73 y 0.3.74 se compilaron a mano sin `-Penable-updater`, asi que
  `UPDATER_ENABLED` quedo en false y la app dejo de buscar/instalar actualizaciones. 0.3.75 se
  compila con `-Penable-updater` y vuelve el flujo normal (descarga + instalador del sistema).
- Los releases del URL Module (`resolver-v*`) ahora se marcan `--prerelease` desde
  `resolver.yml` y se editaron los ya publicados. Antes podian convertirse en el "latest" de
  GitHub y el actualizador de ExtYomi habria descargado el APK del modulo en vez del de la app.
- Cambiar applicationId/firma no se puede saltar desde el actualizador: Android rechaza instalar
  un APK con otro paquete o firma. Hace falta una instalacion manual unica de la nueva identidad
  (`preview2`); a partir de ahi el actualizador interno funciona con los APK firmados iguales.

## 0.3.74 - Share tolerante a pantallas secundarias

- `MainActivity` vuelve a la raiz con `navigator.popUntilRoot()` antes de pedir la seccion, y
  `HomeScreen.openTab` usa un canal con buffer. Asi compartir funciona aunque el usuario este en
  Ajustes u otra pantalla secundaria y no se queda esperando un collector inexistente.
- Solo compilacion; sin pruebas en la app por indicacion del usuario.

## 0.3.73 - Compartir abre la app en su seccion y nuevas opciones de orden

- `ExternalShareActivity` ya no resuelve ni abre reproductor/lector directamente. Guarda el intent
  original en `ExternalShareRelay`, abre `MainActivity` y termina; la pantalla negra del share
  transparente desaparece. `ExternalSharePlayback` resuelve dentro de la app y devuelve el tipo
  (anime, manga o novela). `MainActivity` abre la seccion correcta (`Tab.AnimeLib`,
  `Tab.Library` o el nuevo `Tab.NovelLib`) y luego lanza el reproductor o el lector; al volver
  queda la pantalla del anime/manga/novela.
- Apariencia > General > Secciones Manga / Anime / Novelas: "Todo" se separa en Todo (anime
  primero), Todo (manga primero) y Todo (novelas primero); se anade Solo novela. Los tres usan
  `defaultIndex` 0/1/2 y el orden real de tabs anime, manga, novela.
- Sin pruebas en la app en esta ronda (indicacion del usuario); solo compilacion y APK.

## 0.3.72 - Posts de imagen de IG/FB, descarga propia sin YTDLnis y miniaturas

- URL Module 14.3.0 (1403000) anade al resolver: seguimiento de redirects/share links con
  `HttpURLConnection` (UA crawler/navegador), reintento de gallery-dl sobre la URL canonica,
  fallback `og:image`/`og:title`, y extraccion de carruseles mixtos con `yt-dlp
  --ignore-no-formats-error`: las entradas sin formatos se devuelven como imagenes usando su
  thumbnail y, si el video del carrusel expone una pista solo-audio, se envia en `audio`.
  Verificado en WSA: `instagram.com/share/...` (imagen de carrusel) y
  `facebook.com/share/p/...` (foto de grupo) abren el lector; antes daban Unsupported URL.
- URL Module descarga por si mismo: incluye el paquete FFmpeg de youtubedl-android y el nuevo
  `MSG_DOWNLOAD` acepta un `ParcelFileDescriptor`; yt-dlp descarga (720p, merge a MP4/WebM) en la
  cache del modulo y copia el archivo al descriptor de ExtYomi. Sin `fd` conserva el handoff
  legado a YTDLnis. ExtYomi crea el archivo temporal, lo importa desde `AnimeDownloader` en la
  cola normal (progreso indeterminado, notificacion) y lo registra en `AnimeDownloadCache`.
  Verificado en WSA sin YTDLnis instalado: "Me at the zoo" quedo descargado en
  `ExtYomi/downloads/ExtYomi externo (OTHER)/Me at the zoo/...webm`.
- Miniaturas: el resolver devuelve `thumbnail`; ExtYomi lo guarda en `ExternalPlaybackInfo` y lo
  usa al crear/actualizar el anime externo (tambien en `getAnimeDetails`), y en galerias usa la
  primera imagen como portada del manga. Verificado en WSA: Historial y pantalla de anime muestran
  la portada real en vez del icono por defecto.
- Limitacion IG: el post de ejemplo expone publicamente `has_audio: false`, un video sin pista de
  audio y `seo_original_audio: null` (GraphQL/web/embed/Instaloader coinciden). Si la app de
  Instagram reproduce musica para una sesion logueada, esa pista no esta en la respuesta publica;
  harian falta cookies de sesion de Instagram. El soporte nuevo cubre el audio solo cuando el
  carrusel si lo publica en sus formatos.

## 0.3.71 - Galerias imagen+audio con gallery-dl, lector multipagina y pausa de musica

- URL Module 14.2.0 (versionCode 1402000) empaqueta gallery-dl 1.32.22 como zipapp Python
  (`resolver/src/main/assets/gallery_dl.pyz`, GPL-2.0) y lo ejecuta con el Python que ya trae
  youtubedl-android. No hay reglas por sitio: si yt-dlp falla (o solo devuelve la pista de audio
  de un slideshow) se invoca gallery-dl, que resuelve imagenes y audio; los enlaces cortos que
  gallery-dl devuelve como mensaje queue se siguen hasta 3 saltos. Protocolo nuevo:
  `{"status":"ok","type":"gallery","title":...,"images":[...],"audio":[...]}`.
- ExtYomi (`ResolvedMedia.images`, `ExternalGalleryStore`, `ExternalImageSource.getPageList`)
  guarda la galeria por URL de pagina original y crea un manga/capitulo oculto con una
  pagina por imagen. Se abre en el lector normal: se verifico en WSA el post de fotos de TikTok
  con 8 imagenes navegables.
- `ExternalGalleryAudioPlayer` reproduce en bucle la musica de la galeria mientras el capitulo
  esta abierto; pausa al perder foco de audio o ir a segundo plano y reanuda al volver. El lector
  muestra el mismo boton Play/Pause del AppBar (reutilizado del TTS) con textos "Pausar musica" /
  "Reproducir musica"; verificado en WSA (pausa abandona foco, reanudar lo vuelve a pedir).
- Enlaces directos de audio (`.mp3`, `.m4a`, `.ogg`, `.opus`, `.flac`, `.wav`, etc.) se reconocen
  como `ExternalUrlKind.AUDIO` y se abren en el reproductor normal.
- `.gitattributes` marca `*.pyz binary`: la primera version del tag `resolver-v14.2.0` salio con
  el zipapp normalizado a LF; se rehizo el tag sobre el commit corregido y el APK oficial se
  verifico (asset 1305069 bytes, `gallery_dl --version` = 1.32.22).
- Verificado en WSA con 0.3.71 (155) + URL Module 14.2.0: compartir
  `https://vt.tiktok.com/ZSGU47G8h/` abre ReaderActivity, muestra la imagen 1 de 8, avanza a la
  imagen 2, y el boton de musica alterna Pausar/Reproducir con foco de audio. El modulo anterior
  14.1.6 no entiende `type=gallery` (muestra error), por lo que hay que actualizarlo.

## 0.3.70 - Descarga externa de vuelta en URL Module/YTDLnis con importacion

- Se revierte el descargador nativo para episodios externos: esos CDN no los maneja bien
  ExtYomi. `AnimeDownloadManager.downloadEpisodes` vuelve a mandar el enlace al URL Module, pero
  ahora usa `ExternalPlaybackInfo.sourceUrl` (la pagina original) en vez de la URL CDN resuelta,
  que era la que hacia fallar a YTDLnis.
- Tras el handoff, ExtYomi vigila la carpeta publica de YTDLnis (`Download/YTDLnis`) y, cuando
  aparece el archivo final estable, lo copia a su carpeta de descargas, crea el `.nomedia`, lo
  registra en `AnimeDownloadCache` y borra el original. Asi el episodio queda como descargado en
  ExtYomi. Limitacion: si el usuario cambio la carpeta de YTDLnis, la importacion no encuentra
  el archivo (la descarga en YTDLnis si ocurre).
- Enlaces de fotos/audio (p. ej. TikTok `/photo/...`) siguen sin soporte porque yt-dlp devuelve
  Unsupported URL. Se evalua un modulo de imagenes aparte (gallery-dl) y audio en el lector de
  manga; no implementado en esta version.

## 0.3.69 - Compartir URL, fotos locales y descarga externa nativa

- `ExternalShareActivity` resuelve enlaces de pagina compartidos con `ExternalResolverClient`
  (antes solo aceptaba media directa y decia que faltaba el modulo aunque estuviera instalado).
  Convierte el resultado en la misma entrada oculta de historial y abre el reproductor.
- Las imagenes compartidas se copian a `files/shared_images` y se abren como `file://`; el lector
  usaba `HttpPageLoader` y OkHttp rechaza `file://`. `ExternalImageSource.getImage` lee el archivo
  local (o `content://`) y devuelve la respuesta en memoria; `DataSaver` no comprime URIs locales;
  `prepareShared` tolera MIME nulo. Verificado con captura: la imagen compartida se muestra.
- La descarga de episodios externos vuelve al descargador nativo de ExtYomi (se elimina el
  handoff a YTDLnis en `AnimeDownloadManager.downloadEpisodes`): se registra en la cola de
  descargas, usa `Video.headers` (Cookie/Referer), `audioTracks` y FFmpeg para muxear; ya no
  depende de pasar una URL directa a YTDLnis ni deja la descarga fuera de ExtYomi.
- Nuevo APK 0.3.69 (153) firmado con la clave nueva `preview2`; probado en WSA: compartir URL
  de TikTok resuelve con URL Module 14.1.6 y reproduce; compartir foto la muestra en el lector.

## 0.3.68 - Nueva identidad (firma + preview2) y URL Module 14.1.6

- Play Protect mantenia marcado el paquete/firma anterior; se genera una clave nueva y se
  actualizan los secrets `KEYSTORE_*` del repo Preview. El preview pasa a
  `applicationIdSuffix = ".preview2"` (`com.pepethecarton17.extyomi.preview2`) y versionCode 152.
  La clave nueva esta en `C:\Users\1784f\.extyomi\extyomi-preview-2026.p12` con su credencial
  local; fingerprint SHA-256 `b79a51a79bad4ac6194842babb9feb93a8db5e1a64327e3974e0986e2e4bf954`.
- URL Module 14.1.6 (1401008) se firma con la clave nueva, usa `@mipmap/ic_local_source` (icono
  de fuente local de ExtYomi) y vuelve al sistema normal de instalacion de extensiones: se
  elimina el bypass a navegador/Shizuku y el forzado deja de ser especial. `Module_Extension`
  actualiza `repo.json` al fingerprint nuevo; hay que desinstalar el 14.1.5 viejo (firma
  distinta) antes de instalar el 14.1.6.
- `ResolverActivity.openExtYomi` reconoce `com.pepethecarton17.extyomi.preview2`.
- Verificado en WSA con 0.3.68 (preview2) + URL Module 14.1.6: el servicio enlaza con la firma
  nueva, TikTok resuelve y reproduce, compartir foto abre el lector sin crash, y el APK del
  modulo muestra icono propio (`application-icon`).

## 0.3.67 - URL Module sin instalador de la app, fotos y playback 14.1.5

- Se restaura el instalador por defecto y `REQUEST_INSTALL_PACKAGES`/`REQUEST_DELETE_PACKAGES`.
  El URL Module ya no lo instala el instalador de paquetes de ExtYomi (eso disparaba Play
  Protect al convertirlo en extension): con Shizuku se instala por shell; si no, el APK se abre
  en el navegador para instalarlo manualmente. El resto de extensiones sigue usando el
  instalador elegido (Clasico, PackageInstaller, Shizuku o Private).
- `ExternalShareActivity` usa `Theme.Translucent.NoTitleBar` en vez de `Theme.NoDisplay`: en
  Android 15 una actividad sin UI debe llamar `finish()` antes de completar `onResume`, y la
  copia de la imagen compartida es asincrona. Corrige el crash al compartir fotos; videos y
  URLs ya terminaban en `onCreate`.
- URL Module 14.1.5 usa la misma seleccion de formatos que el reproductor de YTDLnis
  (`-S res:720,+proto:m3u8`): Facebook/Instagram devuelven el par DASH video+audio (sus MP4
  progresivos dan HTTP 500) y ExtYomi anade el audio como pista externa (`audio-add`). Las
  cookies de la sesion de yt-dlp se reenvian en el header `Cookie` para TikTok (sin ellas el
  CDN da 403).
- Verificado en WSA con 0.3.67 (151) y URL Module 14.1.5: compartir foto abre el lector sin
  crash; TikTok reproduce con cookie; Facebook e Instagram reproducen con pista de audio
  externa (Tracks loaded audio=2 / aid=1).

## 0.3.66 - Compartir imagenes

- `ExternalShareActivity` acepta `image/*`: copia la imagen compartida (`content://`) a
  `files/shared_images` antes de que termine el grant y la abre como capitulo de una pagina
  de `ExtYomi imagenes`. Tambien acepta URLs de imagen compartidas como texto.
- Si el resolutor no existe como paquete (se instalo en privado), el flujo de Ajustes/URL borra
  la copia privada y refresca el gestor; al abrir Extensiones se instala como paquete con el
  instalador del sistema. PRIVATE sigue intacto para las demas extensiones.
- El boton de descarga existente de un episodio externo envia la URL al modulo URL; el modulo
  arranca YTDLnis con `BACKGROUND`/`quick_download`, que descarga con su yt-dlp/FFmpeg y se
  cierra sin dialogo. No hay UI nueva en ExtYomi ni se abre la UI de YTDLnis. Si YTDLnis no
  esta o el handoff falla, se usa el descargador normal de ExtYomi.

## 0.3.65 - Instalacion real del resolutor

- El indice del repo de anime se pedia con cache HTTP y seguia sirviendo 14.1.0; el APK
  descargado era el viejo/corrupto y el instalador del sistema fallaba con "Invalid offset".
  El indice se pide con cache-buster y el APK del resolutor lleva nombre versionado
  (`extyomi-resolver-14.1.1.apk`) para no reutilizar la descarga vieja.
- Si el instalador de extensiones esta en PRIVATE, el resolutor se fuerza al instalador del
  sistema: es una extension con servicio bound y no puede cargarse en privado. PRIVATE sigue
  disponible para las demas extensiones.
- La distribucion pasa a `PepeTheCarton17/Module_Extension` como `URL Module` 14.1.2. Antes de
  anadir el repo nuevo se borra el viejo `resolver-repo`; ambos usan la misma firma y el gestor
  rechazaria el nuevo por fingerprint duplicado.
- El manifest no cambia; no tiene componentes del instalador de modulo.

## 0.3.64 - Resolver como extension, sin instalador propio

- Se mantiene el instalador privado tal como estaba. No era la causa: ya existia antes del
  resolutor y no daba el aviso. Retirarlo fue un error; se revierte.
- La regresion era el flujo del resolutor: ExtYomi descargaba el APK y lo instalaba como
  modulo. Ahora no hay ninguna instalacion de APK del resolutor desde la app.
- El repo del resolutor servia un APK corrupto: `* text eol=lf` normalizaba el APK como texto
  al hacer `git add`. `.gitattributes` marca `*.apk`, `*.p12`, `*.jks` y `*.keystore` como
  binarios, y se repone el APK universal 14.1.1 valido.
- El resolutor deja de descargarse como APK en el navegador. Ajustes y el dialogo de URL abren
  la pestana de extensiones, anaden el repo si falta y el gestor de extensiones lo instala con
  el instalador del sistema. El manifest no conserva componentes del antiguo instalador de
  modulo: solo quedan REQUEST_INSTALL_PACKAGES (extensiones), el permiso BIND y la visibilidad
  del paquete del resolver, necesarios para enlazar el servicio.

## 0.3.63 - Play Protect y autoactualizacion de yt-dlp

- Correccion del diagnostico anterior: el bloqueo de Play Protect al instalar ExtYomi 0.3.61
  ("puede instalar aplicaciones daninas sin tu permiso") no era el permiso de extensiones ya
  concedido ni una diferencia de manifest con el otro fork. 0.3.61 declaraba
  UPDATE_PACKAGES_WITHOUT_USER_ACTION; 0.3.62 lo elimino y el APK final ya no lo lleva. Play
  Protect decide en la nube por paquete y firma, asi que puede mantener el veredicto aunque el
  permiso desaparezca; no es el sistema de extensiones.
- Los instaladores de extensiones de manga y anime ya no piden USER_ACTION_NOT_REQUIRED. Una app
  normal no puede instalar en silencio de todos modos, y esa peticion refuerza la descripcion de
  "instalar sin tu permiso". Se mantiene REQUEST_INSTALL_PACKAGES, necesario para las extensiones.
- El resolutor 14.1.1 actualiza yt-dlp automaticamente cuando la version instalada falta o tiene
  mas de 30 dias; los fallos se reintentan cada 6 h. Antes solo se actualizaba con el boton del
  modulo, por eso los enlaces fallaban por version antigua de yt-dlp.
- El enlace de descarga del modulo apunta al APK universal de `resolver-repo` en `main`.
- Verificado con los APK publicados: 0.3.61 declara UPDATE_PACKAGES_WITHOUT_USER_ACTION y
  0.3.62 no. En WSA, tras borrar los datos del resolutor 14.1.1, el primer resolve actualiza
  yt-dlp de `null` a `2026.12.12` y el servicio responde; el error de Vimeo es del sitio (pide
  login), no del modulo.

## 0.3.60 - Descargar el video externo con YTDLnis

- Las entradas externas de Historial (URL reproducida o vídeo compartido) muestran un botón de
  descarga. ExtYomi no descarga con FFmpeg: entrega la URL a YTDLnis (`com.deniscerri.ytdl`), que
  sigue siendo el único responsable de las descargas.
- Si YTDLnis no está instalado, se ofrece instalarlo desde su release de GitHub. La reproducción
  sigue siendo de ExtYomi; el módulo de resolución solo extrae la URL.
- Se corrige el reply del módulo (`replyTo` se leía después de reciclar el `Message`), por lo que
  los errores de resolución ya llegan al diálogo en vez de esperar 90 s.

## 0.3.59 - Cliente del modulo de resolucion externa

- ExtYomi bindea al servicio de `ExtYomi Resolver` (APK GPL-3.0 separado) cuando la URL no es
  video/imagen/EPUB directo. El modulo usa yt-dlp y devuelve una URL reproducible con cabeceras;
  ExtYomi la mete en el mismo reproductor e historial que los videos externos.
- El dialogo Reproducir URL muestra "Descargar modulo" si no esta instalado y abre el instalador
  del sistema; el modulo se puede descargar e instalar desde Ajustes > Reproductor > Avanzado,
  donde tambien se ve la version instalada.
- El modulo se distribuye aparte para no mezclar GPL-3.0 (yt-dlp/Python/FFmpeg) con el codigo
  Apache-2.0 de ExtYomi. Sin modulo, la app mantiene el aviso generico, sin reglas por sitio.
- Se declara visibilidad del paquete y el permiso de firma del servicio; el APK del modulo debe
  estar firmado con la misma clave que ExtYomi Preview.

## 0.3.58 - Sin l��gica por sitio en Reproducir URL

- Se elimina todo el c��digo y los textos espec��ficos de YouTube (y la WebView). Cualquier enlace
  que no sea v��deo/imagen/EPUB directo se trata igual: necesita el m��dulo gen��rico de resoluci��n.
  No hay nombres de redes ni reglas por dominio en la app.
- Se a��ade `.sdd/external-player-support.md` con el parche exacto que deben llevar Nekoyomi,
  Animiru, Animetail, AniZen y Aniyomi para listar ExtYomi en su preferencia de reproductor
  externo: esas listas son cerradas y no se pueden modificar desde el APK de ExtYomi.

## 0.3.57 - EPUB al lector de novelas

- Las URLs `.epub` se descargan al cachǸ, se importan a la fuente local de novelas ya existente y se
  abren en el lector de novelas normal. As�� conservan el layout de texto, TTS, historial y la
  biblioteca de novelas. La novela queda como entrada local reutilizable.
- El di��logo ya enruta por contenido: v��deo → anime, imagen → manga, EPUB → novela; YouTube y
  pǭginas no soportadas mantienen su aviso.
- Se a��ade un bot��n "Pegar" al campo de URL (WSA no mostraba el men�� de pegado de Compose).
- YouTube deja de abrir la WebView sin avisar: muestra que necesita el m��dulo yt-dlp. No se
  presenta la WebView como si fuera el reproductor de anime.

## 0.3.56 - Reproducir URL desde Mǭs

- Se quita el bot��n flotante de los inicios. La entrada vive ahora en Mǭs, debajo de
  "Ajustes del reproductor" ("Reproducir URL"), como el resto de apartados.
- V��deo → reproductor de anime con entrada en Historial. Imagen → fuente interna de una pǭgina
  y lector de manga real (zoom, historial, compartir y descarga). La entrada se reutiliza al
  repetir la misma URL.
- YouTube: el embed `youtube.com/embed/...` devolv��a el Error 153 dentro del WebView. El di��logo
  abre ahora la pǭgina m��vil normal de YouTube como puente; puede mostrar anuncios. La ruta sin
  anuncios sigue siendo el m��dulo yt-dlp. EPUB todav��a no se enruta al lector de novelas.

## 0.3.55 - Pegar una URL desde Inicio

- Bot��n flotante de enlace en el inicio mejorado, el feed cl��sico, la pǭgina Inicio de Explorar y
  el inicio de las apps generadas. Abre un di��logo para pegar una URL.
- V��deo directo: crea/reutiliza la entrada oculta de `ExtYomi externo`, la abre en el reproductor
  normal y queda en el historial de anime. Imagen: visor a pantalla completa con zoom. YouTube:
  se abre el reproductor embebido en WebView (provisional; el m��dulo yt-dlp sigue pendiente).
  Otras pǭginas muestran el aviso de enlace no soportado.
- El di��logo no aparece si no se usa; el bot��n queda por encima de la barra de navegaci��n.

## 0.3.54 - El v��deo externo no pasa por la cach�� local

- El proxy de cachǸ de v��deo se salta para la fuente `ExtYomi externo`. Google Storage (y otros
  hosts) respond��an 403 a la petici��n loopback del proxy, as�� que el reproductor se quedaba en
  00:00 con un spinner. Ahora mpv abre la URL compartida directamente.
- Si un v��deo externo falla, ya no se busca el mismo t��tulo en las extensiones: antes abr��a un
  episodio no relacionado. El fallback entre fuentes solo aplica a fuentes de anime reales.

## 0.3.53 - El hero no se expande mientras el reproductor carga

- El reparto 50/50 del hero ancho se activa en cuanto mpv carga el primer fotograma y se mantiene
  al pausar. Antes de cargar, la portada conserva todo el hero; en cuanto el reproductor empieza a
  mostrar imagen, la portada se acopla a la mitad libre y ya no invade el area del reproductor.
- La portada de esa mitad sigue con `ContentScale.Crop`, as�� que su altura coincide con la del
  reproductor.
- Incluye el reproductor externo de 0.3.52 y corrige la posici��n de reanudaci��n: los forks de
  Aniyomi env��an segundos, tambiǸn en v��deos de mǭs de 2 h; antes se confund��an con milisegundos
  y el v��deo empezaba cerca del minuto 10.

## 0.3.52 - ExtYomi como reproductor externo (URL directa)

- `PlayerActivity` es exportado y acepta `ACTION_VIEW` con `video/*`, HLS/DASH, `http(s)`,
  `content://` y `file://`. Tambi��n hay una entrada clara en el men�� Compartir de Android
  ("ExtYomi") para enlaces `text/plain` y archivos de v��deo.
- El contrato es el de Aniyomi y sus forks (Animiru, Nekoyomi, Animetail, AniZen): URL + `title`,
  `position`, `headers`, `subs`, `subs.name`, `return_result`. Se guardan las cabeceras y los
  subt��tulos para que el mismo enlace siga funcionando al reabrirlo desde el historial.
- Cada URL compartida crea o reutiliza una entrada oculta con la fuente interna `ExtYomi externo`
  y un episodio. As�� el reproductor normal, el historial de anime y la cola de descargas existentes
  funcionan sin un segundo reproductor. La entrada se puede abrir desde Historial para descargar
  el v��deo con el bot��n normal de la pantalla de detalle.
- Al terminar, el reproductor devuelve `position`, `duration` y `end_by` a la app de origen.
- L��mite de esta fase: solo URL directas de v��deo/HLS. Los enlaces de p��ginas (YouTube, etc.)
  necesitan el m��dulo yt-dlp, que se har�� en una fase aparte con su descarga opcional desde
  Ajustes > Reproductor > Avanzado.
- Para que aparezca en Animiru/Nekoyomi/Animetail/AniZen hay que elegir "Ninguno" como reproductor
  externo en esa app y escoger ExtYomi en el selector de Android; sus listas de paquetes son
  cerradas y no se pueden modificar desde ExtYomi.

## 0.3.51 - Buscar desde Inicio y portada a toda la altura

- Re-tocar Explorar mientras se ve el Inicio abre el buscador del propio feed; en Fuentes,
  Extensiones y Migrar abre la búsqueda global del medio actual (anime, manga o novela) en vez de
  abrir siempre la de anime. En modo agrupado, la selección anime/manga/novela se comparte entre
  los tres grupos.
- Re-tocar el Inicio (icono de casa) abre igualmente el buscador del feed. Los ajustes del feed
  siguen en el icono de rueda de la barra superior.
- El banner del hero usa `ContentScale.Crop` en la mitad libre: los banners de AniList son tiras
  de ~4.75:1 y con `Fit` dejaban franjas vacías arriba y abajo junto al reproductor 16:9. Al
  ocupar toda la altura, el arte y el vídeo quedan alineados.
- El degradado del hero con vídeo oscurece el lado del título (izquierda) y deja limpio el borde
  que toca el reproductor, en vez de fundir el banner hacia el vídeo.

## 0.3.50 - Banner en la mitad libre y audio externo seleccionado

- Se revierte la tarjeta de 0.3.49: el reproductor vuelve a su mitad de altura completa a la
  derecha (50/50). El banner se mueve a la mitad izquierda con `ContentScale.Fit`, así se ve
  entero dentro del área libre en vez de recortarse.
- El alto del hero vuelve a calcularse para que la mitad libre sea 16:9; con solo el banner se
  mantiene a todo el ancho.
- Audio del hero: las pistas externas se añaden con `select` (la primera), no `auto`; antes se
  añadían pero mpv seguía usando la pista embebida vacía (`audio=eof`), por eso no sonaba.

## 0.3.49 - Banner completo y vídeo como tarjeta

- El banner ya no se divide ni se recorta: ocupa siempre todo el hero. El preview del reproductor
  es una tarjeta 16:9 en la esquina derecha (38% del ancho en pantallas grandes, 52% arriba en
  móvil), superpuesta sin tocar el resto del arte.
- Al pausar, la misma copia a pantalla completa tapa el fotograma congelado; la tarjeta sigue
  adjunta para reanudar sin recrear mpv.
- Mismo `HeroVisual` para inicio mejorado y feed clásico, y para ambos tamaños de pantalla.
- Se mantiene el arreglo de la bolita del seekbar (0.3.48) y las pistas de audio externas.

## 0.3.48 - Banner 16:9 y audio externo en el hero

- La mitad libre del hero (50%) ahora mide 16:9: el banner se ve completo dentro de ella y el
  vídeo 16:9 ocupa la otra mitad sin recortes. El alto del hero se calcula desde el ancho, no es
  fijo.
- El hero añade las pistas de audio externas del vídeo (`audio-add`) que antes solo usaba el
  reproductor completo; debería recuperar el sonido en fuentes con audio separado (TioAnime,
  StreamWish/Voe, etc.).
- La portada sola sigue a todo el ancho con el degradado izquierda→derecha.

## 0.3.47 - El banner no se recorta en el hero

- El banner se dibuja a todo el ancho detrás del reproductor, sin reducirse a una copia
  recortada al 45%. Con el reproductor activo, éste cubre el lado derecho y se ve la parte
  izquierda del mismo banner; al pausar, una copia del mismo banner tapa el fotograma congelado.
- Reparto 50/50: el vídeo 16:9 a altura completa y el banner conservan su proporción sin
  convertirse en una tira estrecha.
- El degradado sigue siendo izquierda→derecha con solo el banner y derecha→izquierda con el
  reproductor, en inicio mejorado y en el feed clásico.

## 0.3.46 - Hero de un solo banner

- Banner único (arte ancho, no póster): con el reproductor activo, el vídeo queda pegado a la
  derecha (55%) y el banner ocupa todo el ancho/alto restante (45%) con `ContentScale.Crop`, sin
  fondo desenfocado ni segunda imagen. Sin reproductor, el mismo banner ocupa el hero completo.
- El degradado cambia de dirección: con solo el banner, izquierda a derecha (oscuro a
  transparente, como la primera versión del inicio mejorado). Con el reproductor, derecha a
  izquierda sobre el banner, hacia el vídeo.
- Mismo diseño en inicio mejorado y en el feed clásico.
- Banner del hero: en pantallas grandes se usa el de AniList y como respaldo el del extension
  (normalmente el backdrop de TMDB); en móvil se usa primero el del extension y AniList como
  respaldo. El póster queda solo como último recurso si no hay ningún banner.

## 0.3.45 - Inicio: categorías, búsqueda y fuentes

- Las categorías (Todo/Anime/Manga/Películas/Series/Populares/Recientes) usan `FilterChip` en
  ambos estilos y quedan debajo de Destacados; en RECIENTES/POPULARES, que no tienen hero, siguen
  arriba. Se eliminó el divisor del estilo Nekoyomi (la línea blanca bajo las pestañas).
- Las categorías se ocultan mientras la búsqueda está activa en el inicio mejorado.
- El botón Atrás cierra la búsqueda en lugar de salir a Biblioteca/Anime, tanto en el feed clásico
  como en el mejorado y en la búsqueda de extensiones.
- El inicio muestra el cargador mientras la primera actualización sigue en curso; el mensaje de
  "sin fuentes" solo aparece cuando ya terminó. Si los gestores de extensiones terminan de cargar
  después de ese primer intento, se reintenta una vez automáticamente.
- Hero: al pausar se conserva la misma portada (ya no cambia al banner) y vuelve el desvanecido
  horizontal del inicio mejorado sobre la portada a todo el ancho.
- AVIF probado con una foto real y un AVIF animado convertido de un MP4 real (Big Buck Bunny):
  portada, capítulo de una página, capítulo en carpeta y episodio animado se reproducen.
- Al llegar al final, el reproductor fija la posición en la duración completa (antes un AVIF de
  3 s terminaba mostrando 2/3 y uno de 8 s mostraba 7/8 por el `time-pos` entero de mpv).

## 0.3.44 - AVIF en la fuente local, hero y colores

- Hero: con el preview reproduciendo, la portada ocupa el panel izquierdo completa
  (`ContentScale.Fit`) sobre su propio fondo desenfocado y el reproductor queda a la derecha. Al
  pausar o sin preview vuelve la portada normal a todo el hero y la portada tapa el fotograma
  congelado, que ya no se superpone.
- Apariencia: "Color de iconos" y "Color de texto" son dos ajustes independientes, ambos con
  rueda de color y campo hex (`#FF00FF`). El color de texto sobrescribe `onSurface`,
  `onBackground` y `onSurfaceVariant`.
- `ImageUtil.isImage` compara la extensión sin distinguir mayúsculas; AVIF ya estaba en
  `ImageType` y en el decodificador de Coil.
- Manga local: un archivo de imagen suelto (AVIF, JPG, PNG, WebP…) se acepta como capítulo de una
  página (`Format.Image` + `SinglePageLoader`). Se excluyen `cover`, `background` y `thumbnail`.
- Anime local: los `.avif` se listan como episodios (AVIF animado = secuencia AV1); se excluyen
  las imágenes de portada/fondo/miniatura. Un AVIF estático como episodio será un vídeo de un
  frame, así que se recomienda usar AVIF animado para episodios.
- Portadas de anime, manga y novelas: el mismo camino `ImageUtil`/Coil ya reconoce AVIF; se
  mantiene sin cambios.

## Verificado en WSA (0.3.42)

- StreamWish/Voe HLS y MP4 directo reproducen con video y audio con mpv-android-lib 0.1.16 /
  FFmpeg 9. El flood de `Invalid NAL unit size` de FFmpeg 7.1 desaparecio y no hubo crashes
  nativos.
- Se vio un `Invalid NAL unit size` aislado al cambiar de servidor y un `audio=eof` momentaneo al
  hacer seek sobre el audio externo de Voe; el video siguio. Vigilar si reaparece el salto al final.
- Pendiente de probar: PiP y hero preview de Inicio tras cerrar el reproductor.
