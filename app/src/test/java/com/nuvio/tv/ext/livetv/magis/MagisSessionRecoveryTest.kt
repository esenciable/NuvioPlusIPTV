package com.nuvio.tv.ext.livetv.magis

import com.nuvio.tv.ext.livetv.platform.AndroidMagisCryptoPort
import com.nuvio.tv.ext.livetv.platform.MagisConfigStaleException
import com.nuvio.tv.ext.livetv.platform.MagisPortalClient
import com.nuvio.tv.ext.livetv.platform.MagisRemoteConfig
import com.nuvio.tv.ext.livetv.platform.StoredSessionRecovery
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

private const val SESSION_KEY = "a7af1ed7de1ffddd7bd3fe37ebdffde9ef3fe1ae39edfebf"

/** The `sn` the retired portal minted, and the one the new portal hands out on renewal. */
private const val OLD_SN = "SN-del-portal-viejo"
private const val NEW_SN = "SN-del-portal-nuevo"

private const val OLD_USER_ID = "u-viejo"
private const val OLD_TOKEN = "t-viejo"

private fun hostOf(server: MockWebServer): String = "${server.hostName}:${server.port}"

private fun sessionConfig(host: String) = MagisRuntimeConfig(
    hosts = listOf(host),
    appId = "com.android.msandroid",
    apkVersion = "49902",
    apkVerHeader = "43404",
    spkgVer = "2025-08-07 05:40:11_36_16_",
    threeDesKeyHex = SESSION_KEY,
)

private fun sessionConfigDoc(host: String) = """
    {
      "schema": 1,
      "updatedAt": "2026-10-07",
      "hosts": ["$host"],
      "appId": "com.android.msandroid",
      "apkVersion": "49902",
      "apkVerHeader": "43405",
      "spkgVer": "2026-01-01 00:00:00_36_16_",
      "threeDesKeyHex": "$SESSION_KEY"
    }
""".trimIndent()

/** What a retired host answers to every client. */
private fun staleResponse() =
    MockResponse().setBody("""{"returnCode":"portal200001","errorMessage":"版本已停止使用"}""")

private fun okResponse() = MockResponse().setBody("""{"returnCode":"0"}""")

/** A plain `returnCode: 0` answer carrying whatever fields the caller reads. */
private fun portalOk(fields: String) = MockResponse().setBody("{\"returnCode\":\"0\"$fields}")

private class InMemoryConfigStore : MagisConfigStore {
    var current: MagisRuntimeConfig? = null
    var saveCount = 0
    override fun save(config: MagisRuntimeConfig) {
        current = config
        saveCount++
    }
    override fun read(): MagisRuntimeConfig? = current
}

/** The persisted session, in memory: `clear` is what the recovery uses to drop the dead `sn`. */
private class InMemorySessionStore : MagisSessionStore {
    var current: StoredSession? = null
    var clearCount = 0
    override fun save(s: StoredSession) { current = s }
    override fun read(): StoredSession? = current
    fun clear() {
        current = null
        clearCount++
    }
}

/**
 * The OTHER half of a host rotation. The config recovery already works, but the app PERSISTS the
 * session (`userId` + `sn`) and reuses it across launches: the stored `sn` was minted against the
 * retired portal and does not exist on the new hosts, so a retry with it repeats exactly the same
 * `portal200001` the recovery was supposed to fix (observed on device: "la recuperación de config
 * no alcanzó: portal portal200001").
 *
 * So `portal200001` must invalidate the session too: drop it, refetch the config, activate a new
 * device ONCE and only then retry ONCE — with the NEW `sn`. And it must stay bounded: one
 * renewal, one retry, one refetch per operation, never a loop.
 *
 * Everything here is local: [MockWebServer]s stand for the retired host, the new host and the
 * config document, so the test never touches the real network.
 */
class MagisSessionRecoveryTest {

    /** The whole portal stack, wired the way `LiveTvMagisModule` wires it in production. */
    private class Rig {
        val staleHost: MockWebServer = MockWebServer().apply { start() }
        val freshHost: MockWebServer = MockWebServer().apply { start() }
        val configServer: MockWebServer = MockWebServer().apply { start() }

        val oldConfig: MagisRuntimeConfig = sessionConfig(hostOf(staleHost))
        val configProvider = MagisConfigProvider(oldConfig)
        val configStore = InMemoryConfigStore()
        val remote = MagisRemoteConfig(
            provider = configProvider,
            store = configStore,
            url = configServer.url("/magis-config.json").toString(),
            log = {},
        )
        val holder = MagisCryptoHolder(AndroidMagisCryptoPort) { configProvider.current.threeDesKeyHex }
        val store = InMemorySessionStore().apply {
            // What a device carries across launches after the portal rotated: the OLD identity.
            current = StoredSession(userId = OLD_USER_ID, userToken = OLD_TOKEN, sn = OLD_SN)
        }
        val portalLogs = mutableListOf<String>()

