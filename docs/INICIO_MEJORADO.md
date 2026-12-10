# Inicio mejorado (Nekoyomi) — propuesta funcional y técnica

> Estado: **propuesta + Fase 1 en revisión**. La implementación de esta fase va en un PR apilado sobre el PR #106 (rama `fix/preview-0.3.18`).  
> Base: árbol de trabajo actual de ExtYomi. Los tres archivos del feed tienen cambios locales sin commitear (badges de biblioteca, caché de estado, paginación y handoff del hero); esta propuesta parte de ese estado, no del commit `b89e3ad`.  
> Los prototipos `nekoyomi-ui-redesign` y `feed-ui` se usan como referencia visual y de interacción, **no como pantallas a copiar**. La compilación de Kotlin (`compileDebugKotlin`) ya pasó; el build release se valida en el PR.

## 1. Principio

No hay dos feeds. Hay **un solo** `StandaloneFeedScreenModel` y **una sola** pantalla de feed con dos estilos de presentación:

- `CLASSIC`: el feed actual.
- `NEKOYOMI`: la piel “Inicio mejorado”.

La piel cambia composición, jerarquía y algunos controles; **no cambia datos, acciones, ajustes ni el modelo**. La preferencia decide cómo se renderiza, no dónde vive el feed. Los prototipos A (`RedesignedHomeFeedScreen.kt`) y B (`ModernHomeFeed.kt`) quedan como referencias: A es un fork de ~1.800 líneas ya desactualizado; B pierde preview, paginación, pestañas y tema.

## 2. Decisiones ya cerradas

1. **No hay botón de mute en el hero.** El sonido se controla solo en Ajustes del feed.
2. El indicador de audio es **pasivo** y solo aparece cuando el sonido está activo y el audio está sonando.
3. **“Ver ahora” hace lo mismo que el long-press**: abre el reproductor. Tocar el título abre la ficha; tocar el video pausa/reanuda.
4. **“Explorar por género” usa las extensiones activas configuradas en Ajustes del feed**, no todas las instaladas.
5. Nekoyomi hereda el tema del usuario. El ámbar es un **preset opcional**, no un color fijo. `INHERIT` por defecto; `AMBER` como reset.
6. “Inicio mejorado” debe existir como **tercera opción** de pantalla de inicio en las apps standalone.
7. “Recomendados para ti” respeta el valor actual del feed: si ya estaba activo, Nekoyomi lo mantiene. No se fuerza un valor distinto.
8. Las tres etiquetas **Anime / Manga / Novela** solo aparecen cuando el buscador está activo.
9. Los resultados del buscador se agrupan por fuente.

## 3. Ubicación y header

### 3.1 Pestaña Inicio (barra de navegación)

- Header propio: “Inicio” + buscador + Ajustes del feed.
- Sin botón de mute.
- El hero y las secciones usan la piel Nekoyomi.

### 3.2 Explorar (primer tab)

- Se conserva el header actual de Explorar. **No se duplica “Inicio” ni se mueve el panel de Explorar.**
- Mientras el feed está activo, el botón de búsqueda abre el **buscador del feed** y el de filtro abre **Ajustes del feed**.
- Al cambiar a **Fuentes**, ambos vuelven a su comportamiento normal.
- `exploreShowNewHome` y `NavTab.Home` no se tocan: siguen decidiendo *dónde* vive el feed. La nueva preferencia decide *cómo* se ve.

### 3.3 Standalone

- `StandaloneHomeMode` hoy solo tiene `FEED` y `NEW_HOME`. Añadir **`IMPROVED` / “Inicio mejorado”** y enrutarlo en `HomeScreen` junto a los otros dos.
- `StandaloneHomeFeedScreen` hace un early-return a `StandaloneLocalHomeFeedScreen` cuando `StandaloneScope` está activo. La piel Nekoyomi debe aplicarse también ahí, con una ruta explícita; envolver solo el feed host no afecta a las apps generadas.
- En standalone, “todas las extensiones” se reduce a la extensión incluida, por diseño.

## 4. Buscador del feed

### 4.1 Estado normal del catálogo

- Se mantiene “Inicio”.
- **No se muestran las tres etiquetas** en el catálogo normal: solo aparecen al activar el buscador.
- Los menús de buscar y ajustes siguen en su sitio.

### 4.2 Estado de búsqueda

