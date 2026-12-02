package com.nuvio.tv.ext.livetv.magis

import com.nuvio.tv.ext.livetv.platform.AndroidMagisCryptoPort
import com.nuvio.tv.ext.livetv.platform.MagisPortalClient
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The handshake body must be the one the WORKING web client sends
 * (`apps/nuvio-tv-web/js/core/magis/magisSession.js`): a device fingerprint spread flat into
 * `v3/snToken` AND into `v8/active`, plus the 15-field device dict the portal client glues on.
 *
 * Asserted end-to-end through the real [MagisPortalClient] (decrypting the wire body), because
 * the dict is assembled in two places: `MagisSession` supplies the fingerprint and the
 * `v8/active` bean, `MagisPortalClient` appends the device dict.
 */
class MagisHandshakePayloadTest {

    private val key = "a7af1ed7de1ffddd7bd3fe37ebdffde9ef3fe1ae39edfebf"

    /** Verbatim from `createDeviceDict(config, sn)` in the web session. */
    private val webDeviceDictFields = listOf(
        "loginType", "appLanguage", "apkVersion", "sysVersion", "appId", "hardwareInfo",
        "model", "product", "cpu", "B29", "reserve1", "deviceToken", "sn", "drmId", "sdkVer",
    )

    /** Verbatim from the web's `v8/active` bean (fingerprint and dict excluded). */
    private val webActiveBeanFields = listOf(
        "snToken", "authVersion", "authCode", "preCode", "macAddr", "reserve1", "openNum",
        "channel", "matadata", "signdata",
    )

    private class FakeStore(var current: StoredSession? = null) : MagisSessionStore {
        override fun save(s: StoredSession) { current = s }
        override fun read(): StoredSession? = current
    }

    /** Answers per path and records every decrypted body + raw request, in arrival order. */
    private class RecordingDispatcher(
        private val crypto: MagisCrypto,
        /** path -> the answers to hand out, one per call; the last one repeats. */
        private val script: Map<String, List<String>> = emptyMap(),
    ) : Dispatcher() {
        val bodies = mutableListOf<Pair<String, MagisJsonObject>>()
        val requests = mutableListOf<RecordedRequest>()
        private val served = mutableMapOf<String, Int>()

        override fun dispatch(request: RecordedRequest): MockResponse {
            val path = request.path.orEmpty().substringAfter("/api/portalCore/")
            bodies += path to MagisJsonObject(crypto.decryptBlob(request.body.readUtf8()))
            requests += request
            val answers = script[path]
            val answer = if (answers.isNullOrEmpty()) {
                okEnvelope(path)
            } else {
                val n = served.getOrElse(path) { 0 }
                served[path] = n + 1
                answers[minOf(n, answers.size - 1)]
            }
            return MockResponse().setBody(answer)
        }

        private fun okEnvelope(path: String): String = when (path) {
            "v3/snToken" -> """{"returnCode":"0","snToken":"ST-1","userId":"u1","userToken":"t1"}"""
            else -> """{"returnCode":"0","userId":"u1","userToken":"t1"}"""
        }
    }

    private fun config(host: String) = MagisRuntimeConfig(
        hosts = listOf(host),
        appId = "com.android.msandroid",
        apkVersion = "49902",
        apkVerHeader = "43404",
        spkgVer = "2025-08-07 05:40:11_36_16_",
        threeDesKeyHex = key,
    )

    private fun start(
        store: MagisSessionStore = FakeStore(),
        script: Map<String, List<String>> = emptyMap(),
    ): Triple<MockWebServer, RecordingDispatcher, MagisSession> {
        val server = MockWebServer()
        val dispatcher = RecordingDispatcher(MagisCrypto(AndroidMagisCryptoPort, key), script)
        server.dispatcher = dispatcher
        server.start()
        val holder = MagisCryptoHolder(AndroidMagisCryptoPort) { key }
        val session = MagisSession(
            MagisPortalClient(
                configProvider = { config("${server.hostName}:${server.port}") },
                cryptoProvider = { holder.get() },
                // Wired exactly like `LiveTvMagisModule`: the dict's `sn` comes from the store.
                snProvider = { store.read()?.sn.orEmpty() },
                scheme = "http",
                log = {},
            ),
            store,
            MagisDevice(AndroidMagisCryptoPort),
        )
        return Triple(server, dispatcher, session)
    }

