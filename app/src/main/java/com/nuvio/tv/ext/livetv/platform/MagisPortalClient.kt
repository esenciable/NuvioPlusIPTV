package com.nuvio.tv.ext.livetv.platform

import com.nuvio.tv.ext.livetv.magis.MagisCrypto
import com.nuvio.tv.ext.livetv.magis.MagisJsonObject
import com.nuvio.tv.ext.livetv.magis.MagisPortalLike
import com.nuvio.tv.ext.livetv.magis.MagisResult
import com.nuvio.tv.ext.livetv.magis.MagisRuntimeConfig
import com.nuvio.tv.ext.livetv.magis.StoredSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Talks directly to the Magis portal over OkHttp. Three things aren't negotiable (if missing,
 * the portal answers "版本已停止使用" or 未登录):
 *  - the body goes encrypted with [MagisCrypto] (hex(base64(3DES))), never bare JSON;
 *  - EVERY body gets [deviceDict]'s ~15 fields glued on (the app's interceptor);
 *  - the `apk` / `apkVer` / `spkgVer` headers always go.
 *
 * Lives outside the portable `magis` package because OkHttp is a client choice, not protocol:
 * the mobile client brings its own HTTP stack and implements [MagisPortalLike] with it.
 *
 * [hosts] arrives through [MagisRuntimeConfig] so tests can point the client at a local server;
 * the real values are injected by whoever wires the config (see [MagisRuntimeConfig]'s M4 note).
 *
 * **Host rotation recovery.** The portal retires hosts: a retired one answers `portal200001`
 * (版本已停止使用, "esta versión dejó de usarse") to EVERY client while our cached config still
 * points at it. That answer is the signal that the caches are obsolete, so it is never handed to
 * the callers as an ordinary portal rejection: the recovery invalidates BOTH caches, fetches the
 * fresh config, re-activates the device session and only then retries the call ONE time (new
 * hosts, new key, new headers, new `sn`). See [recover] for the fixed order.
 *
 * The retry is never recursive — a second `portal200001` stops and surfaces
 * [MagisConfigStaleException] — so one operation costs at most one refetch, one session renewal
 * and two attempts.
 */
internal class MagisPortalClient(
    /** Runtime config, read PER USE: hosts, `appId`, `apkVer` and `spkgVer` rotate with the
     *  portal, and the remote config lands while the process is alive (see `MagisConfigProvider`).
     *  Capturing a snapshot here would freeze the values from app start until restart. */
    private val configProvider: () -> MagisRuntimeConfig,
    /** Crypto, read PER USE: rebuilt only when the config's 3DES key actually changes. */
    private val cryptoProvider: () -> MagisCrypto?,
    /** The minted device's `sn`, read on every call: the session mints it and changes it live. */
    private val snProvider: () -> String = { "" },
    /** `https` in production; `http` exists so tests can point this at a MockWebServer. */
    private val scheme: String = "https",
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build(),
    /**
     * Recovery hook for a rotated portal: invalidates the cached config and fetches a fresh
     * document, returning it — or `null` when the refetch failed (the previous config is then
     * still in [configProvider]). Wired to `MagisRemoteConfig`'s forced refresh by DI.
     *
     * `null` disables the recovery, which is what a client with a FIXED config wants (tests, the
     * mobile build): a `portal200001` then surfaces as the ordinary portal rejection.
     */
    private val refreshConfig: (suspend () -> MagisRuntimeConfig?)? = null,
    /**
     * Renewal of the PERSISTED device session, wired to the session store by DI.
     *
     * A host rotation invalidates the saved `sn` too: it was minted against the retired portal and
     * the new hosts don't know it, so a retry carrying it repeats the exact same `portal200001`
     * (observed on device: "la recuperación de config no alcanzó"). This hook drops the saved
     * session, and mints + activates a new device ONCE, after the fresh config.
     *
     * `null` (mobile build, tests with a fixed session) leaves the recovery config-only.
     */
    private val sessionRecovery: MagisSessionRecovery? = null,
    /** Warning sink, one line per recovery event (tests capture it; prod goes to logcat). */
    private val log: (String) -> Unit = { android.util.Log.w(LOG_TAG, it) },
) : MagisPortalLike {

    /** The web client's media type, verbatim: it sends `application/json`, no charset. */
    private val jsonType = "application/json".toMediaType()

    /** Minimum pace between calls: a small courtesy gap between portal calls (measured live —
     *  see the RATE_LIMIT_MS note below; the TS reference paced 400 ms, the JS plugin none). */
    private val rateLimit = Mutex()
    private var lastCallMs = 0L

    /** Host that worked last time: tried first so as not to pay a dead host's timeout every call. */
    @Volatile
    private var preferredHost: String? = null

    /** Set while a recovery is running: its OWN calls come back through [call] (the session
     *  renewal is a portal call too) and must not start a nested recovery. */
    private val recovering = AtomicBoolean(false)

    override suspend fun call(
        path: String,
        bean: Map<String, Any?>,
        baseFields: Boolean,
        userId: String,
        userToken: String,
        sn: String?,
    ): MagisResult<MagisJsonObject> {
        val first = attempt(path, bean, baseFields, userId, userToken, sn)
        if (!first.isStaleConfig()) return first

        // Host retired: the cached config (and, usually, the saved session) is the problem, not
        // the call. Recover ONCE — and never from inside the recovery's own calls: re-renewing
        // the session from a call made by `ensureAnonymous` would deadlock on its non-reentrant
        // mutex. Those keep the portal's answer so the renewal fails cleanly instead of hanging.
        if (!recovering.compareAndSet(false, true)) return first
        return try {
            recover(path, bean, baseFields, userId, userToken, sn)
        } finally {
            recovering.set(false)
        }
    }

    /**
     * The fixed order of a host-rotation recovery, one pass each: invalidate both caches, refetch
     * the config, re-activate the session, retry the call exactly once.
     */
    private suspend fun recover(
        path: String,
        bean: Map<String, Any?>,
        baseFields: Boolean,
        userId: String,
        userToken: String,
        sn: String?,
    ): MagisResult<MagisJsonObject> {
        // `v3/snToken`/`v8/active` ARE the session handshake: their caller is the code minting
        // the device, and `MagisSession.ensureAnonymous` holds its mutex while it does. Renewing
        // the session from here would wait on that same mutex forever, so those paths get the
        // fresh config alone — which is exactly what that handshake needs to work.
        val renewIdentity = sessionRecovery != null && path !in SESSION_HANDSHAKE
        log(
            if (renewIdentity) {
                "$STALE_CONFIG_CODE en '$path': config y sesión cacheadas obsoletas, " +
                    "invalidando ambas y refrescando"
            } else {
                "$STALE_CONFIG_CODE en '$path': config cacheada obsoleta, invalidando y refetcheando"
            },
        )

        // 1. Invalidate BOTH caches BEFORE the refetch. The saved `sn` only exists on the portal
        //    that minted it, so the retry must never carry it.
        if (renewIdentity) {
            runCatching { sessionRecovery?.clear() }.onFailure { e ->
                log("no se pudo limpiar la sesión persistida: ${e.message ?: e.javaClass.simpleName}")
            }
        }

        // 2. Fresh config (skips the TTL; a failed fetch keeps the previous one).
        val fresh = runCatching { refreshConfig?.invoke() }.getOrElse { e ->
            log("el refresh de la config lanzó ${e.javaClass.simpleName}: ${e.message}")
            null
        }
        if (fresh == null) {
            log("no se pudo refrescar la config; se conserva la anterior y se corta la recuperación")
            return MagisResult.RedError(MagisConfigStaleException(MSG_REFRESH_FAILED))
        }
        log("config refrescada: hosts=${fresh.hosts.joinToString(",")}")
        // The new config usually carries entirely different hosts: keeping the old preference
        // would spend the retry on the host that just said it was retired.
        preferredHost = null

        // 3. ONE re-activation, AFTER the fresh config: minting against a retired host would
        //    waste a device on a portal that isn't there.
        var retryUserId = userId
        var retryUserToken = userToken
        if (renewIdentity) {
            val renewed = runCatching { sessionRecovery?.renew() }.getOrElse { e ->
                log("la re-activación de la sesión lanzó ${e.javaClass.simpleName}: ${e.message}")
                MagisResult.RedError(e)
            }
            if (renewed !is MagisResult.Ok) {
                val detail = when (renewed) {
                    is MagisResult.PortalError -> "portal ${renewed.code}${renewed.msg?.let { ": $it" } ?: ""}"
                    is MagisResult.RedError ->
                        "transporte: ${renewed.cause.message ?: renewed.cause.javaClass.simpleName}"
                    is MagisResult.Ok -> "ok"
                    null -> "sin hook de sesión"
                }
                log("la sesión no se pudo re-activar: $detail en '$path'; se corta la recuperación")
                return MagisResult.RedError(
                    MagisConfigStaleException(
                        MSG_SESSION_FAILED,
                        (renewed as? MagisResult.RedError)?.cause,
                    ),
                )
            }
            // The renewal minted a NEW identity: retrying with the caller's captured
            // `userId`/`userToken` would send the dead one.
            sessionRecovery?.current()?.let {
                retryUserId = it.userId
                retryUserToken = it.userToken
            }
            log("sesión re-activada; reintentando '$path' una sola vez")
        } else {
            log("reintentando '$path' una sola vez")
        }

        // 4. ONE retry. With a renewed session the `sn` comes from the provider again (`null`),
        //    never from the caller: an explicit override would be the retired portal's device.
        val retry = attempt(
            path,
            bean,
            baseFields,
            retryUserId,
            retryUserToken,
            if (renewIdentity) null else sn,
        )
        return when {
            retry is MagisResult.Ok -> retry
            // Any other portal code (a dead session, a validation error) belongs to the layers
            // above: `MagisSession` reauthenticates on it, so it must keep its exact code.
            retry is MagisResult.PortalError && retry.code != STALE_CONFIG_CODE -> retry
            else -> {
                val detail = when (retry) {
                    is MagisResult.PortalError -> "portal ${retry.code}${retry.msg?.let { ": $it" } ?: ""}"
                    is MagisResult.RedError -> "transporte: ${retry.cause.message ?: retry.cause.javaClass.simpleName}"
                    is MagisResult.Ok -> "ok"
                }
                log("la recuperación no alcanzó: $detail en '$path'")
                MagisResult.RedError(
                    MagisConfigStaleException(
                        MSG_RETRY_FAILED,
                        (retry as? MagisResult.RedError)?.cause,
                    ),
                )
            }
        }
    }

    /** One pass over the configured hosts, reading the config it needs PER CALL. */
    private suspend fun attempt(
        path: String,
        bean: Map<String, Any?>,
        baseFields: Boolean,
        userId: String,
        userToken: String,
        sn: String?,
    ): MagisResult<MagisJsonObject> {
        val crypto = cryptoProvider()
            ?: return MagisResult.RedError(IllegalStateException("config de Magis sin clave 3DES usable"))
        val config = configProvider()
        val body = buildMap<String, Any?> {
            if (baseFields) {
                put("portalCode", PORTAL_CODE)
                put("userId", userId)
                put("userToken", userToken)
            }
            putAll(bean)
            putAll(deviceDict(config, sn ?: snProvider()))
        }
        val wire = crypto.encryptBody(MagisJsonObject(body).toString())
        // ByteArray, not String: `String.toRequestBody` appends `; charset=utf-8` to the media
        // type and the web client sends the bare `application/json`.
        val payload = wire.toByteArray(Charsets.UTF_8).toRequestBody(jsonType)

        waitTurn()
        var lastError: Throwable? = null
        for (host in hostOrder(config)) {
            val request = Request.Builder()
                .url("$scheme://$host/api/portalCore/$path")
                .post(payload)
                .header("apk", config.appId)
                .header("apkVer", config.apkVerHeader)
                .header("spkgVer", config.spkgVer)
                .header("User-Agent", "okhttp/3.12.12")
                .build()
            try {
                val raw = withContext(Dispatchers.IO) {
                    http.newCall(request).execute().use { it.body?.string().orEmpty() }
                }
                val j = MagisJsonObject(raw)
                preferredHost = host
                val rc = j.optString("returnCode").takeIf { it.isNotEmpty() }
                if (rc != null && rc != "0") {
                    return MagisResult.PortalError(rc, j.optString("errorMessage").ifBlank { null })
                }
                val data = j.optString("data")
                return if (data.isNotEmpty()) {
                    MagisResult.Ok(MagisJsonObject(crypto.decryptBlob(data)))
                } else {
                    MagisResult.Ok(j)
                }
            } catch (e: Throwable) {
                // Network down, TLS, or a response that isn't JSON: this host is no good, try
                // the next one. A MagisResult.PortalError above already returned.
                lastError = e
            }
        }
        return MagisResult.RedError(lastError ?: IllegalStateException("sin hosts configurados"))
    }

    private fun MagisResult<*>.isStaleConfig(): Boolean =
        this is MagisResult.PortalError && code == STALE_CONFIG_CODE

    private fun hostOrder(config: MagisRuntimeConfig): List<String> {
        val preferred = preferredHost ?: return config.hosts
        return listOf(preferred) + config.hosts.filter { it != preferred }
    }

    private suspend fun waitTurn() = rateLimit.withLock {
        val elapsed = System.currentTimeMillis() - lastCallMs
        if (lastCallMs != 0L && elapsed < RATE_LIMIT_MS) delay(RATE_LIMIT_MS - elapsed)
        lastCallMs = System.currentTimeMillis()
    }

    /**
     * The ~15 fields the original app glues to every body. The fixed values are the emulator's,
     * the one the protocol was captured with: changing them is untested and the portal validates
     * some of them against the minted device. `reserve1`/`deviceToken`/`drmId` go EMPTY on
     * purpose — that's how production sends them.
     */
    private fun deviceDict(config: MagisRuntimeConfig, sn: String): Map<String, Any?> = mapOf(
        "loginType" to "2",
        "appLanguage" to "en",
        "apkVersion" to config.apkVersion,
        "sysVersion" to config.spkgVer,
        "appId" to config.appId,
        "hardwareInfo" to "ranchu",
        "model" to "sdk_gphone64_arm64",
        "product" to "sdk_gphone64_arm64",
        "cpu" to "arm64-v8a",
        "B29" to "",
        "reserve1" to "",
        "deviceToken" to "",
        "sn" to sn,
        "drmId" to "",
        "sdkVer" to 36,
    )

    private companion object {
        const val PORTAL_CODE = "masnew"

        /**
         * The portal's "this version/host is retired" answer (版本已停止使用). It comes from
         * `returnCode`, and it is the ONLY code read as "the cached config is obsolete".
         */
        const val STALE_CONFIG_CODE = "portal200001"

        /** Its own logcat tag: a config/recovery problem is diagnosable on its own. */
        const val LOG_TAG = "MagisPortal"

        const val MSG_REFRESH_FAILED =
            "El portal de Magis cambió de dirección y no se pudo bajar la configuración nueva. " +
                "Revisá la conexión e intentá de nuevo."

        const val MSG_RETRY_FAILED =
            "El portal de Magis rechazó la conexión después de actualizar la configuración. " +
                "Si persiste, puede que haya una versión nueva de la app."

        const val MSG_SESSION_FAILED =
            "El portal de Magis cambió de dirección y no se pudo volver a activar la sesión del " +
                "dispositivo. Revisá la conexión e intentá de nuevo."

        /**
         * The session handshake. Whatever runs these is minting/activating the device, holding
         * `MagisSession`'s non-reentrant mutex while it does — a recovery started by one of them
         * must NOT try to renew the session (it would wait on itself forever).
         */
        val SESSION_HANDSHAKE = setOf("v3/snToken", "v8/active")

        // `apkVer`/`spkgVer` are NOT constants anymore: they rotate with the portal and now come
        // from the runtime config (magis-config.json -> MagisConfigProvider) on every request.
        //
        // Minimum pace between calls. The TS reference awaits a 400 ms queue turn before every
        // request, but MEASURED (live portal, consecutive resolves, no rejection at any pass —
        // see odd/tasks/magis-vod-native.md V4a evidence): the JS plugin sends UNGACED and is
        // accepted fine, and 400 ms cost ~900 ms cold / ~370-540 ms warm. 150 ms keeps a
        // courtesy gap while returning most of that: cold ~4 calls, warm 3 calls.
        const val RATE_LIMIT_MS = 150L
    }
}

/**
 * The typed failure of the "config obsoleta" recovery: the portal answered `portal200001` and
 * the ONE refetch + retry did not produce a working call. It travels as the cause of a
 * [MagisResult.RedError] (the result type is shared with the other clients and is not widened
 * here), so callers can distinguish it with `is` and the UI has [userMessage] to show as-is —
 * instead of the empty list the app used to render with nothing in logcat.
 */
internal class MagisConfigStaleException(
    /** Readable, already-localized text a screen can display without mapping anything. */
    val userMessage: String,
    cause: Throwable? = null,
) : Exception(userMessage, cause)

/**
 * Renewal of the PERSISTED device session for the host-rotation recovery (see
 * [MagisPortalClient]'s class note). Implemented over the same store and `MagisSession` the rest
 * of the stack uses, so the app keeps exactly ONE identity: the one the renewal activated.
 */
internal interface MagisSessionRecovery {
    /** Drops `userId`, `userToken` and the `sn` the retired portal minted. */
    fun clear()

    /** ONE handshake attempt: mint a device (`v3/snToken`) and activate it (`v8/active`). */
    suspend fun renew(): MagisResult<Unit>

    /** The persisted session right after [renew]: the retry has to carry THIS identity. */
    fun current(): StoredSession?
}
