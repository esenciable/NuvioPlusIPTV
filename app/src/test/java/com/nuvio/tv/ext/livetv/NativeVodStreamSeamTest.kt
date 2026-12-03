package com.nuvio.tv.ext.livetv

import android.content.Context
import com.nuvio.tv.core.debrid.DebridStreamPresentation
import com.nuvio.tv.core.debrid.LocalDebridAvailabilityService
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.network.SourceNetworkRecovery
import com.nuvio.tv.core.plugin.PluginManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.core.usenet.BuiltInUsenetService
import com.nuvio.tv.core.usenet.UsenetSourceConfiguration
import com.nuvio.tv.core.usenet.UsenetSourceSettings
import com.nuvio.tv.data.local.DebridSettingsDataStore
import com.nuvio.tv.data.mediaserver.ServerStreams
import com.nuvio.tv.data.remote.api.AddonApi
import com.nuvio.tv.data.remote.dto.StreamDto
import com.nuvio.tv.data.remote.dto.StreamResponseDto
import com.nuvio.tv.data.repository.StreamRepositoryImpl
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.AddonResource
import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.DebridSettings
import com.nuvio.tv.domain.repository.AddonRepository
import com.nuvio.tv.ext.livetv.data.NativeVodSources
import com.nuvio.tv.ext.livetv.domain.NativeVodSource
import com.nuvio.tv.ext.livetv.domain.NativeVodStream
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test
import retrofit2.Response

/**
 * El seam que hace entrar a [NativeVodSources] al pipeline de streams: el grupo nativo se emite por
 * el MISMO canal que los grupos de addons/scrapers y el cierre del canal lo espera.
 *
 * Lo que este archivo cuida es el conteo: el flujo cierra su `resultChannel` cuando terminan
 * `totalJobs` trabajos, así que un trabajo nativo sin contar cierra el canal ANTES de que el grupo
 * llegue y la pantalla nunca lo muestra — el error clásico de este seam. La fuente nativa de prueba
 * duerme para ser siempre el último trabajo en terminar: si el conteo no la incluye, su grupo se
 * pierde de forma determinista; si el conteo la cuenta dos veces, el flujo no termina nunca y el
 * `withTimeout` falla la prueba.
 */
class NativeVodStreamSeamTest {

    private class Source(
        override val name: String,
        override val isConfigured: Boolean = true,
        private val streams: List<NativeVodStream> = emptyList(),
        private val boom: Boolean = false,
        private val delayMs: Long = 0,
    ) : NativeVodSource {
        var resolves = 0

        override suspend fun resolve(
            type: String,
            videoId: String,
            season: Int?,
            episode: Int?,
        ): List<NativeVodStream> {
            resolves++
            if (delayMs > 0) delay(delayMs)
            if (boom) throw IllegalStateException("portal down")
            return streams
        }
    }

    @Test
    fun `a configured native source arrives as its own group beside the addon group`() = runBlocking {
        val source = Source(
            name = "DramaGo",
            streams = listOf(
                NativeVodStream(
                    url = "https://cdn.example/movie/master.m3u8",
                    headers = mapOf("User-Agent" to "agent/1.0"),
                ),
            ),
            delayMs = 200,
        )

        val groups = search(newRepository(NativeVodSources(listOf(source))))

        assertEquals(setOf("Fast Addon", "DramaGo"), groups.map { it.addonName }.toSet())
        val native = groups.single { it.addonName == "DramaGo" }
        assertEquals(1, native.streams.size)
        assertEquals("https://cdn.example/movie/master.m3u8", native.streams.single().url)
        assertEquals(mapOf("User-Agent" to "agent/1.0"), native.streams.single().behaviorHints?.proxyHeaders?.request)
        assertEquals(1, source.resolves)
    }

    @Test
    fun `a failing native source adds no group and leaves the addon group untouched`() = runBlocking {
        val groups = search(newRepository(NativeVodSources(listOf(Source(name = "Dead", boom = true, delayMs = 200)))))

        assertEquals(listOf("Fast Addon"), groups.map { it.addonName })
        assertEquals(1, groups.single().streams.size)
    }