    /** Exact field-set assertion without exposing the JSON internals from the production API. */
    private fun assertFieldsExactly(expected: List<String>, body: MagisJsonObject) {
        val missing = expected.filterNot { body.has(it) }
        assertTrue("faltan campos que la web envía: $missing", missing.isEmpty())
        assertEquals("campos de más respecto de la web", expected.size, body.length())
    }

    @Test(timeout = 20_000)
    fun `the mint body carries exactly the web's fingerprint plus device dict`() = runTest {
        val (server, dispatcher, session) = start()
        try {
            val handshake = session.ensureAnonymous()
            assertTrue("handshake falló: $handshake", handshake is MagisResult.Ok)
            val mint = dispatcher.bodies.first { it.first == "v3/snToken" }.second
            assertFieldsExactly(MagisDeviceTest.WEB_FINGERPRINT_FIELDS + webDeviceDictFields, mint)
        } finally {
            server.shutdown()
        }
    }

    @Test(timeout = 20_000)
    fun `the activation body carries the web's fingerprint too`() = runTest {
        val (server, dispatcher, session) = start()
        try {
            val handshake = session.ensureAnonymous()
            assertTrue("handshake falló: $handshake", handshake is MagisResult.Ok)
            val active = dispatcher.bodies.first { it.first == "v8/active" }.second
            // `reserve1` is in both the bean and the dict, so the union is one field shorter.
            assertFieldsExactly(
                (MagisDeviceTest.WEB_FINGERPRINT_FIELDS + webActiveBeanFields + webDeviceDictFields)
                    .distinct(),
                active,
            )
        } finally {
            server.shutdown()
        }
    }

    @Test(timeout = 20_000)
    fun `mint and activation of one handshake send the SAME fingerprint`() = runTest {
        val (server, dispatcher, session) = start()
        try {
            val handshake = session.ensureAnonymous()
            assertTrue("handshake falló: $handshake", handshake is MagisResult.Ok)
            val mint = dispatcher.bodies.first { it.first == "v3/snToken" }.second
            val active = dispatcher.bodies.first { it.first == "v8/active" }.second
            MagisDeviceTest.WEB_FINGERPRINT_FIELDS.forEach { field ->
                assertEquals("campo $field", mint.optString(field), active.optString(field))
            }
            // The mint introduces the device (sn empty, like the web); the activation carries it.
            assertEquals("", mint.optString("sn"))
            assertTrue("la activación debe llevar el sn derivado", active.optString("sn").isNotBlank())
        } finally {
            server.shutdown()
        }
    }

    @Test(timeout = 20_000)
    fun `the mint never carries the dead device's sn`() = runTest {
        val (server, dispatcher, session) = start(
            store = FakeStore(StoredSession(userId = "", userToken = "", sn = "deadSN")),
            script = mapOf(
                "v8/active" to listOf(
                    // Reactivating the stored (dead) device: "that device no longer works".
                    """{"returnCode":"aaa100080","errorMessage":"invalid snToken"}""",
                    """{"returnCode":"0","userId":"u1","userToken":"t1"}""",
                ),
            ),
        )
        try {
            session.ensureAnonymous()
            val mint = dispatcher.bodies.first { it.first == "v3/snToken" }.second
            // The web mints with `sn: ""`; carrying the retired device's sn re-binds the mint to
            // it and the portal answers with the handshake rejection.
            assertEquals("", mint.optString("sn"))
        } finally {
            server.shutdown()
        }
    }

    @Test(timeout = 20_000)
    fun `the handshake sends the web's headers`() = runTest {
        val (server, dispatcher, session) = start()
        try {
            val handshake = session.ensureAnonymous()
            assertTrue("handshake falló: $handshake", handshake is MagisResult.Ok)
            val request = dispatcher.requests.first()
            assertEquals("com.android.msandroid", request.getHeader("apk"))
            assertEquals("43404", request.getHeader("apkVer"))
            assertEquals("2025-08-07 05:40:11_36_16_", request.getHeader("spkgVer"))
            assertEquals("okhttp/3.12.12", request.getHeader("User-Agent"))
            assertEquals("application/json", request.getHeader("Content-Type"))
        } finally {
            server.shutdown()
        }
    }
}
