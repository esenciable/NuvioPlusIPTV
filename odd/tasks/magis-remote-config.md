# Magis: recuperación automática ante rotación de hosts

**Estado:** implementado en Android TV (`apps/nuvio-plus-sports`), pendiente de desplegar y de
replicar en los demás clientes.

**Qué lo motivó.** El portal Magis rotó de dominio. Los hosts viejos
(`osuhk.m3x8o50te.com`, `oogoy.f30c96w8.com`) quedaron retirados y contestan
`portal200001` con el mensaje `版本已停止使用` («esta versión dejó de usarse») a cualquier
cliente. El config remoto (`esenciable/esencial-providers` → `magis-config.json`, mantenido por
nosotros) ya tiene los hosts vivos (`mptec.dhkrxuzcy.com`, `fuxok.nguvmqhpk.com`).

**El síntoma que hay que evitar.** Una app con config y sesión cacheados de antes de la rotación
se queda con los hosts retirados, y al preguntar por sesión recibe `portal200001`. Resultado:
Magis queda **vacío** — ni TV ni VOD — **sin escribir una línea en logcat**. El usuario no puede
distinguir «no hay contenido» de «el portal cambió de casa».

## Regla

`portal200001` no significa «versión discontinuada» del cliente: significa **config obsoleto**.
La app debe tratarlo como señal para recargar configuración, nunca como error terminal.

## Comportamiento exigido a todos los clientes

1. Detectar `portal200001` en la respuesta del portal.
2. Invalidar el config cacheado y volver a bajarlo, **salteando el TTL**.
3. Reintentar la operación **una sola vez** con los hosts frescos. Sin bucles ni reintentos
   infinitos; un reintento por operación.
4. Resetear el host preferido antes del reintento, o el reintento vuelve a pegarle al viejo.
5. Si el reintento falla, devolver un **error tipado con mensaje legible** y loguear con tag
   propio. Nunca dejar la lista vacía en silencio.
6. **Un fetch fallido nunca pisa el último config bueno.** Si no, una caída de red deja al
   cliente sin Magis de forma permanente.
7. Un error de red común **no** dispara el refresco: solo la señal de host/versión retirada.

## Implementado (Android TV — `apps/nuvio-plus-sports`)

- `ext/livetv/platform/MagisRemoteConfig.kt`: `invalidate()` y `refresh(force = true)`
  (saltea TTL, coalescido sin depender del reloj), log con tag `MagisConfig`. Los caminos de
  fallo conservan provider y disco intactos y no arman TTL.
- `ext/livetv/platform/MagisPortalClient.kt`: `call()` orquesta la recuperación y `attempt()`
  hace una pasada por hosts. `STALE_CONFIG_CODE = "portal200001"`, hook `refreshConfig`,
  reset de `preferredHost`, excepción tipada `MagisConfigStaleException(userMessage)`, log con
  tag `MagisPortal`. Los códigos de portal que no son de config obsoleto pasan sin cambios, así
  la re-autenticación de `MagisSession` sigue funcionando.
- `ext/livetv/di/LiveTvMagisModule.kt`: cablea `refreshConfig = { invalidate(); refresh(force = true) }`
  sobre el mismo singleton que usa el bucle de fondo.
- Tests: `MagisConfigRecoveryTest` (4 casos) + `MagisRemoteConfigTest` (+3). Paquete Magis
  completo: **125 tests, 0 fallas** (`./gradlew --offline :app:testFullDebugUnitTest --tests
  "*com.nuvio.tv.ext.livetv.magis.*"`).

## Pendiente (en orden)

1. **Desplegar en Android TV**: compilar release firmado e instalar en el aparato.
2. **Mostrar el mensaje**: el error tipado llega a la capa de datos, pero `MagisVodSource.kt` y
   los loaders de vivo lo mapean a «connection error» con lista vacía. Falta render de
   `MagisConfigStaleException.userMessage` en la UI.
3. **Android móvil** (`apps/nuvio-mobile`, `MagisRemoteConfig.kt` + su `MagisPortalClient`):
   replicar 1–7. Nota: si el cliente móvil tiene su propia copia del portal, tiene que inyectar
   `refreshConfig`; con `null` conserva el comportamiento viejo.
4. **Web / Samsung (`apps/nuvio-tv-web`)**: ya tiene failover entre hosts y relee el config en
   runtime, así que se recuperó sola al publicar los hosts nuevos. Falta el mensaje visible y un
   test que fije el comportamiento ante `portal200001`.
5. **Documentación del protocolo**: la rotación de hosts es esperable y recurrente; conviene
   dejar escrito cómo se descubren los nuevos (ver «Cómo se recuperaron los hosts»).

## Cómo se recuperaron los hosts (repetible)

