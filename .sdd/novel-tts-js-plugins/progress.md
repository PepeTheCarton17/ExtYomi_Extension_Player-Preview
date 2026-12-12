# Novel TTS + external novel repos — progress ledger

Branch: feature branches per release (currently `fix/preview-0.3.10`); Preview only, never stable/main.

Versioning rule: stay on `0.3.x` until `0.3.99`, then bump the minor to `0.4.0`;
`versionCode` increases by one on every release.

## Scope
- TTS module for novels: system TTS engine (HayaiTTS recommended for offline neural voices),
  paragraph highlight, resume position, selection actions, TTS settings tab, auto-scroll coupled.
- LNReader-compatible JavaScript novel plugins: repo catalog, install/update/uninstall, source
  registration, browse/search/details/chapters/text.
- Mangayomi JavaScript and IReader Kotlin/JS bundle runtimes, plus native Shosetsu Lua extensions.
- APK-compatible repos (Tsundoku, NovelSourcery) remain supported.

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

## 0.3.10 (Mangayomi real + TTS/AniSkip)
- Mangayomi JavaScript runtime: `MangayomiPluginRuntime` provides `MProvider`, `Client` and
  `Document` over the shared cheerio/fetch bindings; `MangayomiPluginSource` maps
  popular/latest/search/details/chapters/text. `novel_index.json`/`index.json` repos are parsed
  with `MangayomiRepositoryDocument`; LNReader and Mangayomi repos are stored separately and
  labelled in Novel extension repos. Default/recommended repos were removed.
- LNReader/Mangayomi sources tagged `all`/multi no longer disappear from Sources: the enabled
  language filter keeps `lang == "all"`, so the language also appears in the filter sheet.
- Installed JS plugins show a per-plugin load error instead of disappearing silently.
- TTS: HayaiTTS is used automatically when installed (explicit System choice is preserved through
  a sentinel), and speed/pitch/engine/voice/language changes re-apply to the current chunk while
  playing. Language fallback and voice/locale matching stop the old Microsoft voice from sticking.
  Per-utterance queue uses QUEUE_ADD between chunks to remove the click at paragraph boundaries.
- Per-novel translation: the reader setting still uses the series key; when the novel has no DB
  id yet it falls back to its URL, so the section is available for JS/Mangayomi results too.
- AniSkip: waits up to 15 s for mpv to report duration (it used to query too early and get null),
  runs network calls on IO, parses AniList idMal as JSON, accepts `mixed-ed`, and falls back to the
  episode name for unknown episode numbers.
- Restored the three legacy intro-skip switches in the player settings (Enable skip intro,
  Enable auto skip, Enable Netflix style); they write the per-type opening/ending modes.

## 0.3.11 (Hayai voices + AniSkip)
- La selección de voces existente carga las voces de HayaiTTS: el loader fija el locale antes de
  leer `TextToSpeech.voices` y reintenta brevemente, en vez de mostrar el selector vacío.
- HayaiTTS se puede descargar e instalar desde el propio ajuste (APK oficial) y, ya instalado,
  aparece “Gestionar voces de HayaiTTS” dentro del selector para bajar más voces.
- AniSkip: el planner se reinicia al cargar archivo/calidad y al fusionar los tiempos, así no marca
  el capítulo como saltado antes de tener los stamps; se reintenta sin `episodeLength` cuando una
  calidad devuelve vacío. El salto automático vuelve a ejecutarse con el modo AutoSkip.

## 0.3.12 (plugins en Extensiones)
- La pestaña de Extensiones de novelas incluye una sección “Plugins JS” al final con
  instalar/actualizar/activar/desactivar/desinstalar, usando el mismo buscador y filtro de idiomas.
- Los metadatos de plugins instalados con repos/código http antiguos ya no se descartan al leerlos;
  solo las instalaciones nuevas exigen HTTPS. Esto evita que un plugin instalado desaparezca de
  Fuentes sin explicación.
- Los repos de raw.githubusercontent/jsDelivr se muestran como `owner/repo` en vez del host.

