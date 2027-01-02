# Sincronización entre dispositivos (preview)

Está en **Más → Ajustes → Seguimiento → Sincronización entre dispositivos**. Sincroniza la
biblioteca (favoritos, categorías, progreso e historial) entre dos o más instalaciones de ExtYomi.
Los archivos descargados **no** se sincronizan.

## Estable ↔ Preview

Estable y Preview son apps independientes (distinto `applicationId` y firma), pero hablan el mismo
protocolo de sincronización. Cada una guarda su propio `deviceId` aleatorio, así que se detecta
como un **dispositivo aparte** aunque estén en el mismo teléfono o en dos equipos; en la lista se
muestra la etiqueta `Estable`, `Preview` o `Desarrollo` junto al modelo. Se pueden enlazar con el
mismo QR/enlace y contraseña de siempre. Para que las dos apps puedan escuchar a la vez en el mismo
equipo, Estable usa el puerto 51827 y Preview el 51828.

El apartado de opciones entre versiones está oculto por defecto. Se activa en **Más → Ajustes →
Avanzado → Sincronización Estable–Preview → Mostrar apartado de sincronización Estable–Preview**.
Al activarlo aparece un grupo al final de la pantalla de sincronización con:

- **Sincronizar automáticamente con la otra versión**: desactívalo para que las sesiones
  automáticas y en segundo plano ignoren a los dispositivos de la otra versión; el botón
  **Sincronizar ahora** (y el del propio grupo) sigue haciendo la sincronización manual.
- **Dirección**: `Ambas direcciones` (por defecto), `Solo Estable → Preview` o
  `Solo Preview → Estable`. Solo afecta a peers de la otra versión; los de la misma versión siguen
  siendo bidireccionales. La dirección efectiva es la intersección de la configurada en ambos
  dispositivos: con uno en `Ambas` manda el otro; si uno elige `Estable → Preview` y el otro
  `Preview → Estable`, el vínculo bloquea los eventos en ambos sentidos y la pantalla avisa del
  conflicto. En una dirección bloqueada los eventos se confirman sin aplicarse para que la cola
  del emisor no se quede pendiente.
- Contador de dispositivos de la otra versión vinculados.

La política viaja en el QR y en los mensajes autenticados; los peers de versiones anteriores sin
esos campos se siguen tratando como bidireccionales.

## Qué se sincroniza

- Títulos de la biblioteca (con fuente y URL estables), carátula, favoritos y fecha de alta.
- Estado de la obra (`status`) y última actualización conocida (`lastUpdate`), para que el estado
  de "actualizado/finalizado" coincida en ambos dispositivos.
- Capítulos/episodios: vistos o leídos, marcadores, grupos de scanlación, marca de relleno,
  posición, fecha de visionado/lectura, fecha de descubrimiento (`dateFetch`), fecha de subida y
  número de veces visto/leído. La fecha de descubrimiento es la que usa la pestaña
  **Actualizaciones** para decidir qué capítulos aparecen.
- Historial (fecha en que se vio o leyó cada capítulo/episodio).
- Categorías (creación y borrado por nombre).
- Borrados de la biblioteca (tombstones).

Los ajustes de vista/filtros de biblioteca se sincronizan **como una sincronización normal**, sin
interruptor ni confirmación: modo de lista, orden (incluida la dirección), pestañas y badges de
categorías, categorías ocultas, agrupación, columnas, series fijadas/agrupadas y todos los filtros
(no leído, marcador, descargado, iniciado, completado, géneros e intervalo, para anime, manga y
novela).

También se sincronizan las URLs de **repositorios de extensiones** de Ajustes → **Explorar**:
anime, manga y novela. Cada apartado guarda su propia hora de última edición y de última
sincronización. Mientras ambas coinciden no se calcula nada; cuando difieren se comprueba solo ese
apartado y se envían **dos eventos por lado**: uno con las URLs añadidas y otro con las borradas.
Así un cambio en los repos de novela no obliga a comparar los de anime/manga. Solo viajan las URLs
dentro del sobre cifrado: cada dispositivo descarga `repo.json` por su cuenta y se queda con la
huella de firma que obtuvo por sí mismo. Ese download es solo un enriquecimiento local: si el host
no es alcanzable (por ejemplo, WSA no confía en su certificado), la URL se guarda igualmente, el
evento se confirma y el enlace sigue avanzando. Los metadatos se reintentan después, fuera de la
bandeja de entrada, sin bloquear confirmaciones ni otros cambios.

