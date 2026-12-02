package com.nuvio.tv.ext.livetv.magis

import com.nuvio.tv.ext.livetv.platform.AndroidMagisCryptoPort
import com.nuvio.tv.ext.livetv.platform.MagisConfigStaleException
import com.nuvio.tv.ext.livetv.platform.MagisPortalClient
import com.nuvio.tv.ext.livetv.platform.MagisRemoteConfig
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

private const val RECOVERY_KEY = "a7af1ed7de1ffddd7bd3fe37ebdffde9ef3fe1ae39edfebf"

private fun hostOf(server: MockWebServer): String = "${server.hostName}:${server.port}"

private fun recoveryConfig(host: String) = MagisRuntimeConfig(
    hosts = listOf(host),
    appId = "com.android.msandroid",
    apkVersion = "49902",
    apkVerHeader = "43404",
    spkgVer = "2025-08-07 05:40:11_36_16_",
    threeDesKeyHex = RECOVERY_KEY,
)

private fun configDoc(host: String) = """
    {
      "schema": 1,
      "updatedAt": "2026-10-07",
      "hosts": ["$host"],
      "appId": "com.android.msandroid",
      "apkVersion": "49902",
      "apkVerHeader": "43405",
      "spkgVer": "2026-01-01 00:00:00_36_16_",
      "threeDesKeyHex": "$RECOVERY_KEY"
    }
""".trimIndent()

/** What a retired host answers to every client. */
private fun staleResponse() =
    MockResponse().setBody("""{"returnCode":"portal200001","errorMessage":"版本已停止使用"}""")

private fun okResponse() = MockResponse().setBody("""{"returnCode":"0"}""")

private class FakeConfigStore : MagisConfigStore {
    var current: MagisRuntimeConfig? = null
    var saveCount = 0
    override fun save(config: MagisRuntimeConfig) {
        current = config
        saveCount++
    }
    override fun read(): MagisRuntimeConfig? = current
}

/**
 * The portal ROTATES hosts: a retired host answers `portal200001` (版本已停止使用) to every
 * client while the cached config still points at it. A `portal200001` must be read as "the
 * cached config is obsolete": invalidate it, fetch the fresh document, and retry the call ONCE
 * against the new hosts — never a loop, and never a silent failure.
 *
 * Everything here is local: three [MockWebServer]s stand for the retired host, the new host and
 * the config document, so the test never touches the real network.
 */
class MagisConfigRecoveryTest {

    /** The whole portal stack, wired the way `LiveTvMagisModule` wires it in production. */
    private class Rig {
        val staleHost: MockWebServer = MockWebServer().apply { start() }
        val freshHost: MockWebServer = MockWebServer().apply { start() }
        val configServer: MockWebServer = MockWebServer().apply { start() }
        val previous: MagisRuntimeConfig = recoveryConfig(hostOf(staleHost))
        val provider = MagisConfigProvider(previous)
        val store = FakeConfigStore()
        val configLogs = mutableListOf<String>()
        val remote = MagisRemoteConfig(
            provider = provider,
            store = store,
            url = configServer.url("/magis-config.json").toString(),
            log = { configLogs += it },
        )
        val holder = MagisCryptoHolder(AndroidMagisCryptoPort) { provider.current.threeDesKeyHex }
        val portalLogs = mutableListOf<String>()
        val portal = MagisPortalClient(
            configProvider = { provider.current },
            cryptoProvider = { holder.get() },
            scheme = "http",
            refreshConfig = {
                remote.invalidate()
                remote.refresh(force = true)
            },
            log = { portalLogs += it },
        )

        fun shutdown() {
            listOf(staleHost, freshHost, configServer).forEach { runCatching { it.shutdown() } }
        }
    }