## 0.3.13 (IReader, Shosetsu, TTS, WebView y AniSkip)
- **IReader real**: repos `js/js-index.min.json`, bundle `sources-bundle.js`, runtime que llama
  `initFunction()` y usa `SourceBridge` (`getPopular/getLatest/search/getBookDetails/getChapters/
  getContentText`). Sin tratarlo como APK ni como local.
- **Shosetsu real**: repos `index.json` con `scripts`/`libraries`, runtime LuaJ con el API de
  Shosetsu (`Require`, `GETDocument`, jsoup `Document`/`Element`, `NovelInfo`, `NovelChapter`,
  `Listing`, `map`/`mapNotNil`, `AsList`, filtros, `dkjson`, builders HTTP, `NovelStatus`/`ChapterType`
  reales) y source que mapea listados/búsqueda/detalles/capítulos/texto. Librerías `lib/<name>.lua`
  se cargan del repo y las peticiones adjuntan cookies del WebView.
- Plugins en Extensiones: la sección usa las mismas filas `BaseBrowseItem`, espaciado e iconos con
  recorte/placeholder que las extensiones nativas y el icono real del repo; el label pasa a “Plugins”.
  Sources usa ese mismo icono.
- HayaiTTS/VoxSherpa: se elige una voz realmente instalada antes de exigir `setLanguage`; si el
  motor cambió/desapareció, se cae al motor disponible en vez de fallar con “idioma no instalado”.
- Fuentes de plugins: WebView y “abrir sitio” usan `siteUrl` del plugin (no `HttpSource`).
- Errores de browse de plugins se propagan para que la pantalla muestre reintento en vez de una
  lista vacía.
- AniSkip: si no hay tracking, busca el MAL id por título; reintenta sin `episodeLength` también
  cuando la calidad devuelve una lista vacía; `disableAniSkipOnChapters` por defecto es false.
- Hero: la superficie mpv se mantiene invisible hasta que el preview carga, en vez de tapar el
  póster con un surface negro en móvil/WSA.
- Carpetas: todos los creadores usan `ensureDirectory`, se eliminan duplicados numerados vacíos y
  se reutiliza la carpeta real cuando el proveedor SAF responde `name (1)`.

## 0.3.14 (Shosetsu release + WebView/TTS)
- **LuaJ/R8**: se conservan todos los miembros de `org.luaj.**`; el release ya no falla con
  `Bit32Lib$Bit32LibV has no zero argument constructor` al abrir un plugin Shosetsu.
- **Repos Shosetsu mal guardados**: el formato se detecta por el contenido (`scripts`/`libraries`),
  no solo por la etiqueta persistida; un repo guardado como Mangayomi se migra y lista sus plugins.
  Un enlace de GitHub se prueba también contra `raw.githubusercontent.com` (`main`/`master`).
- **WebView**: se eliminó el interceptor OkHttp que duplicaba redirects, perdía POST/DNS y rompía
  la navegación normal; `shouldOverrideUrlLoading` ya no carga dos veces cada URL.
- **TTS WSA/Hayai**: el servicio ya no crea el motor del sistema antes de recibir el configurado;
  al cambiar motor o idioma se borra la voz anterior; si no hay voz del idioma, se usa una voz
  instalada antes de mostrar el error, y se reintenta mientras el motor publica sus voces.

## 0.3.15 (Cloudflare y nombres)
- Los errores de Cloudflare en plugins Lua/JS se muestran como “El sitio pide una verificación de
  Cloudflare. Abre el WebView…”, en vez de `LuaError: ... Fallo al evitar Cloudflare`.
- Los errores `LuaError`/`NovelPluginException` se muestran sin el prefijo técnico.
- Un capítulo vacío muestra el error real en el lector en vez de `(empty)`.
- Los archivos generados usan `extyomi_*` (`extyomi_crash_logs.txt`, `extyomi_update_errors.txt`,
  `extyomi_restore_error.txt`, `extyomi_library.csv`).
- **VoxSherpa**: botón para instalar desde Play Store y abrir su gestor de modelos; ExtYomi lo
  detecta como motor TTS estándar. Los pesos se descargan dentro de VoxSherpa (almacenamiento
  privado), no se empaquetan en ExtYomi.

## 0.3.16 (traducción global y orden TTS)
- Traducción automática global en la configuración del visor, activa por defecto. La serie puede
  sobrescribirla (encendida/apagada) y el idioma sigue siendo por novela.