**No se sincronizan** los archivos descargados. El **decodificador**, el **reproductor interno**, el
**visor/lector** y los **ajustes avanzados** quedan fuera por defecto. Hay una opción
**Sincronizar también ajustes del dispositivo** (desactivada por defecto y con confirmación al
activarla) que los incluye en la sincronización. Hay que activarla en cada dispositivo: si otro
equipo envía estos ajustes y el receptor no los ha habilitado, se ignoran. Sus valores dependen de
los códecs, WSA/emulador, pantalla y controles de cada equipo, por eso no se copian
automáticamente. El propio interruptor es local a cada dispositivo.

## Emparejamiento (un solo enlace)

1. En el dispositivo A, pulsa **Publicar este dispositivo**. Se generan el código de **8 dígitos**,
   un endpoint y un enlace `extyomisync://pair#...` que también se muestra como código QR.
2. En B, escanea ese QR (hay un botón **Escanear QR**) o pega el enlace en el único campo
   **Pega el enlace o el código de 8 dígitos** y pulsa **Unirse**. También funciona un código suelto
   de 8 dígitos si ambos dispositivos están en la misma LAN. Al escanear se rellenan
   automáticamente el enlace y, si el emisor usa el relay integrado, su dirección; la contraseña
   **no** viaja en el QR y hay que copiarla del otro dispositivo.
3. El enlace/QR incluye **todas** las direcciones LAN de A (Wi-Fi, hotspot, VPN…) y el id de A, no
   solo una dirección. B envía el `CODE_CONFIRM` al relay si hay uno y, si no, lo intenta contra
   cada dirección hasta que una responde; solo si todas fallan usa el broadcast UDP como última
   chance. Reintenta cada 3 s.
4. A **muestra la contraseña desde el primer momento**, sin esperar a que llegue ninguna
   confirmación: el secreto ya está en A y condicionarlo a un mensaje entrante creaba un bloqueo
   mutuo. El `CONFIRM` sigue enviándose como cortesía, pero no es obligatorio.
5. En B, escribe esa contraseña (acepta letras y números; no hay 0, 1, I ni O) y pulsa el botón de
   contraseña. El **VERIFY cifrado también se reintenta** contra todas las direcciones mientras
   B espera, de modo que un primer envío fallido no deja la contraseña manual sin efecto. B pasa a
   **vinculado solo cuando A confirma que descifró el VERIFY** (`VERIFY_ACK`). A, a su vez, solo se
   declara vinculado cuando B responde que procesó esa confirmación (`VERIFY_ACK_ACK`), o cuando
   llega un `EVENTS`/`ACK`/`HEARTBEAT` cifrado **producido después** de ese `VERIFY_ACK`. El `EVENTS`
   que B envía al introducir la contraseña, antes de recibir la respuesta, no basta. Un envío
   correcto, una cola local, un `CONFIRM` o un peer guardado no son prueba de vinculación: así una contraseña
   errónea o un intento a medias no aparece falsamente como «Vinculado». `VERIFY_ACK` incluye el
   nombre y modelo del publicador, y `rememberPeer()` repara esos campos en mensajes posteriores.
 6. Cada paso del handshake lleva un **nonce nuevo y un MAC HMAC-SHA256 del transcript**
    (`VERIFY`, `VERIFY_ACK` y `VERIFY_ACK_ACK`: código + ambos ids + los nonces de esa sesión). El
    MAC se deriva localmente de la clave PBKDF2; la contraseña sigue sin viajar. El motor **rechaza**
    un paso con MAC inválido antes de tocar `verifiedAt`, así que no basta con repetir un `VERIFY`
    cifrado capturado de otro intercambio. Un peer anterior a 0.1.57 no envía MAC y se acepta por
    compatibilidad; su ciphertext sigue autenticado por AES-GCM. Como B reintenta `VERIFY` cada pocos
    segundos, A conserva los últimos ocho nonces de `VERIFY_ACK` y acepta el `VERIFY_ACK_ACK` contra
    cualquiera de ellos: un duplicado en vuelo ya no deja el vínculo sin verificar para siempre.