    @Test(timeout = 15_000)
    fun `portal200001 invalidates the config, refetches it and retries ONCE against the new hosts`() =
        runTest {
            val rig = Rig()
            try {
                rig.staleHost.enqueue(staleResponse())
                rig.freshHost.enqueue(okResponse())
                rig.configServer.enqueue(MockResponse().setBody(configDoc(hostOf(rig.freshHost))))

                val result = rig.portal.call("v8/active", baseFields = false)

                assertTrue("el reintento con los hosts nuevos funciona: $result", result is MagisResult.Ok<*>)
                assertEquals("el host retirado recibió SOLO el primer intento", 1, rig.staleHost.requestCount)
                assertEquals("el reintento fue al host nuevo", 1, rig.freshHost.requestCount)
                assertEquals("la config se refetcheó una vez", 1, rig.configServer.requestCount)
                assertEquals(listOf(hostOf(rig.freshHost)), rig.provider.current.hosts)
                assertTrue("el problema queda diagnosticable en logcat: $rig.portalLogs", rig.portalLogs.isNotEmpty())
            } finally {
                rig.shutdown()
            }
        }

    @Test(timeout = 15_000)
    fun `a FAILED refetch keeps the previous config and propagates a typed, readable error`() =
        runTest {
            val rig = Rig()
            try {
                rig.staleHost.enqueue(staleResponse())
                rig.configServer.enqueue(MockResponse().setResponseCode(500))

                val result = rig.portal.call("v8/active", baseFields = false)

                assertTrue("error tipado: $result", result is MagisResult.RedError)
                val cause = (result as MagisResult.RedError).cause
                assertTrue("tipo propio para la UI: $cause", cause is MagisConfigStaleException)
                val readable = (cause as MagisConfigStaleException).userMessage
                assertTrue("mensaje legible para la UI: '$readable'", readable.isNotBlank())
                assertSame("la config anterior NO se pisa", rig.previous, rig.provider.current)
                assertEquals("no se inventó un config nuevo en disco", 0, rig.store.saveCount)
                assertEquals("el host retirado no se reintenta", 1, rig.staleHost.requestCount)
                assertEquals("sin hosts nuevos no hay segundo intento", 0, rig.freshHost.requestCount)
                assertEquals("el refetch se intentó una vez", 1, rig.configServer.requestCount)
                assertTrue("fallo del fetch diagnosticable: $rig.configLogs", rig.configLogs.isNotEmpty())
                assertTrue("fallo de la recuperación diagnosticable: $rig.portalLogs", rig.portalLogs.isNotEmpty())
            } finally {
                rig.shutdown()
            }
        }

    @Test(timeout = 15_000)
    fun `an unrelated network error does NOT trigger the config refresh`() = runTest {
        val rig = Rig()
        try {
            // Not JSON at all: a transport-level failure, not the portal saying "host retired".
            rig.staleHost.enqueue(MockResponse().setResponseCode(500).setBody("no es json"))

            val result = rig.portal.call("v8/active", baseFields = false)

            assertTrue("sigue siendo un error de transporte: $result", result is MagisResult.RedError)
            assertEquals("un error no relacionado NO refresca la config", 0, rig.configServer.requestCount)
            assertSame("la config queda intacta", rig.previous, rig.provider.current)
        } finally {
            rig.shutdown()
        }
    }

    @Test(timeout = 15_000)
    fun `a retry that is STILL portal200001 stops after one retry and surfaces the typed error`() =
        runTest {
            val rig = Rig()
            try {
                rig.staleHost.enqueue(staleResponse())
                rig.freshHost.enqueue(staleResponse())
                rig.configServer.enqueue(MockResponse().setBody(configDoc(hostOf(rig.freshHost))))

                val result = rig.portal.call("v8/active", baseFields = false)

                assertTrue("error tipado: $result", result is MagisResult.RedError)
                assertTrue((result as MagisResult.RedError).cause is MagisConfigStaleException)
                assertEquals("UN refetch, nunca un bucle", 1, rig.configServer.requestCount)
                assertEquals("un solo intento por host retirado", 1, rig.staleHost.requestCount)
                assertEquals("un solo reintento", 1, rig.freshHost.requestCount)
            } finally {
                rig.shutdown()
            }
        }
}
