# Restaurar el cableado de las fuentes nativas de Live TV en el port a upstream 1.2

Rama `feat/magis-on-upstream-1.2`. El port perdió el merge del catálogo, por eso Live TV muestra
"No playlists yet" con 0 canales. Esta feature replica exactamente lo que hacía `main` (beta.9.8).

## Specs

**S1.** Pedido textual: «revisa como estaba antes y realizalo de la misma forma». La implementación
debe replicar el comportamiento de la rama `main`, no inventar uno nuevo.

**S2.** Síntoma reportado textualmente: «no tiengo tv lives ni magis tv, ni premiun tv». Las tres
cosas que faltan son: el Live TV con canales, **Magis** como fuente nativa y **PremiumTV** como
segunda fuente nativa. Las tres deben aparecer.

**S3.** `LiveTvRepository` recibe `NativeLiveCatalog` por constructor (Hilt) y expone
`channels` como el combine del flujo interno de playlists con `nativeLive.channels`; el pipeline
interno (caché de canales, fingerprint, guía, grabaciones) sigue leyendo SOLO el flujo de
playlists. Cita de `main`: «The merge happens HERE, in one flow, so the guide, the search, the home
rows, favorites and recents all treat a native source's categories as ordinary groups without a
special case.»

**S4.** El repositorio expone `hasNativeSources` y `nativeResolverFor(channel)`, y `ensureLoaded()`
arranca el walk del catálogo nativo (`nativeLive.ensureLoaded()`), porque el portal tarda varias
llamadas y sus canales deben estar antes del primer dibujo.

**S5.** En el matcheo de guía, las claves de canales nativos se tratan como propias
(`nativeLive.channels.value.mapTo(HashSet()) { it.key }` en `main`), para que un canal nativo sin
`tvg-id` pueda recibir programación por nombre.

**S6.** `LiveTvViewModel.hasSources` es verdadero si hay playlists **o** `repository.hasNativeSources`
(cita de `main`: `prefs.playlists.map { it.isNotEmpty() || repository.hasNativeSources }`). Sin esto
la pantalla se dibuja como "sin fuentes" aunque Magis tenga canales.

**S7.** `LiveTvRecordingScheduler` no debe tratar un canal nativo como "playlist borrada": en `main`
el guard es `if (repository.nativeResolverFor(channel)?.owns(channel) == true) { ... }` antes de la
limpieza. Un canal nativo tiene `sourceId` que nunca es un id de playlist.

**S8.** `PremiumTvNative.kt` (239 líneas en `main`, paquete `com.nuvio.tv.ext.livetv.premiumtv`) se
restaura y se registra como segunda entrada de `NativeLiveSources` en `LiveTvMagisModule`. Es una
fuente estática: sin portal, sin sesión, sin cripto. Feed:
`https://esenciable.github.io/nuvio-iptv/esencial.m3u`, `SOURCE_ID = "premiumtv"`.

**S9.** Un build sin configuración Magis usable no debe crashear ni mostrar error: `NativeLiveSources`
ya filtra por `isConfigured` y una fuente ausente no suma. Comportamiento idéntico a `main`.

## Tasks

| ID | Qué | Specs | Ruta | Estado |
| --- | --- | --- | --- | --- |
| T1 | Restaurar `premiumtv/PremiumTvNative.kt` y su entrada en `LiveTvMagisModule` | S2, S8, S9 | inline | hecho: archivo creado (239 líneas) + entrada registrada |
| T2 | `LiveTvRepository`: ctor `NativeLiveCatalog`, `channels` combinado, `hasNativeSources`, `nativeResolverFor`, `ensureLoaded` | S3, S4, S9 | inline | hecho: `MergedChannels` con `.value` sincrónico (el combine puro rompía la lectura inmediata) |
| T3 | Matcheo de guía con claves nativas | S5 | — | **no aplicable**: upstream 1.2 hace el auto-asignado por playlist (`nameMatchOff()` filtra `isAddon`); un canal nativo sin `tvg-id` no tiene entrada ahí. Magis queda sin EPG automática; PremiumTV no se afecta |
| T4 | `LiveTvViewModel.hasSources` con término nativo | S6 | inline | hecho |
| T5 | Guard de grabaciones al programar (`owns`) | S7 | inline | hecho: guard en `add()`, que es donde `main` lo tenía. `gone()` no se toca: un canal nativo ya no puede agendarse |
| T6 | Build + tests + verificación en el Mi Box por adb | S1, S2 | parent | en curso: 305 tests corridos, 1 fallo propio corregido |

## Log

**L1** (usuario, verbatim): «no tiengo tv lives ni magis tv, ni premiun tv»

**L2** (usuario, verbatim): «revisa como estaba antes y realizalo de la misma forma»

**L3** (evidencia, emulador y Mi Box): la pantalla de Live TV abre
`com.nuvio.tv.livetv.ui.LiveTvGuideScreen` (upstream) y muestra «No playlists yet — Add an M3U
playlist, Xstream login or XMNTV guide in Settings › Live TV», con `Favorites 0 / Recently watched 0
/ All channels 0` y cero líneas de log con tags `Magis*`. El APK instalado SÍ lleva `MAGIS_HOSTS` y
`MAGIS_APP_ID` en el dex, así que no es falta de configuración.

**L4** (evidencia, código): en el port, `NativeLiveCatalog` (`NativeLiveSources.kt:81`) no tiene
consumidores; `LiveTvRepository.kt:66-71` no recibe ningún parámetro nativo; `LiveTvPlaybackController`
ya inyecta `NativeLiveSources` y sus hooks (`:332`, `:1162`, `:3002`) están puestos. En `main`, en
cambio, `LiveTvRepository.kt:66` recibe `NativeLiveCatalog`, `:100` combina los flujos, `:124`
expone `hasNativeSources`, `:132` `resolverFor`, `:141` `ensureLoaded()`, `:1747` usa `nativeKeys`, y
`LiveTvPlaybackController.kt:82` lo recibe por constructor.

**L5** (evidencia): en `main` existen además `premiumtv/PremiumTvNative.kt` (239 líneas, commit
`12d1e6288`) y su entrada en `LiveTvMagisModule.provideNativeLiveSources`; el paquete `premiumtv/`
no existe en el port y el módulo lo dice en un comentario («PremiumTV is NOT ported on this branch»).