- El botón manual “Traducir capítulo” vuelve al menú de desbordamiento del lector, sin ocupar la
  barra superior en móvil.
- TTS: orden Idioma → Voz → Velocidad/Tono.
- Feed: cada categoría se genera por tipo (anime/manga/novela) con las categorías que esa fuente
  soporta; las filas por extensión conservan su contenido pero ya no muestran “de todo lo
  disponible”, solo el nombre de la extensión.
- Hero: empieza a resolver el preview al aparecer el hero (sin esperar todo el refresh), adjunta
  libmpv antes de tener la URL y compite hasta 6 hosters (incluidos lazy) con timeout escalonado;
  si ninguno sirve, deja un warning con el número de candidatos.
- Almacenamiento: ya no se reintenta borrar en cada acceso una carpeta SAF fantasma
  (`downloads (1)`); la limpieza ocurre al iniciar y al crear un duplicado vacío.

## 0.3.17 (texto de filas de extensión)
- Las filas por extensión del feed muestran solo el nombre de la extensión: se eliminó el subtítulo
  “de todo lo disponible”. Las filas de categoría y de formato no cambian.

## 0.3.18 (hero táctil, biblioteca y tiras)
- Hero: capa Compose sobre el surface de libmpv para pausar/reanudar desde el lado derecho y
  mantener el long-press; el surface nativo ya no se queda los toques.
- Feed: las tarjetas marcan con el mismo bookmark de Browse las series que ya están en biblioteca,
  tanto en el feed global como en los standalone.
- Tiras horizontales: reintentan la página siguiente cuando una carga añade cero/una tarjeta y
  siguen paginando mientras lleguen cartas nuevas, aunque la fuente informe mal `hasNextPage`.
  Recomendados de standalone ahora también pagina.
- Standalone: las secciones base cargan en paralelo, las categorías aparecen progresivamente, se
  limitan a 8 filas y la caché guarda categorías, “Todo” y la paginación. El inicio deja de esperar
  a decenas de géneros.

## 0.3.19 (Inicio mejorado, standalone y salto de introducción)
- Inicio mejorado (fase 1): presentación editorial del Home activable en ajustes; reutiliza el mismo
  estado, hero, biblioteca y paginación.
- Standalone: Populares/Recomendados respetan los interruptores, revelan la página siguiente al
  llegar y auto-paginan. Si la fuente no tiene populares, se usa su catálogo/búsqueda o AniList.
- Salto de introducción: el capítulo tipado gana a un shim sin tipo con el mismo inicio; el botón
  usa el último capítulo mostrado si la posición cae en un shim. Ending sin cambios.
- Ajuste visible renombrado a “Inicio mejorado”.

## 0.3.20 (Inicio mejorado: hero, Populares y caché)
- Feed: la primera fila de anime, manga y novela se pinta en paralelo con el descubrimiento de
  filtros; el resto se añade progresivamente. `Filter.Select` también aporta categorías y se puede
  aplicar como filtro. Soporte de categorías unificado por nombre normalizado.
- Caché: solo se guarda un refresco completo (con recorte de 45 s), se conservan 24 filas/60 páginas
  y se invalida al cambiar las fuentes del feed. Un refresco parcial o cancelado ya no se cachea.
- Hero: reanuda el episodio sin terminar, avanza al siguiente si terminó y refresca la lista de un
  anime en emisión (con enfriamiento). Si la fuente/hoster falla, prueba las siguientes extensiones
  activas e invalida la caché del episodio; el preview avisa al Home y este reintenta.
- Preview inline: salta apertura/mixed opening/recap con AniSkip sin depender de los ajustes del
  reproductor; el long-press conserva los ajustes normales del player.
- Populares: orden por nota numérica descendente (no valorados al final), refresco único al entrar
  con la lista vacía, estado vacío dentro del pull-to-refresh y sin arrastrar el género de
  Recomendados en páginas 2+.
- Géneros: la pantalla muestra solo las fuentes que anuncian la categoría, compartiendo el modelo
  del Home.
- Tests: selección de episodio del hero (reanudar, siguiente, emisión, sin historial, borrado).