        /** Built lazily: the session is created over the very portal that takes the renewal hook. */
        private val session: MagisSession by lazy { MagisSession(portal, store, MagisDevice(AndroidMagisCryptoPort)) }
        val portal: MagisPortalClient = MagisPortalClient(
            configProvider = { configProvider.current },
            cryptoProvider = { holder.get() },
            snProvider = { store.read()?.sn.orEmpty() },
            scheme = "http",
            refreshConfig = {
                remote.invalidate()
                remote.refresh(force = true)
            },
            sessionRecovery = StoredSessionRecovery(
                store = store,
                clearStored = { store.clear() },
                session = { session },
            ),
            log = { portalLogs += it },
        )

        /** Drains the recorded requests (paths + bodies) off a server, in arrival order. */
        fun requests(server: MockWebServer): List<RecordedRequest> =
            (0 until server.requestCount).mapNotNull { server.takeRequest(1, TimeUnit.SECONDS) }

        fun paths(server: MockWebServer): List<String> =
            requests(server).map { it.path.orEmpty().removePrefix("/api/portalCore/") }

        /** The decrypted device dict the client actually sent: the `sn` lives there. */
        fun bodyOf(request: RecordedRequest): MagisJsonObject =
            MagisJsonObject(
                MagisCrypto(AndroidMagisCryptoPort, SESSION_KEY).decryptBlob(request.body.readUtf8()),
            )

        fun shutdown() {
            listOf(staleHost, freshHost, configServer).forEach { runCatching { it.shutdown() } }
        }
    }

    /** The two answers a successful renewal needs: `v3/snToken`, then `v8/active`. */
    private fun enqueueRenewal(rig: Rig) {
        rig.freshHost.enqueue(portalOk(",\"snToken\":\"ST-nuevo\",\"sn\":\"$NEW_SN\""))
        rig.freshHost.enqueue(portalOk(",\"userId\":\"u-nuevo\",\"userToken\":\"t-nuevo\""))
    }

    @Test(timeout = 20_000)
    fun `portal200001 clears the session, reactivates it and retries ONCE with the NEW sn`() = runTest {
        val rig = Rig()
        try {
            rig.staleHost.enqueue(staleResponse())
            rig.configServer.enqueue(MockResponse().setBody(sessionConfigDoc(hostOf(rig.freshHost))))
            enqueueRenewal(rig)
            rig.freshHost.enqueue(okResponse())

            val result = rig.portal.call(
                "getNextColumns",
                baseFields = true,
                userId = OLD_USER_ID,
                userToken = OLD_TOKEN,
            )

            assertTrue("la recuperación completa funciona: $result", result is MagisResult.Ok<*>)

            // The retired host saw ONLY the first attempt, carrying the identity it minted.
            val staleRequests = rig.requests(rig.staleHost)
            assertEquals(listOf("getNextColumns"), staleRequests.map { it.path.orEmpty().removePrefix("/api/portalCore/") })
            assertEquals("el primer intento usa la sesión vieja", OLD_SN, rig.bodyOf(staleRequests[0]).getString("sn"))

            // ONE refetch of the config.
            assertEquals("un solo refetch de la config", 1, rig.configServer.requestCount)
            assertEquals(listOf(hostOf(rig.freshHost)), rig.configProvider.current.hosts)

            // The session is dropped ONCE, before anything is minted.
            assertEquals("la sesión vieja se limpió", 1, rig.store.clearCount)

            // Renewal happens on the NEW host, exactly once, and BEFORE the retry.
            val freshPaths = rig.paths(rig.freshHost)
            assertEquals(
                "re-activar una sola vez y después reintentar: $freshPaths",
                listOf("v3/snToken", "v8/active", "getNextColumns"),
                freshPaths,
            )

            val persisted = rig.store.read()
            assertEquals("la sesión queda con el sn NUEVO", NEW_SN, persisted?.sn)
            assertEquals("u-nuevo", persisted?.userId)
            assertEquals("t-nuevo", persisted?.userToken)

            assertTrue("la recuperación queda diagnosticable: ${rig.portalLogs}", rig.portalLogs.isNotEmpty())
        } finally {
            rig.shutdown()
        }
    }

    @Test(timeout = 20_000)
    fun `the retry carries the sn AND the identity the renewal just activated`() = runTest {
        val rig = Rig()
        try {
            rig.staleHost.enqueue(staleResponse())
            rig.configServer.enqueue(MockResponse().setBody(sessionConfigDoc(hostOf(rig.freshHost))))
            enqueueRenewal(rig)
            rig.freshHost.enqueue(okResponse())

            rig.portal.call("getNextColumns", baseFields = true, userId = OLD_USER_ID, userToken = OLD_TOKEN)

            val retried = rig.bodyOf(rig.requests(rig.freshHost).last())
            assertEquals("el reintento usa el sn NUEVO", NEW_SN, retried.getString("sn"))
            assertEquals("no la credencial capturada por el llamador", "u-nuevo", retried.getString("userId"))
            assertEquals("no la credencial capturada por el llamador", "t-nuevo", retried.getString("userToken"))
        } finally {
            rig.shutdown()
        }
    }

