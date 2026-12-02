package com.nuvio.tv.ext.livetv.platform

import com.nuvio.tv.ext.livetv.magis.MAGIS_CONFIG_URL
import com.nuvio.tv.ext.livetv.magis.MAGIS_REFRESH_INTERVAL_MS
import com.nuvio.tv.ext.livetv.magis.MAGIS_REFRESH_TICK_MS
import com.nuvio.tv.ext.livetv.magis.MagisConfigProvider
import com.nuvio.tv.ext.livetv.magis.MagisConfigStore
import com.nuvio.tv.ext.livetv.magis.MagisRuntimeConfig
import com.nuvio.tv.ext.livetv.magis.parseMagisConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Fetches `magis-config.json` over OkHttp, validates it all-or-nothing, adopts it into
 * [provider] and persists it as the new last-known-good in [store].
 *
 * Lives outside the portable `magis` package: the contract (validation, ordering, TTLs) is in
 * `magis/MagisRemoteConfig.kt`; what is here is the HTTP transport, which the mobile client
 * replaces with its own.
 *
 * Guarantees (per the doc contract in `odd/tasks/magis-remote-config.md`):
 *  - fetching starts only from the background loop [start]: startup never waits for the network;
 *  - a FAILED fetch (network error, non-2xx, invalid JSON, rejected document) keeps the current
 *    config untouched and arms NO TTL — only a VALID result arms [MAGIS_REFRESH_INTERVAL_MS];
 *  - an adopted config equal to the current one is not re-saved to disk;
 *  - the TTL never blocks a recovery: [invalidate] and `refresh(force = true)` skip it, which is
 *    what [MagisPortalClient] uses when the portal answers `portal200001` (hosts rotated).
 */
internal class MagisRemoteConfig(
    private val provider: MagisConfigProvider,
    private val store: MagisConfigStore,
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build(),
    private val url: String = MAGIS_CONFIG_URL,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    /** Warning sink, one line per failed fetch (tests capture it; prod goes to logcat). */
    private val log: (String) -> Unit = { android.util.Log.w(LOG_TAG, it) },
) {

    private val inFlight = Mutex()

    /** Armed ONLY by a valid result: a failed fetch leaves it alone so the next tick retries. */
    @Volatile
    private var lastGoodFetchMs = 0L

    /** Count of VALID fetches (clock-free, so a coalesced refresh can't depend on ms equality). */
    @Volatile
    private var adoptedFetches = 0L

    /**
     * Runs the non-blocking refresh loop in [scope]: the first fetch fires immediately
     * (asynchronously), then a tick every [MAGIS_REFRESH_TICK_MS]. A valid refresh is gated to
     * once per [MAGIS_REFRESH_INTERVAL_MS]; a failed one retries on the next tick.
     */
    fun start(scope: CoroutineScope) {
        scope.launch {
            while (true) {
                refreshIfNeeded()
                delay(MAGIS_REFRESH_TICK_MS)
            }
        }
    }

    /**
     * Marks the cached config as stale: the TTL is released, so the next [refreshIfNeeded] —
     * or a [refresh] `force` — really hits the network instead of waiting up to
     * [MAGIS_REFRESH_INTERVAL_MS]. The config currently in [provider] is NOT cleared: it stays
     * as the last-known-good until a fetch actually succeeds (a failed fetch must never leave
     * the portal stack without hosts).
     */
    fun invalidate() {
        lastGoodFetchMs = 0L
    }

    /**
     * One refresh attempt, at most once per interval for VALID results. Safe to call
     * concurrently: the second caller sees the first's armed timestamp and returns.
     */
    suspend fun refreshIfNeeded(): MagisRuntimeConfig? = refresh(force = false)

    /**
     * One refresh attempt. With [force], the interval gate is skipped — that is the recovery
     * path for a rotated portal (a `portal200001`, see [MagisPortalClient]); a forced refresh
     * that finds a valid fetch already landed while it waited for the lock reuses it instead of
     * paying a second network trip.
     *
     * Returns the config now in the provider, or `null` when nothing could be adopted (fetch
     * failed or the document was rejected) — in which case the previous config is untouched.
     */
    suspend fun refresh(force: Boolean = false): MagisRuntimeConfig? {
        val adoptedBefore = adoptedFetches
        if (!force && !sinceLastGoodFetch(nowMs())) return null
        return inFlight.withLock {
            if (!force && !sinceLastGoodFetch(nowMs())) return@withLock null
            // A forced refresh coalesces: a VALID fetch landed while this call waited for the
            // lock, so the fresh document is already in the provider — no second network trip.
            if (force && adoptedFetches != adoptedBefore) return@withLock provider.current
            // Failed fetch or rejected document: nothing armed, nothing cleared. The previous
            // config (disk cache or BuildConfig fallback) stays exactly as it was. (No non-local
            // `return` from inside `withLock` after a suspension point: that shape hangs the
            // coroutine — observed as a 5s test timeout with the `?: return` variant.)
            val raw = withContext(Dispatchers.IO) { runCatching { fetch() } }
            val body = raw.getOrNull()
            if (body == null) {
                log("fetch falló: ${raw.exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName }}")
                return@withLock null
            }
            val config = parseMagisConfig(body)
            if (config == null) {
                log("documento remoto rechazado por el validador; se conserva la config anterior")
                return@withLock null
            }
            lastGoodFetchMs = nowMs()
            adoptedFetches++
            if (config != provider.current) {
                provider.update(config)
                runCatching { store.save(config) }
                    .onFailure { log("no se pudo persistir la config nueva: ${it.message}") }
            }
            provider.current
        }
    }

    /** `true` when the interval that gates a VALID refresh has elapsed. */
    private fun sinceLastGoodFetch(now: Long): Boolean =
        now - lastGoodFetchMs >= MAGIS_REFRESH_INTERVAL_MS

    private fun fetch(): String =
        http.newCall(Request.Builder().url(url).build()).execute().use { response ->
            check(response.isSuccessful) { "magis-config HTTP ${response.code}" }
            response.body?.string().orEmpty()
        }

    private companion object {
        /** Its own logcat tag: a config problem is diagnosable without the portal's noise. */
        const val LOG_TAG = "MagisConfig"
    }
}