## 0.3.21 (Inicio mejorado: feed completo y diagnóstico)
- Fix: el recorte global de 45 s cancelaba el refresco tras las filas rápidas y dejaba el Home solo
  con la primera extensión de cada tipo: sin categorías, sin Destacados y sin sugerencias. Se elimina
  ese recorte; el spinner de pull-to-refresh se detiene en cuanto hay contenido y el resto sigue
  cargando hasta completar y cachear.
- Categorías: se muestran por encima de las filas de extensión. Si el descubrimiento de filtros falla
  por completo, se prueban las categorías activas contra todas las fuentes en vez de dejar el feed sin
  categorías.
- Fuentes: espera de inicialización de 20 s y reintentos si aún no hay fuentes; en standalone se
  espera a que la extensión empotrada esté disponible. Evita el catálogo vacío en arranque en frío.
- Destacados: si AniList no devuelve tendencias, el hero usa populares/recomendados o la primera fila
  cargada; nunca se queda vacío cuando hay contenido.
- Caché v4 para descartar las cachés parciales de 0.3.20.
- Logs INFO del Home: fuentes, filas rápidas, filtros/categorías, plan y primer lote de filas,
  sugerencias, estado del hero, tiempo total y fin de refresco; WARN cuando falta AniList o fuentes.

## 0.3.22 (categorías guardadas, fuentes y caché del player)
- Categorías: se vuelve a aceptar el nombre del filtro `Select` además de sus valores, para no
  invalidar la selección guardada por versiones anteriores. Si la selección guardada no coincide con
  ninguna categoría descubierta, se usa el conjunto descubierto en vez de dejar el feed sin categorías.
- Fuentes del feed: el Home observa el orden, las fuentes desactivadas y los idiomas habilitados; al
  guardarlos se invalida la caché y se refresca sin pulsar el botón manual.
- Reproductor: el primer intento del preview vuelve a leer la caché de hosters/videos del player
  (`force = false`); solo los reintentos fuerzan la recarga. Recupera la calidad/servidor recordados.
- Long-press: se abandona el foco de audio y se destruye libmpv del hero antes de abrir el player.
- Diagnóstico: los hitos del Home y del hero se registran como `HomeDiag:` en nivel ERROR porque el
  dump del dispositivo solo incluye líneas E. Caché v5 para descartar estados anteriores.

## 0.3.23 (flujo del Home por etapas)
- Primera etapa: una fila popular por tipo de contenido (anime, manga, novela) en cuanto las fuentes
  están listas, en paralelo con la caché de la sesión anterior.
- Categorías iniciales: 2 por tipo (6 filas) con un presupuesto de filtros de 2,5 s y concurrencia 32.
  Se pintan en cuanto cada fila está lista, sin esperar a la más lenta.
- Resto de filas (más categorías, extensiones y formatos): cola pendiente que se consume por lotes de 3
  al llegar al final del feed; ya no se descarga todo en segundo plano.
- Caché de primera página: se escribe tras las filas iniciales y al terminar sugerencias, para que la
  segunda apertura muestre contenido de inmediato aunque el resto siga cargando.
- `loadNextPage()` atiende primero la cola pendiente y después la paginación de secciones existente;
  Inicio mejorado incorpora el mismo disparador de scroll que el Home clásico.
- Caché v6.

## 0.3.24 (categorías reales y arranque del Home)
- Causa encontrada en logs de WSA: el Home activaba **803 categorías** (todos los valores de todos
  los filtros: años, estados, orden, “Buscar exactamente…”). `buildHostRowTasks` recorría 803 × 806
  entradas × 3 tipos, tardaba segundos y el refresco se cancelaba antes de encolar las filas; solo
  quedaban las 2 filas rápidas.
- Solo se descubren valores de `Select` cuyo nombre de filtro es de género/categoría/tag; se excluyen
  nombres y valores de controles (buscar, orden, año, estado, temporada, todos/ninguno...).
- Categorías activas: máximo 12, priorizando los 9 defaults que la fuente expone o la selección
  guardada; nunca se activan cientos. Se respeta una selección guardada vacía.
- `supportFor` usa un mapa normalizado precalculado y `normalized()` reutiliza una única Regex; la
  ordenación de categorías es lineal.