    @Test
    fun `an unconfigured native source is never resolved and adds no group`() = runBlocking {
        val source = Source(
            name = "Absent",
            isConfigured = false,
            streams = listOf(NativeVodStream(url = "https://cdn.example/absent.m3u8")),
            delayMs = 200,
        )

        val groups = search(newRepository(NativeVodSources(listOf(source))))

        assertEquals(listOf("Fast Addon"), groups.map { it.addonName })
        assertEquals(0, source.resolves)
    }

    private suspend fun search(repository: StreamRepositoryImpl): List<AddonStreams> =
        withTimeout(15_000) {
            repository.getStreamsFromAllAddons(type = "movie", videoId = "tt1341338")
                .toList()
                .last()
                .let { result -> (result as NetworkResult.Success).data }
        }

    private fun newRepository(nativeVodSources: NativeVodSources): StreamRepositoryImpl {
        val api = mockk<AddonApi>()
        coEvery { api.getStreams(any()) } returns Response.success(
            StreamResponseDto(streams = listOf(StreamDto(name = "Fast Stream", url = "https://stream.example/video.m3u8"))),
        )
        coEvery { api.getMeta(any()) } returns Response.error(404, "not found".toResponseBody())

        val addonRepository = mockk<AddonRepository>()
        every { addonRepository.getInstalledAddons() } returns flowOf(listOf(streamAddon()))

        val pluginManager = mockk<PluginManager>(relaxed = true)
        every { pluginManager.pluginsEnabled } returns flowOf(false)
        every { pluginManager.enabledScrapers } returns flowOf(emptyList())
        every { pluginManager.groupStreamsByRepository } returns flowOf(false)
        every { pluginManager.repositories } returns flowOf(emptyList())

        val profileManager = mockk<ProfileManager>(relaxed = true)
        every { profileManager.activeProfileId } returns MutableStateFlow(1)

        val debridSettingsDataStore = mockk<DebridSettingsDataStore>()
        every { debridSettingsDataStore.settings } returns flowOf(DebridSettings())

        val presentation = mockk<DebridStreamPresentation>()
        every { presentation.apply(any(), any<DebridSettings>(), any(), any()) } answers {
            firstArg<List<AddonStreams>>()
        }
        val availability = mockk<LocalDebridAvailabilityService>()
        coEvery { availability.markChecking(any()) } coAnswers { firstArg<List<AddonStreams>>() }
        coEvery { availability.annotateCachedAvailability(any()) } coAnswers { firstArg<List<AddonStreams>>() }

        val serverStreams = mockk<ServerStreams>()
        every { serverStreams.isNativeRequest(any()) } returns false
        every { serverStreams.revision } returns 0
        every { serverStreams.sources(any(), any(), any(), any(), any()) } returns emptyList()

        return StreamRepositoryImpl(
            context = mockk<Context>(relaxed = true),
            api = api,
            addonRepository = addonRepository,
            pluginManager = pluginManager,
            profileManager = profileManager,
            debridSettingsDataStore = debridSettingsDataStore,
            tmdbService = mockk<TmdbService>(relaxed = true),
            debridStreamPresentation = presentation,
            localDebridAvailabilityService = availability,
            usenetSourceSettings = mockk {
                every { read(any()) } returns UsenetSourceConfiguration()
            },
            builtInUsenetService = mockk(relaxed = true) {
                every { search(any(), any(), any(), any(), any()) } returns emptyFlow()
            },
            serverStreams = serverStreams,
            networkRecovery = mockk {
                every { generation } returns MutableStateFlow(0L)
            },
            nativeVodSources = nativeVodSources,
        )
    }

    private fun streamAddon(): Addon = Addon(
        id = "fast-addon",
        name = "Fast Addon",
        version = "1.0.0",
        description = null,
        logo = null,
        baseUrl = "https://addon.example",
        catalogs = emptyList(),
        types = emptyList(),
        resources = listOf(AddonResource(name = "stream", types = listOf("movie"), idPrefixes = listOf("tt"))),
    )
}
