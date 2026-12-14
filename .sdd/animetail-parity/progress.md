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