El QR pertenece a una acción explícita: solo se muestra mientras se pulsa **Publicar este
dispositivo** (y sigue tras un reinicio si esa publicación sigue pendiente). Olvidar el último
dispositivo lo retira y devuelve la pantalla a «sin sincronizar». Quien se une nunca muestra QR,
aunque tenga guardados el código y su contraseña.

La contraseña del anfitrión es estado local y **sigue disponible durante toda la sesión publicada**:
también después de quedar `PAIRED` o de reiniciar la app. Si la pantalla se cerró o el proceso se
detuvo, el anfitrión puede volver a mostrarla con **Mostrar contraseña**; el QR y el enlace vuelven
a aparecer con la misma sesión (no se genera un código nuevo). Nunca se añade al QR ni al enlace.

Un intento de unión a medias (por ejemplo, una contraseña equivocada o un enlace viejo guardado en
`joinTarget`) ya no bloquea la pantalla: **Cancelar** abandona ese intento, borra solo el peer no
verificado de ese invite y vuelve a `IDLE`, de modo que se puede escanear o pegar un QR nuevo sin
editar archivos privados ni borrar los datos de la app. Si al cancelar ya existía un vínculo
verificado con ese código, se conserva y la pantalla vuelve a `PAIRED`.

## WSA / emuladores (sin configurar nada)

Windows Subsystem for Android comparte la IP del PC y **no publica su propio puerto en la LAN**: el
teléfono no puede iniciar una conexión hacia la app dentro de WSA (y el multicast UDP está roto en
WSA). Por eso, si uno de los dos dispositivos es WSA/emulador:

- **Publica desde el teléfono** y escanea ese QR desde WSA. La app detecta WSA y desactiva
  «Publicar este dispositivo» allí, con una explicación en pantalla.
- El `CODE_CONFIRM` y el `VERIFY` salen de WSA hacia el teléfono, que sí son conexiones permitidas.
- El teléfono no puede responder directamente a WSA, así que encola `CONFIRM`, `VERIFY_ACK`, `ACK`
  y `EVENTS` como **ciphertext** en su buzón. WSA los recoge con un `POST /poll` periódico por la
  misma conexión saliente. No hay relay que configurar ni puertos que abrir.

La cola está en memoria, se clavea por id de dispositivo, se deduplica, caduca a los 5 minutos y
solo se borra cuando el receptor confirma los ids recibidos en el siguiente `/poll`. Si WSA se
quedara como anfitrión, el teléfono no podría llegar a él: por eso la inversión de roles es
obligatoria, no opcional.

La comprobación **Verificar vínculo** sondea el buzón y el relay durante hasta 9 segundos y termina
en cuanto llega un mensaje cifrado del otro dispositivo. Antes esperaba solo 2,5 segundos, menos que
el ciclo de 3 segundos del `/poll` de WSA, y mostraba «Sin respuesta» aunque la respuesta estuviera
a punto de llegar. Cualquier mensaje cifrado recibido también limpia ese aviso, para que un fallo
antiguo no siga apareciendo después de que el enlace se haya recuperado.

## Relay (redes distintas)

En **Cualquier red** no hace falta configurar nada: la app intenta primero la red local y, si no hay ruta, usa automáticamente el relay integrado de ExtYomi (el mismo servidor de Ver con amigos), que acepta buzones cifrados en `/pairing/<código>/<destinatario>` y `/sync/<código>/<destinatario>`. Solo viaja ciphertext y cada buzón se drena al entregarse.

El campo **Relay propio (opcional)** de Configuración > Red permite usar un Worker propio (BYOW). Por seguridad su URL no se incluye en el enlace de emparejamiento: pégala también en los demás dispositivos. El botón **Crear mi servidor en Cloudflare** abre una hoja guiada con el despliegue del mismo Worker desde el repositorio; en WSA ofrece copiar el enlace porque el navegador integrado no completa la página de Cloudflare. El mismo Worker sirve para sincronización y Ver con amigos: si ya tienes uno configurado en la otra función, la hoja permite aplicarlo con un toque. Debe usar `https://` en compilaciones release. El servidor de ejemplo `tools/device-sync-relay/server.py` sigue siendo válido para un relay propio:

```bash
python3 tools/device-sync-relay/server.py --port 8789
```