El APK oficial está empaquetado con **SecNeo** (`classes.dex` es un wrapper, el código real va
cifrado) y los dominios **no** están en texto plano: vienen en un bean `DomainInfo` con el
dominio cifrado en DES, cacheados y resueltos por qiniu HTTPDNS + Google DoH. Por eso ni el
proxy ni el DNS del sistema los muestran.

Lo que funcionó, en orden:

1. Emulador **userdebug** (`google_apis`, no playstore) para tener `adb root`.
2. Instalar el APK oficial, lanzarlo, y **volcar el heap** del proceso (`/proc/<pid>/maps` +
   `dd` sobre las regiones `r-xp`). Del volcado salió el dominio vivo.
3. En paralelo, MITM con CA de sistema sirvió para ver el **SNI** y descubrir los otros hosts —
   la app fija certificados, así que no se pudo descifrar, pero el SNI es texto plano.
4. Probar cada host con el cliente propio (`createMagisVodClient({ config: { hosts: [...] } })`
   + `session.activate()`): el que devuelve `userId` es el bueno.
5. Publicar en `magis-config.json` y **reiniciar el proxy** (lee la allowlist al arrancar).

`joqotx.p27i1en9.com` apareció en el volcado pero devuelve 403 de Cloudflare: es señuelo. No
confundirlo con el portal real.

## Trampas registradas

- El mensaje `版本已停止使用` **no** es una prohibición de versión. Un host retirado lo devuelve a
  cualquier cliente. Antes de tocar versiones, verificar que el host esté vivo.
- Cloudflare bloquea `curl`/Node contra esos hosts por huella de cliente (403), aunque la app
  Android pase desde la misma IP. No es geografía.
- El config se lee de `raw.githubusercontent`, que cachea: tras rotar hosts hay que esperar unos
  minutos, y el proxy responde `host not allowed` mientras el cliente traiga los viejos.
- Instalar un APK de móvil (`com.nuvio.livetv.mobile`) en un Google TV es un error: la app de TV
  es `com.nuvio.livetv` y la genera `nuvio-plus-sports`. Verificar `applicationId` antes de
  instalar.

## Avance del 27/11 (estado real medido en el Mi Box)

Instalado y verificado `1.1.0-beta.9.8`. La secuencia real en logcat:

```
portal200001 en 'getNextColumns' → invalida config + sesión → config refrescada (mptec, fuxok)
→ sesión re-activada → reintento una sola vez        ← el handshake YA PASA
→ portal200001 en 'v6/getLiveData'                    ← sigue rechazando esta operación
```

**Arreglado y verificado:** recuperación de config y de sesión, y el handshake
`v3/snToken` + `v8/active`. La causa del rechazo del handshake era que `v8/active` viajaba **sin
el fingerprint del dispositivo** (la web lo manda en ambos cuerpos), el fingerprint se
regeneraba por llamada, `androidId` medía 16 hex en vez de 8 y el mint arrastraba el `sn` del
dispositivo ya retirado. 138 tests verdes.

**Pendiente 1 — `v6/getLiveData` sigue rechazado.** Con la sesión ya válida, esta operación
devuelve `portal200001`. El cliente web sí la completa (lista 25 canales con la misma config),
así que falta comparar el cuerpo de `getLiveData` entre ambos: parámetros de columna
(`columnCode`), paginación y el dict de dispositivo que acompaña.

**Pendiente 2 — la recuperación se repite por operación.** Cada llamada que recibe
`portal200001` arranca su propia recuperación (se vieron tres ciclos en cuatro segundos). Está
acotada (un refetch + un reintento por operación, gate de reentrada), pero castiga al portal y
ensucia el log. Conviene un guard global: tras una recuperación fallida, no reintentar
recuperaciones durante N minutos y devolver el error tipado directamente.

**Pendiente 3 — el mismo defecto de handshake está en `nuvio-mobile`** (`androidId` de 16,
fingerprint por llamada, `v8/active` sin fingerprint). Si comparte `appId` y config, puede
reintroducir el rechazo al mintear desde su propia instalación.

## Integración con upstream (homelessbrian) — medición del 27/11

Upstream real: `github.com/homelessbrian/NuvioPlusIPTV` (nuestro fork: `esenciable/NuvioPlusIPTV`).

```
upstream/main ......... 2136 commits adelante, 2577 archivos tocados
nuestra rama .......... 52 commits propios desde la base 50e713e33
                        («Add Live TV (multi M3U/EPG, TiviMate-style guide)»)
ext/livetv/magis ...... 0 archivos en upstream → el Magis nativo es 100% nuestro
```

**Conclusión:** esto no es un `git pull`. Upstream reescribe 2577 archivos y **no contiene
nuestro Magis nativo**, así que integrar exige preservar y re-aplicar la feature, no solo resolver
conflictos.

### Estrategia recomendada (segura)

1. **Inventario primero**: clasificar los 52 commits propios (¿Magis nativo? ¿ACB/EuroLeague?
   ¿ajustes de branding?) y separarlos de la base del fork.
