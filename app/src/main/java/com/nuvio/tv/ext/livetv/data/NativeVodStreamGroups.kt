package com.nuvio.tv.ext.livetv.data

import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.ProxyHeaders
import com.nuvio.tv.ext.livetv.domain.NativeVodStream
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBehaviorHints

/**
 * El puente entre las fuentes nativas de VOD y el modelo que la pantalla de streams ya sabe pintar:
 * cada [NativeVodStreams] sale como UN `AddonStreams` cuyo `addonName` es el `name` de la fuente, de
 * modo que el grupo viaja por el camino de presentación de los addons (orden, filtros, badges)
 * sin que la fuente entre al registro de scrapers.
 *
 * [NativeVodSources.resolveConfigured] ya es quien garantiza que una fuente sin configurar está
 * AUSENTE y que una fuente que falla o no devuelve nada no produce entrada; por eso acá no hay
 * catch ni filtro que decida si la fuente "cuenta": lo único que se hace es traducir lo que ya
 * resolvió. Los headers del CDN van como `proxyHeaders.request`, el mismo canal por el que un addon
 * exige un `User-Agent` en el playlist y en cada request de playback.
 */
internal fun List<NativeVodStreams>.toAddonStreamGroups(): List<AddonStreams> =
    map { resolved -> resolved.toAddonStreamGroup() }

private fun NativeVodStreams.toAddonStreamGroup(): AddonStreams = AddonStreams(
    addonName = sourceName,
    addonLogo = null,
    streams = streams.map { stream -> stream.toStream(sourceName) },
)

private fun NativeVodStream.toStream(groupName: String): Stream = Stream(
    name = groupName,
    title = groupName,
    description = null,
    url = url,
    ytId = null,
    infoHash = null,
    fileIdx = null,
    externalUrl = null,
    behaviorHints = headers.toBehaviorHints(),
    addonName = groupName,
    addonLogo = null,
)

private fun Map<String, String>.toBehaviorHints(): StreamBehaviorHints? =
    if (isEmpty()) {
        null
    } else {
        StreamBehaviorHints(
            // Sin un agente firmado el CDN contesta 403: el stream no es reproducible por un
            // reproductor sin proxy, que es exactamente lo que esta bandera declara.
            notWebReady = true,
            bingeGroup = null,
            countryWhitelist = null,
            proxyHeaders = ProxyHeaders(request = this, response = null),
        )
    }