    @Test(timeout = 20_000)
    fun `a FAILED reactivation keeps the good config, leaves the session clean and propagates a typed error`() =
        runTest {
            val rig = Rig()
            try {
                rig.staleHost.enqueue(staleResponse())
                rig.configServer.enqueue(MockResponse().setBody(sessionConfigDoc(hostOf(rig.freshHost))))
                // The new host answers the mint with a transport failure.
                rig.freshHost.enqueue(MockResponse().setResponseCode(500).setBody("no es json"))

                val result = rig.portal.call(
                    "getNextColumns",
                    baseFields = true,
                    userId = OLD_USER_ID,
                    userToken = OLD_TOKEN,
                )

                assertTrue("error tipado: $result", result is MagisResult.RedError)
                val cause = (result as MagisResult.RedError).cause
                assertTrue("tipo propio para la UI: $cause", cause is MagisConfigStaleException)
                val readable = (cause as MagisConfigStaleException).userMessage
                assertTrue("mensaje legible para la UI: '$readable'", readable.isNotBlank())

                // The GOOD (fresh) config stays: a failed renewal must not roll it back.
                assertEquals(listOf(hostOf(rig.freshHost)), rig.configProvider.current.hosts)
                assertEquals("la config buena quedó persistida", 1, rig.configStore.saveCount)

                assertNull("la sesión queda limpia", rig.store.read())
                assertEquals("el host retirado no se reintenta", 1, rig.staleHost.requestCount)
                val freshPaths = rig.paths(rig.freshHost)
                assertEquals(
                    "sin re-activación no se reintenta la operación",
                    listOf("v3/snToken"),
                    freshPaths,
                )
                assertTrue(
                    "el fallo de la re-activación queda en logcat: ${rig.portalLogs}",
                    rig.portalLogs.isNotEmpty(),
                )
            } finally {
                rig.shutdown()
            }
        }

    @Test(timeout = 20_000)
    fun `an unrelated network error does NOT touch the session or the config`() = runTest {
        val rig = Rig()
        try {
            // Not JSON at all: a transport-level failure, not the portal saying "host retired".
            rig.staleHost.enqueue(MockResponse().setResponseCode(500).setBody("no es json"))

            val result = rig.portal.call(
                "getNextColumns",
                baseFields = true,
                userId = OLD_USER_ID,
                userToken = OLD_TOKEN,
            )

            assertTrue("sigue siendo un error de transporte: $result", result is MagisResult.RedError)
            assertEquals("un error no relacionado NO refresca la config", 0, rig.configServer.requestCount)
            assertEquals("ni limpia la sesión", 0, rig.store.clearCount)
            assertEquals("la sesión queda intacta", OLD_SN, rig.store.read()?.sn)
            assertSame("la config queda intacta", rig.oldConfig, rig.configProvider.current)
            assertEquals("no se mintió nada", 0, rig.freshHost.requestCount)
        } finally {
            rig.shutdown()
        }
    }

    @Test(timeout = 20_000)
    fun `a second portal200001 stops after the single retry, with no second refetch or renewal`() = runTest {
        val rig = Rig()
        try {
            rig.staleHost.enqueue(staleResponse())
            rig.configServer.enqueue(MockResponse().setBody(sessionConfigDoc(hostOf(rig.freshHost))))
            enqueueRenewal(rig)
            // The retry itself is rejected as retired: the recovery must stop here.
            rig.freshHost.enqueue(staleResponse())

            val result = rig.portal.call(
                "getNextColumns",
                baseFields = true,
                userId = OLD_USER_ID,
                userToken = OLD_TOKEN,
            )

            assertTrue("error tipado: $result", result is MagisResult.RedError)
            assertTrue((result as MagisResult.RedError).cause is MagisConfigStaleException)
            assertEquals("UN refetch, nunca un bucle", 1, rig.configServer.requestCount)
            assertEquals("el host retirado recibe un solo intento", 1, rig.staleHost.requestCount)
            val freshPaths = rig.paths(rig.freshHost)
            assertEquals(
                "una sola re-activación y un solo reintento: $freshPaths",
                listOf("v3/snToken", "v8/active", "getNextColumns"),
                freshPaths,
            )
            assertEquals("la sesión nueva se conserva para la próxima", NEW_SN, rig.store.read()?.sn)
            assertTrue(rig.portalLogs.isNotEmpty())
        } finally {
            rig.shutdown()
        }
    }
}