El relay integrado vive en `tools/watch-party-server`. Tras actualizar su código hay que desplegarlo una vez con `npx wrangler deploy` para activar las rutas de buzón y la migración del Durable Object `Mailbox`. Los mensajes caducan a los 15 minutos; cada buzón admite hasta 32 mensajes / 600.000 caracteres y un `GET` devuelve como máximo 16. El Worker compartido exige la cabecera `X-App-Key` (secreto `APP_KEYS`) y aplica un límite diario de 75.000 peticiones globales y 20.000 por código; al superarlo responde `429` con `X-ExtYomi-Error: daily_limit` y, si se satura el limitador, `busy`. La app muestra esos avisos y ofrece crear un Worker propio con límites independientes.

Cada buzón va dirigido a un destinatario y solo ese dispositivo lo drena con su `GET`. Los mensajes cifrados validan el destinatario (`to`) antes de aplicarse. Hay que instalar la versión corregida en **ambos** dispositivos.

## Cifrado y borrado por ACK

- La clave se deriva con PBKDF2‑HMAC‑SHA256 del código de 8 dígitos y la contraseña de 10 letras
  o números del alfabeto `ABCDEFGHJKLMNPQRSTUVWXYZ23456789`.
  Cada mensaje se cifra con AES‑256‑GCM y un IV aleatorio. La contraseña **nunca** viaja por la red.
- Cada cambio se guarda como un evento pequeño en `device-sync/outbox/` y se envía en lotes de como
  máximo 24 eventos / 256 KB de JSON. Un solo evento con miles de capítulos hizo que
  `Json.encodeToString` intentara reservar ~129 MB de una sola vez y tumbara la app; ahora cada
  sobre cifrado queda por debajo de 1 MB. Una entrada con muchos capítulos se **divide en varios
  eventos** (cada uno con su propio opId) antes de encolarse; el primer arranque también repara los
  eventos gigantes que quedaron en cola en versiones anteriores. Como el aplicador combina los
  capítulos por clave, un fragmento nunca borra los demás. El envío rota por dispositivo el último
  lote intentado: si no llega ningún ACK, el siguiente ciclo continúa por eventos distintos en vez
  de reenviar siempre los mismos 24. Esa rotación **no poda nada**: el archivo solo se borra cuando
  confirman todos los dispositivos activos del código actual.
- El ritmo está limitado por quien aplica, no por quien envía: como máximo 5 lotes por ciclo de 2 s
  (hasta 120 eventos) frente a 128 eventos aplicados por ciclo. Antes se enviaban hasta 32 lotes
  (768 eventos) cada 2 s mientras el receptor aplicaba 96: la cola «Recibidos sin aplicar» crecía
  sin límite y los ACK se acumulaban hasta desbordar el buzón (32 respuestas por dispositivo).
- Envío y recepción son **dos bombas independientes**. Al llegar un `EVENTS` se programa un drenaje
  inmediato (prioridad de entrada), pero la bomba de salida sigue escaneando y enviando su propio
  lote: ninguno espera a que el otro termine. Un ciclo sin ruta no detiene el análisis local ni la
  recepción posterior.
- El receptor guarda cada evento en `device-sync/inbox/` **antes** de aplicarlo y confirma solo los
  que ha aplicado. Los ACK ya no se envían como mensajes separados: viajan **dentro del siguiente
  mensaje `EVENTS`** (o en un `EVENTS` solo con ACKs), agrupados por dispositivo para no desbordar
  el buzón. Los que no se pueden entregar se guardan y se reintentan con el próximo envío.
- Tras aplicar un lote se recalculan los hashes de las entradas afectadas leyendo el **estado local
  real**. Antes el observador local volvía a detectar ese mismo cambio como propio y lo devolvía al
  emisor: era el «eco» que hacía lento el registro en el teléfono.
- El outbox se **compacta por clave**: de cada entrada/filtro/categoría se conserva solo la
  generación más reciente (misma revisión y timestamp para los fragmentos de una entrada gigante).
  Un tombstone sustituye al alta anterior y un re‑alta sustituye al tombstone. Se limpian los ACK y
  cursores de los eventos descartados. Esto elimina historial redundante, no estado: el evento que
  queda lleva la generación completa.
- El emisor **borra el archivo del evento solo cuando todos los dispositivos vinculados han
  confirmado**. Si un dispositivo está apagado, su evento permanece en cola y se reenvía al volver.