- Al pulsar buscar, el header cambia a **“Sistema de búsqueda”** en el mismo punto donde hoy dice “Inicio, fuentes…”.
- Debajo: filtros **Ancladas / Todas / Con resultados**.
- Debajo: las tres etiquetas **Anime / Manga / Novela**. Solo existen en este estado de búsqueda.
- Debajo: resultados **agrupados por fuente**, como en la búsqueda global actual.
- El buscador deja de redirigir al buscador normal de manga. Cada tipo usa su propio conjunto de fuentes y resultados; no se exige una lista única fusionada en la primera versión.
- Se mantiene la interacción del feed: tocar la tira horizontal no cambia de panel; tocar fuera de ella lleva a Manga. El cambio de tipo se hace solo con las tres etiquetas.
- Al salir del feed hacia Fuentes, el buscador y el filtro de Explorar se restablecen.

### 4.3 Implementación más barata

No existe un buscador propio del feed en el modo host. La ruta de menor coste es:

1. Extender `AnimeSearchScreenModel` / `MangaSearchScreenModel` con `initialGenre` para el listado por género.
2. Reutilizar la UI de búsqueda global agrupada por fuente, con un adaptador común para anime/manga/novela.
3. Usar las fuentes activas y la prioridad del feed (`hostSources()`), no la selección independiente de la búsqueda global.
4. Si se quiere una lista única fusionada, dejar un `GlobalGenreScreenModel`/`FeedSearchScreenModel` para una fase posterior.

## 5. Nekoyomi en móvil

### Hero

| Elemento | Comportamiento |
|---|---|
| **Portada** | Usar el encuadre/zoom del feed actual, no el full-bleed 310/335 del mock. Conservar los degradados de Nekoyomi. |
| **Indicador de audio** | Sin botón. Solo un indicador pasivo cuando `heroPreviewSound` está activo y el audio está sonando. Si está silenciado, cargando o pausado, no aparece. |
| **“Ver ahora”** | Texto plano, sin borde ni botón. Misma acción que el long-press: abre el reproductor. |
| **Toque en el título** | Abre la ficha del anime. |
| **Toque en el video** | Pausa/reanuda. Hay que arreglar el gesto; el actual no es fiable sobre la SurfaceView de MPV. |
| **Long-press** | Abre el reproductor, como en el feed. |
| **Rating** | El del feed, sobre la imagen de la portada. |
| **“+”** | Guarda en la biblioteca del tipo correspondiente. Si hay categorías, abre el diálogo normal de categorías. |

### Secciones

- **“Retomar”**: misma tarjeta, tamaño y comportamiento del feed. No la tarjeta compacta del mock.
- **“Populares”**: el “Top de la semana” de Nekoyomi pasa a “Populares” del feed, conservando la numeración 01, 02, 03…
- **“AniList”**: se sustituye por los botones de lista/cuadrícula y pantalla completa que ya tiene el feed.
- **Categorías**: las 7 del feed (Todo, Anime, Manga, Películas, Series, Populares, Recientes) como tabs de texto en el mismo lugar, con scroll horizontal si no caben.
- **“Recomendados para ti”**: se respeta el ajuste actual del feed. Si ya estaba activo, Nekoyomi lo mantiene; no hay un default independiente.
- **Después del bloque Nekoyomi**: continúa el feed normal (recomendados, filas generadas, fuentes).

## 6. Explorar por género

### Datos

- Los géneros salen de las **categorías activas** del filtro de Ajustes del feed.
- La disponibilidad por tipo sale del mapa categoría→fuentes que hoy se calcula dentro de `refreshHost()` y se descarta. Hay que exponerlo en el estado (`genreSupport` / `genreTiles`).
- El límite actual de 8 filas por tipo es un presupuesto de red; no debe limitar el número de tiles. La rejilla puede mostrar 16 tiles y cargar solo las portadas/filas visibles.
- La portada de cada tile es la primera entrada con `coverUrl` no vacío; si no hay, usar `cover_error`/`ColorPainter` o el icono de la fuente.

### Layout

| Ancho de ventana | Columnas | Tiles máx. |
|---|---|---|
| `< 600 dp` | 2 | 2×3 = 6 |
| `600–839 dp` | 3 | 3×3 = 9 |
| `>= 840 dp` | 4 | 4×4 = 16 |

- Orden: Anime/género, Manga/género, Novela/género. Si un tipo no tiene ese género en las fuentes activas, se omite y se rellena con el siguiente disponible.
- La rejilla es **inline**, no de pantalla completa, y no usa el toggle de pantalla completa del feed.
- Al tocar un tile se abre la **tira vertical a pantalla completa** con todas las extensiones activas del tipo correspondiente, agrupadas por fuente, con el género al lado.

### Implementación más barata

Reutilizar el patrón de `searchGenre` de las pantallas de browse y extender la búsqueda global con `initialGenre`. La lista agrupada por fuente ya lista todas las extensiones activas que soportan el género; no hace falta fusionar páginas de fuentes heterogéneas en la v1. En standalone, abrir el browse de la extensión incluida con el género.

