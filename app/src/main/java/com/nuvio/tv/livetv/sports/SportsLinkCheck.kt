package com.nuvio.tv.livetv.sports

import com.nuvio.tv.livetv.model.LiveChannel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Finds out whether a channel's link answers, for the channels listed under a game. Only a
 * quick look (the first bytes of the stream, closed straight away), a few at a time, and the
 * answer is kept for a while, so a provider that allows few connections isn't hammered.
 * "Answers" means probably works: a link can answer and still show a frozen picture.
 */
internal class SportsLinkCheck {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gate = Semaphore(3)
    private val http = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .callTimeout(8, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private class Seen(val ok: Boolean, val at: Long, val info: StreamInfo?)

    private val seen = HashMap<String, Seen>()
    private val inFlight = HashSet<String>()

    /** Channel key -> true (answers) / false (doesn't). Missing: not checked yet. */
    private val _status = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val status: StateFlow<Map<String, Boolean>> = _status.asStateFlow()

    /** Channel key -> the size and frame rate the stream states (HLS streams that list their levels). */
    private val _info = MutableStateFlow<Map<String, StreamInfo>>(emptyMap())
    val info: StateFlow<Map<String, StreamInfo>> = _info.asStateFlow()

    /** [skipKey]: the channel being watched, left alone so a probe can't take its connection. */
    fun check(channels: List<LiveChannel>, skipKey: String?) {
        val now = System.currentTimeMillis()
        for (ch in channels) {
            if (ch.key == skipKey || ch.drm != null) continue
            val url = ch.url
            if (!url.startsWith("http", ignoreCase = true)) continue
            val fresh = synchronized(this) {
                val s = seen[ch.key]
                if (s != null && now - s.at < TTL_MS) {
                    _status.update { it + (ch.key to s.ok) }
                    s.info?.let { i -> _info.update { m -> m + (ch.key to i) } }
                    false
                } else inFlight.add(ch.key)
            }
            if (!fresh) continue
            scope.launch {
                val (ok, info) = gate.withPermit { probe(ch) }
                synchronized(this@SportsLinkCheck) {
                    inFlight.remove(ch.key)
                    seen[ch.key] = Seen(ok, System.currentTimeMillis(), info)
                }
                _status.update { it + (ch.key to ok) }
                info?.let { i -> _info.update { m -> m + (ch.key to i) } }
            }
        }
    }

    private fun probe(ch: LiveChannel): Pair<Boolean, StreamInfo?> = try {
        val req = Request.Builder().url(ch.url).get().apply {
            header("User-Agent", "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36")
            ch.headers.forEach { (k, v) -> header(k, v) }
        }.build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) false to null
            else {
                val src = resp.body?.source()
                val type = resp.header("Content-Type").orEmpty().lowercase()
                val playlist = ch.url.substringBefore('?').endsWith(".m3u8", ignoreCase = true) || "mpegurl" in type
                if (src == null) false to null
                else if (playlist) {
                    // A playlist is small text and ends: read it (never more than 64 KB) for the
                    // quality levels it states. The stream itself is not touched.
                    val ok = src.request(1L)
                    if (ok) src.request(64L * 1024)
                    ok to (if (ok) parseHlsMaster(src.buffer.snapshot().utf8()) else null)
                } else {
                    // A live stream keeps going: ask for a byte, then stop.
                    src.request(1L) to null
                }
            }
        }
    } catch (_: Exception) {
        false to null
    }

    companion object {
        private const val TTL_MS = 10 * 60_000L
    }
}