- La pantalla muestra **Cambios por enviar** (eventos locales sin confirmación de todos) y
  **Cambios por recibir** (eventos remotos guardados en la bandeja y aún no aplicados). No son el
  mismo contador ni tienen por qué coincidir: cada dispositivo mantiene su propia cola.
- Tras reiniciar se deriva la clave de la contraseña guardada localmente y se reinician el
  transporte, el sondeo del relay y el buzón, sin depender de abrir Ajustes. El puerto de escucha
  es estable, así que el enlace copiado y el peer ya vinculado reconectan sin volver a escanear el
  QR. El estado **vinculado**
  solo se restaura si queda un peer verificado del código actual; un peer huérfano de un intento
  a medias ya no basta. La dirección del relay del QR también se guarda en el segundo dispositivo.
  Cualquiera de los dos puede dejar respuestas cifradas en el buzón del otro si la conexión directa
  falla: el flujo es bidireccional. La contraseña sigue sin viajar por la red ni aparecer en el QR.
- **Cambios por recibir** se muestra mientras llega la bandeja y se aplica en lotes de 128 cada
  2 s; un primer emparejamiento con bibliotecas grandes puede tardar un par de minutos en bajar,
  pero ya no crece más rápido de lo que se aplica. **Cambios por enviar** baja cuando llegan los
  ACK de todos los dispositivos, no cuando se envía el lote.
- La pantalla distingue dos situaciones que antes se confundían. **«Esperando confirmación»**
  significa que el vínculo sigue vivo (ha llegado un ACK, un evento o una respuesta) y que los
  cambios siguen guardados en este dispositivo. **«Sincronización detenida / sin ruta»** solo
  aparece cuando no hay pruebas reales de actividad durante varios minutos o cuando **Comprobar
  vínculo** falla: en ese caso los dispositivos han quedado en estado local. Un ciclo aislado sin
  ruta ya no cambia el mensaje: los contadores bajan porque llegan ACKs o se aplica la bandeja,
  no porque el envío haya confirmado.
- **Sincronizar solo por Wi‑Fi** está **activado por defecto**. Ni los eventos ni el relay usan
  datos móviles; los cambios se conservan localmente hasta que haya una red sin límite (Wi‑Fi o
  Ethernet). El emparejamiento sigue siendo posible porque lo inicia el usuario. El trabajo en
  segundo plano usa la restricción `UNMETERED` cuando la opción está activa y `CONNECTED` cuando
  se desactiva.
- El progreso y el orden de los capítulos se sincronizan con la obra: se envían `sourceOrder`,
  `episodeNumber` y la duración (`totalSeconds`, en milisegundos). Así un capítulo nuevo no nace
  con `0:00` de duración ni con un orden inventado a partir del índice del lote. Los eventos
  anteriores a este campo usan centinelas negativos y no pueden borrar un orden real.
- «Ocultar» y «autoocultar» de una carpeta se sincronizan por **nombre** (`FLAGS`), traduciendo los
  IDs locales de las preferencias de auto-ocultado. Un evento que oculta/privatiza una carpeta gana
  el desempate frente a otro evento idéntico que la deja visible. Los eventos antiguos de
  auto-ocultado por ID se ignoran para que no sobrescriban este estado.
- La pantalla explica el estado real: «comprobando conexión», «conectado», «esperando ACK»,
  «cambios recibidos», «evento demasiado grande (se divide)» o «sin ruta» (solo tras una caída
  real). **Confirmar contraseña** y **Sincronizar ahora** muestran un indicador de carga mientras
  se comprueba el secreto o se recorre la biblioteca. Un fallo parcial (un dispositivo dormido) ya
  no se muestra como «no se pudo conectar» mientras otros cambios sí se entregan.
- No se envían instantáneas completas salvo el primer emparejamiento y la recuperación; el cursor
  de transporte es solo un puntero de reintento, nunca una confirmación de entrega.

## Sesiones acotadas y batería

Cada intercambio es una sesión corta y correlacionada, no un latido permanente:

1. A envía `SYNC_START` con un **digest** compacto de su biblioteca (un SHA‑256 sobre las huellas
   de las entradas que ya se calculan para detectar cambios). No viaja la biblioteca, solo el hash.
2. B responde `SYNC_START_ACK` con su propio digest y si coinciden. Ese es el **evento de
   comparación**: dos dispositivos que ya estaban sincronizados no reenvían ni recalculan cambios,
   solo comprueban una huella. Sin embargo A solo puede continuar cuando B aceptó el inicio.