## 7. Pantallas grandes, tema y accesibilidad

### Tema

- No crear un `AppTheme` global. Usar un `NekoyomiTheme` *scoped* que herede el `ColorScheme` del usuario.
- Preferencia `NekoyomiThemePreset { INHERIT, AMBER }`, por defecto `INHERIT`.
- `AMBER` copia **solo los roles de acento** (`primary`, `onPrimary`, contenedores) y conserva superficies, AMOLED, Monet y light/dark.
- “Volver al ámbar” = seleccionar `AMBER`; “usar tema del usuario” = `INHERIT`.
- Nada de `#0B0C10`, `Color.White` o ámbar literales en la pantalla. Tokens de layout/color derivados del tema.

### Layout

- Breakpoints por ancho real (`BoxWithConstraints` / `isExpandedWidthWindow`), no solo `isTabletUi()`.
- Hero: 310 dp compacto, 290 dp medio, 320–340 dp expandido.
- Padding lateral: 16 / 24 / 32 dp. Ancho máximo de contenido: ~1200–1280 dp.
- Tablet: split 5/7 (Retomar + géneros a la izquierda; Populares a la derecha) cuando haya contenido en ambos lados; si falta uno, una sola columna.
- Carrusel: degradado en el borde derecho con el color del tema (negro si el preset Nekoyomi está activo). Implementar con `drawWithContent`/`Brush.horizontalGradient`, espejado en RTL; reutilizar el patrón en las tiras horizontales dentro de secciones verticales.
- Navegación: el rail de 80 dp ya lo añade el Scaffold; no sumarlo otra vez. El feed **debe consumir `LocalNavigationBarPadding`** para que la última fila no quede bajo la píldora flotante; usar `max`, no suma, con el inset del sistema.

### Accesibilidad e i18n

- Mínimo 48 dp de toque; nada de puntos de 5 dp ni botones de 34 dp.
- Tabs con `selectable`/`Role.Tab` y estado seleccionado.
- Indicador de audio con descripción accesible; imágenes decorativas con `contentDescription = null`.
- No usar 10 sp para labels esenciales; preferir `labelSmall`/`labelMedium` y probar `fontScale = 2.0`.
- Todas las cadenas nuevas en `MR`/`AYMR` (base + es), no literales.
- Probar light/dark/AMOLED/Monet, RTL, 3 botones/gestos, teléfono/tablet/WSA.

## 8. Qué reutilizar del código actual

| Pieza | Uso |
|---|---|
| `StandaloneHomeFeedScreen` + `StandaloneFeedScreenModel` | Único dueño del estado y de las acciones. |
| `HeroCarousel` + `HeroPreviewSurface` + `isClickable=false` | Motor del preview, gestos y handoff. |
| `ContinueCard`, `FeedCard`, `GlobalFeedRow`, `FeedCarouselRow`, `HostFeedGrid`, `SectionTitle` | Secciones y tarjetas; añadir parámetros de estilo, no copiar. |
| `libraryKeys` / `InLibraryBadge` | Estado de biblioteca ya en el árbol actual; base para el “+”. |
| `HostFeedSettingsDialog` / `FeedSettingsDialog` | Ajustes del feed. |
| `HomeScreen` (`standaloneHomeMode`, `exploreShowNewHome`, nav padding) | Ubicación y shell. |
| `FeedFormat` / `feedRowTitle` | Filtros y títulos localizados; hacerlos `internal` si la piel vive en otro archivo. |
| A: `EditorialFormatTabsRow`, overlay de ranking, idea del spotlight de tablet, composición del hero | Referencia visual; reescribir con tokens, i18n y semántica. |
| B: `vista.html` | Referencia visual global; no es código. |

## 9. Qué no hacer

- No usar `RedesignedHomeFeedScreen` como pantalla paralela: es un fork de ~1.800 líneas ya desactualizado (sin badges de biblioteca ni el fix de gestos del hero).
- No usar `ModernHomeFeed` como producción: pierde preview, pull-refresh, paginación, orden, tabs, empty/loading, badges y tema.
- No copiar el archivo completo de B sobre el árbol actual: revierte el trabajo local de biblioteca/hero.
- No hardcodear dark/ámbar/blanco ni crear un `AppTheme` global.
- No usar búsqueda por texto para “Explorar por género”.
- No usar `contentPadding(bottom = 96.dp)`; usar `LocalNavigationBarPadding`.
- No duplicar modelo, refresh ni ajustes.

## 10. Fases