- Log `HomeDiag: categories discovered=..., genres=..., saved=..., preferenceSet=..., active=...`.
- Validado en WSA con el APK Preview real: 9 categorías visibles y scroll cargando lotes (`pending
  batch loaded=3`).

## 0.3.25 (categorías → extensiones → más categorías)
- La cola de filas ahora va: 2 categorías por tipo, **todas las extensiones activas**, más categorías
  y formatos. Antes las filas de extensión quedaban detrás de hasta 24 categorías y no se veían.
- `MAX_CATEGORY_ROWS_PER_KIND` baja de 8 a 4; las categorías extra se cargan después de las
  extensiones.
- Se elimina el reordenamiento por grupos: tras el primer lote se mueven una sola vez las categorías
  iniciales arriba; después se respeta el orden de inserción (sin saltos).
- Caché v6 se mantiene.

## 0.3.26 (reset del feed tras el primer lote)
- Al llegar el primer lote, el feed se reconstruye con **categorías iniciales + filas de fuentes** y
  se descartan las categorías extra y formatos cacheados de la sesión anterior. Esas filas se
  reencolan después de las extensiones, no se suben por encima de ellas.
- Evita que la caché de 0.3.24/0.3.25 vuelva a esconder las extensiones tras decenas de categorías.
- Log `HomeDiag: feed reset to N initial rows + M source rows`.

## 0.3.27 (crash nativo de libmpv en el hero)
- Crash detectado en logs de dispositivo: `SIGSEGV` en `mpv_get_property` desde
  `MPVLib_getPropertyBoolean` mientras el hero liberaba/destruía la instancia de libmpv.
- Todas las lecturas/comandos de `MPVLib` del hero (poll de PLAYBACK_RESTART, duración/AniSkip,
  pause/resume, posición, audio focus, carga y observador) y la destrucción en `release()` se
  serializan con un lock. `started=false` se fija antes de adquirir el lock para que los polls
  salgan; cada lectura vuelve a comprobar `started` dentro del lock.
- `attach()` inicializa mpv y registra el observador bajo el mismo lock.
- Versión 0.3.27 (111).

## 0.3.28 (sonido del preview del hero)
- El long-press muteaba el preview cambiando la preferencia (`soundEnabled=false`), así que al
  volver del player seguía mudo. Se añade `muteForHandoff()`: silencia y abandona el foco solo para
  el handoff, sin tocar la preferencia.
- El sonido se reaplica al cambiar de preview y al volver a la pantalla (`requestTick`), no solo
  cuando cambia el ajuste.
- `loop-file=inf` en el preview para que no se quede congelado al terminar el episodio.
- Logs `HomeDiag hero: sound enabled=...`, `muted for hand-off` y `attached (soundEnabled=...)`.
- Inicio mejorado: tira vertical completa en las filas (mismo toggle que el Home clásico), con back para salir.
- Género: la pantalla carga **contenido real** con los filtros de las fuentes activas en un grid vertical adaptativo (sin toggle de vertical completa), en vez de listar fuentes vacías.
- Búsqueda del Home: busca en el catálogo de las fuentes activas del feed y muestra los resultados inline tanto en Inicio como en Feed/Explorar; ya no redirige al buscador global.
- Versión 0.3.28 (112).

## 0.3.29 (prioridad de servidores, fallback y búsqueda difusa)
- Prioridad de servidores en el reproductor: el diálogo usa solo servidores cuando el episodio los
  expone (calidades solo si no hay servidores), no guarda una lista vacía y muestra el aviso cuando
  aún no hay servidores. Textos `no_hosters`/`select_hoster...` en español pasan a “servidores”.
- Hero: el fallback a otra fuente conserva el **número de episodio** actual (no vuelve al 1) y solo
  se intenta si `autoSourceFallback` está activo en ajustes del reproductor.
- Búsqueda del Home: una sola barra; al escribir filtra el catálogo ya cargado con coincidencias
  difusas (subsecuencia/acentos, “golku” → “Goku”); al pulsar Buscar en el teclado consulta las
  fuentes activas y muestra esos resultados.
- Inicio mejorado: botón de pantalla completa en el carrusel de Populares; la cuadrícula de géneros
  usa las categorías activas del feed.