3. A envía sus `EVENTS` (con los ACK pendientes dentro) y, al terminar el lote, envía `SYNC_END`
   con el digest final. Cada cambio se ofrece una sola vez por sesión. B aplica la bandeja **antes**
   de responder y devuelve `SYNC_END_ACK` —el «comprobado»— con su digest, si quedaron iguales y
   los ACK de lo que acaba de aplicar, para no abrir otra sesión solo para confirmar.
4. El siguiente lote de A empieza con otro `SYNC_START`. B hace lo mismo en su dirección, con sus
   propios eventos de inicio y final. No hay sesiones infinitas: al terminar se cierran y solo se
   abre una nueva si hay un cambio real, un ACK pendiente o se pulsa **Sincronizar ahora**.

El sondeo baja de 3 s a 20 s cuando no hay sesión ni trabajo pendiente, y el escaneo local de 2 s a
20 s. Ya no se envía un `HEARTBEAT` en cada ciclo vacío: **Comprobar vínculo** sigue siendo el único
sondeo explícito. Un inicio/final sin respuesta se reintenta como máximo 3 veces con 12 s de
espera; después la sesión se cierra y ese par entra en enfriamiento de 60 s hasta un cambio real.
Un vínculo muerto de forma permanente deja de «refrescarse» en vez de consumir batería
indefinidamente.

Los timeouts son de sesión, **no de datos**: un evento solo se poda del outbox cuando todos los
peers activos confirman, igual que antes. Los ACK siguen viajando dentro de los eventos y del
`SYNC_END`, así que el borrado sigue siendo seguro. Los peers con una versión anterior que ignoran
`SYNC_*` caen automáticamente al bombeo de eventos clásico, para que actualizar solo un dispositivo
no rompa el enlace durante la transición.

«Sin ruta» solo aparece si **queda trabajo pendiente** y no hay prueba real de avance durante
varios minutos (o si **Comprobar vínculo** falla). Si no hay eventos que enviar ni recibir, el
silencio es un estado normal, no un error: los cambios siguen guardados localmente y se enviarán
con la próxima sesión.

## App cerrada (opcional)

- **Sincronizar con la app cerrada** está **desactivado por defecto**, pero apagar la pantalla ya
  no rompe el vínculo: se conservan el transporte cifrado, el buzón/relay, el reintento de
  emparejamiento y las bombas de envío/recepción. Estas últimas ya bajan solas a 20 s cuando no hay
  trabajo; cancelarlas al bloquear dejaba eventos pendientes sin ningún motor que los enviara. Un
  enlace sin actividad real, eventos pendientes ni handshake abierto se cierra a los 5 minutos;
  con el toggle activo, WorkManager continúa la cadena más allá de esa ventana mientras haya
  trabajo.
- Al activarlo se encola un trabajo único de WorkManager. Cada ejecución hace un ciclo acotado
  (sondeo único del buzón/relay, bandeja saliente y entrante) y se reprograma si quedan eventos sin
  confirmar o hubo un cambio/confirmación real en los últimos 5 minutos. **Los eventos sin
  confirmar mantienen la cadena viva aunque el otro dispositivo lleve apagado más de 5 minutos**:
  son la única forma de detectar su regreso sin abrir la app. La restricción de red es `UNMETERED`
  mientras «Solo Wi‑Fi» esté activo (por defecto) y `CONNECTED` si se desactiva; la cadena conserva
  esa elección en cada ciclo.
- Un cambio real de la biblioteca hecho con la app cerrada vuelve a encolar el trabajo, incluso si
  la cadena anterior ya había caducado por inactividad.
- Al pasar la app a segundo plano se encola el trabajo **sin retardo** y se llama a
  `pauseForBackground()`, que no cierra el receptor HTTP ni cancela la espera de `VERIFY_ACK`.
  Así un cambio del otro dispositivo o la contraseña escrita justo después de bloquear siguen
  llegando. Si la cadena anterior ya había caducado por inactividad, este traspaso la reinicia
  mientras la ventana de 5 minutos siga abierta.
- El ciclo del worker **no cierra el servidor ni borra el buzón** al terminar: un dispositivo detrás
  de NAT (WSA) solo puede recibir sondeando el buzón del publicador, y cerrarlo tras cada ciclo
  destruía las respuestas que acababan de encolarse. El receptor HTTP sigue disponible entre ciclos
  y solo se libera cuando la cadena caduca por los 5 minutos de silencio.
