package com.nuvio.tv.ext.livetv

import com.nuvio.tv.ext.livetv.data.NativeVodSources
import com.nuvio.tv.ext.livetv.data.toAddonStreamGroups
import com.nuvio.tv.ext.livetv.domain.NativeVodSource
import com.nuvio.tv.ext.livetv.domain.NativeVodStream
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * El contrato que el pipeline de streams consume de las fuentes nativas de VOD: UNA entrada de
 * `AddonStreams` por fuente, con el `name` de la fuente como nombre del grupo, y las tres formas de
 * "esta fuente no aporta nada" (sin configurar, vacía, o muerta) que NUNCA dejan un grupo vacío ni
 * rompen a las demás fuentes de la misma lista.
 */
class NativeVodStreamGroupsTest {

    private class Source(
        override val name: String,
        override val isConfigured: Boolean = true,
        private val streams: List<NativeVodStream> = emptyList(),
        private val boom: Boolean = false,
    ) : NativeVodSource {
        var resolves = 0

        override suspend fun resolve(
            type: String,
            videoId: String,
            season: Int?,
            episode: Int?,
        ): List<NativeVodStream> {
            resolves++
            if (boom) throw IllegalStateException("portal down")
            return streams
        }
    }

    @Test
    fun `a configured source becomes its own group named after the source`() = runTest {
        val sources = NativeVodSources(
            listOf(
                Source(
                    name = "DramaGo",
                    streams = listOf(
                        NativeVodStream(
                            url = "https://cdn.example/movie/master.m3u8",
                            headers = mapOf("User-Agent" to "agent/1.0"),
                        ),
                    ),
                ),
            ),
        )

        val groups = sources.resolveConfigured("movie", "1341338", null, null).toAddonStreamGroups()

        assertEquals(listOf("DramaGo"), groups.map { it.addonName })
        assertNull(groups.single().addonLogo)
        val stream = groups.single().streams.single()
        assertEquals("https://cdn.example/movie/master.m3u8", stream.url)
        assertEquals("DramaGo", stream.addonName)
        assertEquals("DramaGo", stream.name)
        assertEquals(mapOf("User-Agent" to "agent/1.0"), stream.behaviorHints?.proxyHeaders?.request)
    }

    @Test
    fun `a source without headers carries no proxy headers`() = runTest {
        val sources = NativeVodSources(
            listOf(Source(name = "DramaGo", streams = listOf(NativeVodStream(url = "https://cdn.example/a.m3u8")))),
        )

        val stream = sources.resolveConfigured("movie", "1341338", null, null)
            .toAddonStreamGroups().single().streams.single()

        assertEquals("https://cdn.example/a.m3u8", stream.url)
        assertNull(stream.behaviorHints?.proxyHeaders)
    }

    @Test
    fun `a failing source adds no group and does not sink the healthy one`() = runTest {
        val dead = Source(name = "Dead", boom = true)
        val healthy = Source(name = "DramaGo", streams = listOf(NativeVodStream(url = "https://cdn.example/a.m3u8")))
        val failures = mutableListOf<String>()

        val groups = NativeVodSources(listOf(dead, healthy))
            .resolveConfigured("movie", "1341338", null, null, onError = { source, _ -> failures += source.name })
            .toAddonStreamGroups()

        assertEquals(listOf("DramaGo"), groups.map { it.addonName })
        assertEquals(listOf("Dead"), failures)
        assertEquals(1, healthy.resolves)
    }

    @Test
    fun `an unconfigured source is absent - never resolved and never a group`() = runTest {
        val absent = Source(
            name = "Absent",
            isConfigured = false,
            streams = listOf(NativeVodStream(url = "https://cdn.example/x.m3u8")),
        )

        val groups = NativeVodSources(listOf(absent))
            .resolveConfigured("movie", "1341338", null, null)
            .toAddonStreamGroups()

        assertTrue(groups.isEmpty())
        assertEquals(0, absent.resolves)
    }

    @Test
    fun `a source that resolves nothing adds no empty group`() = runTest {
        val empty = Source(name = "Empty")

        val groups = NativeVodSources(listOf(empty))
            .resolveConfigured("movie", "1341338", null, null)
            .toAddonStreamGroups()

        assertTrue(groups.isEmpty())
        assertEquals(1, empty.resolves)
    }
}