- Versión 0.3.29 (113).

## 0.3.30 (buscador unificado y color de apariencia)
- Buscador del Home: una sola barra. En el tab Inicio la pinta el propio feed; en Explore usa la
  barra compartida de `TabbedScreen`. Al escribir se filtra el feed/catálogo ya cargado con
  coincidencias difusas, sin abrir otra pantalla ni duplicar la barra. Al pulsar Buscar en el teclado
  se consultan las fuentes activas (flujo 0.3.29).
- Apariencia: preferencia independiente `pref_app_custom_primary_color`; el color elegido
  sobrescribe el `primary` del tema (con `onPrimary` calculado por luminancia).
- Ajustes > Apariencia > tema: tras la lista de temas se añade “Color personalizado” con botón +,
  rueda de color/hex y Restablecer; aplicar recrea la actividad.
- Versión 0.3.30 (114).

## 0.3.31 (buscador difuso + busqueda por extensiones)
- Modo difuso: al abrir el buscador (icono) se filtra el catalogo ya cargado al escribir; se oculta
  Destacados y se mantienen las pestanas actuales del Home. Perder el foco o deslizar no cambia de modo.
- Al pulsar Buscar (IME/Enter) se entra al modo extensiones EN EL SITIO: `NekoyomiInlineSearchContent`
  con Ancladas/Todos/Con resultados y pestanas Anime/Manga/Novela; una sola barra (la del feed en
  Inicio, la compartida de `TabbedScreen` en Explore).
- Se cablea `TabContent.onSearch` para que la barra de Explore tambien cambie de modo.
- El buscador del Home clasico ahora muestra la barra (antes se ocultaba en Explore); su icono abre
  el modo difuso y el buscador funciona.
- Version 0.3.31 (115).

## 0.3.32 (ancladas reales + scroll con buscador abierto)
- **Ancladas usa las extensiones ancladas de verdad**: los modelos de busqueda global capturaban
  la lista de ancladas/fuentes deshabilitadas una sola vez al crearse. El buscador del Home reusa
  ese modelo durante toda la sesion, asi que tras anclar/desanclar seguia con la foto vieja.
  Ahora se leen en vivo en cada busqueda (`pinnedSources`, `enabledLanguages`, `disabledSources`).
- **La barra de busqueda ya no vive dentro del feed** en Inicio mejorado: pasa al `topBar` del
  Scaffold, fija. El campo enfocado dentro del `LazyColumn` se comia los swipes verticales; ahora
  el feed conserva toda el area de gesto y Destacados/titulo se ocultan durante la busqueda.
- **Ocultar teclado sin buscar** (chevron junto a la X): en WSA el teclado virtual se come el
  swipe y obligaba a pulsar Buscar. Ahora se oculta el IME/limpia el foco manteniendo la consulta
  y el filtro difuso. Ademas, al hacer scroll en el feed se oculta el teclado solo.
- **Reintentar Buscar refresca Ancladas**: cada accion explicita de Buscar incrementa un nonce que
  fuerza `forceSearch()` en los modelos; tocar el chip Ancladas ya seleccionado tambien refresca.
  Asi un cambio de pines se aplica sin tener que cambiar la consulta.
- Version 0.3.32 (116).

## 0.3.33 (carrusel de Populares + categorias activas)
- **Populares respeta el carrusel**: con “Tiras en carrusel” activo usa el mismo
  `HorizontalMultiBrowseCarousel` que el resto del Home, conserva el ranking y al llegar a la
  tarjeta final carga la página siguiente deslizando en horizontal; desactivado sigue la fila clásica.
- **Explorar por género muestra todas las activas**: se elimina el recorte de 6/8 tarjetas. Solo se
  usan las categorías activas de la configuración del feed, en una cuadrícula con scroll vertical
  propio (3 filas en móvil, 4 en pantallas anchas) para llegar a las demás sin salir de la sección.
- **Portadas completas**: cada categoría activa toma la portada de su fila; si aún no cargó, de una
  tarjeta etiquetada con ese género o de una portada ya visible. Ninguna tarjeta activa queda vacía.
- Version 0.3.33 (117).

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