- La actividad se guarda en `filesDir/device-sync/last-activity.txt` y solo la escriben eventos
  reales, ACKs y el propio toggle. **No** cuentan los heartbeats, el sondeo periódico ni
  `peers.lastSeen`: un dispositivo sin cambios deja la cadena rápida a los 5 minutos. Abrir la app o
  recuperar una red usable (Wi‑Fi/Ethernet con «Solo Wi‑Fi») vuelve a encolarla; WorkManager no
  despierta trabajo que ya se canceló.
- El trabajo es *one-shot* encadenado, no periódico: cuando expira el silencio termina y no se
  reprograma salvo por los disparos anteriores. La cadena se rearma con `APPEND_OR_REPLACE`:
  `REPLACE` desde el propio worker cancelaba la ejecución en curso antes de que terminara el ciclo
  (visible en logcat como `WorkerStoppedException` cada pocos segundos). La contraseña sigue
  guardada solo en `config.json`; no viaja en el trabajo ni en el QR.
- El transporte escucha en un **puerto estable** (51827 por defecto; si otro proceso lo ocupa usa
  uno efímero) para que el QR/enlace publicado y los endpoints guardados sigan siendo válidos tras
  cerrar y reabrir la app. Con un puerto aleatorio, un publicador reiniciado quedaba inalcanzable:
  el teléfono no puede abrir conexiones hacia WSA y el descubrimiento UDP de WSA no funciona, así
  que el dispositivo ya vinculado seguía llamando al puerto viejo y la sesión parecía caducada.
  Si el puerto estable no está disponible y se usa uno efímero, el QR nuevo vuelve a mostrar la
  dirección correcta y el peer puede reparar la ruta con el primer `OFFER` o mensaje cifrado.
  Cada `init` vuelve a anunciar el `OFFER` por LAN y los mensajes cifrados llevan los endpoints
  actuales. El anuncio **no** prueba identidad: nunca cambia `verifiedAt`, `lastSeen` ni el estado
  del vínculo. Sin relay y sin LAN compartida no hay canal común para reaprender la ruta; el QR
  solo copia la URL de relay que el publicador haya configurado.

- Un apagón real sí detiene cualquier proceso: ningún sistema puede sincronizar con el teléfono
  apagado. Al volver, la recuperación de una red usable y la apertura de la app rearman el enlace
  con el **mismo código y los mismos peers**. Por eso el botón **Publicar este dispositivo** solo
  crea una sesión nueva la primera vez; si la invitación ya está publicada, reanuda la existente
  en vez de olvidar los dispositivos vinculados.

## Resolución de conflictos

- Progreso: `seen`/`bookmark` se unen (OR) y la posición/fecha se quedan con el valor mayor.
- Favorito y borrados: gana la **revisión lógica** mayor (contador Lamport); el timestamp de pared
  solo desempata revisiones iguales, así un reloj desfasado no deshace una migración recibida.
- Categorías: una migración se envía como `CATEGORY_MOVE(entryKey, from, to, revision)` y se aplica
  en una sola operación: quita de la carpeta origen, añade a la destino y crea la destino si falta.
  La creación y el borrado de la carpeta también son eventos atómicos (`CATEGORY_CREATE` /
  `CATEGORY_DELETE`). El signo de `categoryVersions` indica alta (`+`) o baja (`-`) y su valor
  absoluto es la revisión, no un timestamp.
- Desempate de categorías con la misma revisión: primero por autor (orden determinista), después
  por número de elementos y, si todo empata, gana **la carpeta que existe** para no perder datos.
  Por eso «borrar A con 1 elemento» no gana a «A existe con 3 elementos». Si aún hay empate, un
  evento `FLAGS` que oculta/autooculta la carpeta gana sobre el evento que la deja visible.
- Filtros: LWW por clave.
- Repositorios: las altas se unen (si el otro dispositivo añadió una URL, se conserva aunque este
  haya editado otra después). Los borrados solo ganan a una edición local pendiente cuando su hora
  no es más antigua, para que volver a añadir un repo aquí no sea deshecho por un borrado viejo.
  Cada borrado/alta incrementa la hora de edición de su apartado; la de sincronización avanza solo
  cuando todos los peers activos confirmaron los dos eventos.