2. **Rama nueva desde `upstream/main`**, no merge sobre la rama vieja: el merge directo arrastra
   conflictos en archivos compartidos que ya cambiaron de sitio.
3. **Portar por unidad**: cada commit propio se re-aplica o se reescribe sobre la base nueva;
   Magis nativo entra como una unidad (sus 15 archivos de `ext/livetv/magis` + wiring DI + hook
   del player).
4. **Verificar**: `assembleFullRelease` + la suite `*com.nuvio.tv.ext.livetv.magis.*` (138 tests) +
   prueba en el aparato antes de publicar.
5. **No empujar la rama vieja**: `feat/magis-live-native` queda como respaldo congelado.

### Riesgo

- El port puede tocar la capa de TV en vivo de upstream (su Live TV multi-M3U/EPG), que es
  distinta de la nuestra. Hay que decidir si convive o si se reemplaza.
- 2577 archivos cambiados implican que cualquier resolución “a mano” es una fuente de regresiones:
  cada unidad portada debe compilar y pasar sus tests antes de la siguiente.

## El port a upstream 1.2 (cerrado, verificado)

Rama `feat/magis-on-upstream-1.2`, pusheada. Base `upstream/main` (2136 commits más nuevo).

```
9c9677d6a  feat(magis): port the native Magis source onto upstream 1.2
7472a82bb  test(magis): carry the native live source tests onto the new base
c0134a7bb  feat(livetv): restore the native live sources merge on upstream 1.2  (PremiumTV)
c3495ad48  test(livetv): let the recording scheduler ask the native sources
6aa6d80b6  feat(sports): read our own addon's links from its feed
```

**Verificación alcanzada**: `assembleFullDebug`, `packageFullDebug` y `assembleFullRelease`
(`1.2.0-beta.4.4`, 19m por R8) compilan; **153 tests** de `ext.livetv`, **305** del set ext+data y
**87** del paquete `record`, todos verdes. Instalado y funcionando en el Mi Box del dueño.

**Lo que no hay que volver a investigar**:

- Upstream **no** tiene `app/src/main/java/com/nuvio/tv/ext/`: el Magis porta **por copia**, no por
  merge. De nuestros 93 archivos sólo 18 colisionan con upstream.
- La resolución **nativa va antes** de `AddonChannels.isRef()` en `play()`; al revés, un canal Magis
  cae en la rama de addon y queda en negro **sin error**.
- Nuestro `playResolved` colisionaba con el de upstream: quedó `playNativeResolved`.
- **18 fallos de la suite son preexistentes de upstream**, medidos en worktree aislado sobre
  `upstream/main` puro: `OnDemandHomeViewModelTest` (11), `LocalTsPlaylistTrackerTest` (3),
  `SportsParserReuseTest`, `ContinuousTsMediaSourceTest`, `LiveTvDecoderRecoveryTest`,
  `StalkerMimeProbeTest`. No son nuestros y no se tocan.
- El cache de Gradle de la Mac está poblado con **nuestra** rama: con `--offline` upstream no
  compila (`:app:extractDvrFfmpeg` resuelve un `.aar` detached en configuración). Se resuelve con
  **una corrida con red** y después `--offline` vuelve a funcionar.
- Un worktree aislado necesita `local.properties` copiado a mano (está gitignoreado).

## Magis: el bloqueo real (medido, no supuesto)

`portal200001` (`版本已停止使用`) **no** significa host retirado. Nueve hosts distintos lo devuelven
con las cabeceras byte a byte idénticas a las de la app viva, y **la app oficial tampoco activaba con
el mod**. El gate es **vinculación versión/tenant por aparato**.

- El cliente oficial **sí funciona** en el AVD rooteado: lista `La Granja VIP`, `GH VIP S9 HD`,
  `ECDF`, `NBA Eventos`.
- Su portal vigente, obtenido por `tcpdump` en el guest (SNI en claro aunque use DoH):
  **`brkhzs.udigkkrc.com`**. Con ese host nuestro cliente **sigue** siendo rechazado.
- Inyectar la sesión del cliente oficial (`key_user_id`, `KEY_SP_SN`, `portal_code` leídos con root
  de `cache.config.xml` y `config.xml`) **tampoco** alcanza: el vínculo es por aparato.
- La firma `X-Request-Trace` + `X-Client-Meta` (MD5(UUID+salt), salt en `zb/a.java:78-95`) se probó
  con y sin ella: **no era el bloqueo**.
- Identidad real del wire: `apk=com.android.msandroid`, `apkVer=49920`, `spkgVer=2025-08-07
  05:40:11_36_16_` (log `XUPER_HEADERS` y la base local del aparato). El config quedó en `49920`
  (`esencial-providers` 0e7bb85).

**Conclusión**: Magis sólo acepta a su propio cliente. No hay nada del lado del código que lo
habilite; hace falta que el proveedor habilite el tenant o cambiar de fuente.