| Fase | Contenido | Coste relativo |
|---|---|---|
| 0 | Preferencia `HomeFeedStyle` + rama no-op dentro del feed actual; confirmar que CLASSIC no cambia. | Bajo |
| 1 | Extraer/reutilizar componentes; shell editorial (hero, tabs de 7, secciones); indicador pasivo; “Ver ahora”; ranking; rating en portada; “+” biblioteca. | Medio |
| 2 | Buscador del feed de 3 tipos con header contextual; `genreTiles` + `initialGenre`; rejilla 2/3/4; degradado del carrusel; padding de nav; pantallas grandes. | Alto |
| 3 | “Inicio mejorado” en standalone; lista de género fusionada opcional; pulido de accesibilidad/i18n. | Medio |

Las dos piezas con más riesgo son el **buscador propio del feed** y el **listado por género entre fuentes activas**; conviene validarlas con una versión mínima (agrupada por fuente) antes de intentar una lista única.

## 11. Checklist de aceptación

- [ ] Con `CLASSIC`, el feed actual se comporta exactamente igual.
- [ ] Un solo modelo, un solo refresh, un solo settings dialog.
- [ ] El preview del hero funciona; el indicador pasivo solo aparece con sonido activo y audio sonando.
- [ ] “Ver ahora” abre el reproductor; título abre ficha; video pausa; long-press abre reproductor.
- [ ] “Retomar” conserva tamaño/comportamiento; “Populares” conserva numeración; rating en portada; “+” abre categorías.
- [ ] Las 7 categorías son tabs de texto y los ajustes del feed afectan a Nekoyomi.
- [ ] El buscador no redirige a manga; al activarlo muestra “Sistema de búsqueda” + filtros + los 3 tipos, con resultados agrupados por fuente; Explorar se restablece al salir.
- [ ] Las tres etiquetas Anime/Manga/Novela no aparecen en el catálogo normal, solo en búsqueda.
- [ ] “Recomendados para ti” respeta el ajuste del feed (si estaba activo, se mantiene).
- [ ] La rejilla de género respeta 2×3/3×3/4×4, orden por tipo, disponibilidad y portada de primera entrada.
- [ ] El listado por género lista las fuentes activas y degrada a la extensión incluida en standalone.
- [ ] Light/dark/AMOLED/Monet, `fontScale = 2`, RTL y nav flotante sin solapamientos.
- [ ] “Inicio mejorado” aparece en Apariencia de standalone y enruta a la piel correcta.

## 12. Decisiones finales

1. **Recomendados**: se mantiene el valor actual del feed. Si ya estaba activo, Nekoyomi lo respeta; no hay un default independiente.
2. **Tres etiquetas Anime/Manga/Novela**: solo aparecen en el estado de búsqueda, no en el catálogo normal.
3. **Buscador**: resultados por tipo **agrupados por fuente** en la primera versión. La lista única fusionada queda como mejora posterior opcional.
4. **Standalone**: “Inicio mejorado” es la **tercera opción** de `StandaloneHomeMode`.
5. **Ámbar**: `INHERIT` por defecto; `AMBER` como reset opcional.

## 13. Estado de la Fase 1 (PR en revisión)

**Incluido**
- Preferencia `HomeFeedStyle` (`CLASSIC` / `NEKOYOMI`) con interruptor en Ajustes del feed.
- Piel Nekoyomi sobre el mismo `StandaloneFeedScreenModel`, sin duplicar la pantalla.
- Header superpuesto “Inicio” con buscador y ajustes.
- Tabs de texto con las 7 categorías del feed.
- Hero con el encuadre del feed, degradados Nekoyomi, indicador pasivo de audio, “Ver ahora” como texto plano y rating sobre la portada.
- “Retomar” con la tarjeta actual; “Populares” con numeración 01/02; toggles de lista/cuadrícula del feed.
- Colores derivados de `MaterialTheme`; sin ámbar hardcodeado.
- `LocalNavigationBarPadding` para no tapar la última fila con la píldora flotante.

**Pendiente para fases posteriores**
- Buscador propio de 3 tipos y header “Sistema de búsqueda”.
- Explorar por género (2×3/3×3/4×4) y listado global por género.
- “Inicio mejorado” en standalone y tema ámbar opcional.
- Botón “+” de biblioteca/categorías y pulido de accesibilidad/large-screen.

No quedan decisiones de producto abiertas. Lo siguiente es validar la propuesta contra el árbol actual, compilar y revisar la Fase 1.

---

**Resumen de una frase:** mantener la pantalla y el estado actuales, tomar de A las ideas visuales y los componentes pequeños, usar B solo como maqueta, y no copiar ninguna de las dos pantallas completas.
