package com.nuvio.tv.livetv.sports

import com.nuvio.tv.livetv.data.ForkHttp
import com.nuvio.tv.livetv.model.LiveChannel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Our own sports addon, read through its feed instead of its catalogs: `/events.json` for the
 * matches and `/stream/tv/<id>.json` for their links.
 *
 * The addon used to be discovered like any user add-on, through the catalogs it publishes. A
 * catalog is an advertising surface — rows on Home, results in search — while the feed and the
 * stream endpoint are the contract: when the addon stopped publishing its catalog, the catalog path
 * had nothing to read and the phone lost links it could still serve. Reading the feed keeps the
 * links where they belong, whatever the catalog does.
 *
 * The feed is cached for a minute: the Sports page asks once per game, and forty games must not mean
 * forty fetches of a 650-event document. A FAILED fetch keeps the last good list and does not arm
 * the window, so the next attempt retries immediately.
 */
internal object SportsEsencialAddon {

    const val BASE_URL = "https://esencialsport.attendanceos.app"
    const val SOURCE_ID = "esencial-sport"
    const val SOURCE_NAME = "Esencial Sport"

    /** The host this add-on lives on, to recognise it among the viewer's installed add-ons. */
    fun hostOf(url: String): String = url.substringAfter("://").substringBefore('/').lowercase()

    fun host(): String = hostOf(BASE_URL)

    /** The same weight the add-on catalog path gives its own streams. */
    private const val SCORE = 100
    private const val TTL_MS = 60_000L

    /** How far apart the app's kickoff and the feed's may be before it is another game. */
    private const val KICKOFF_TOLERANCE_MS = 6 * 60 * 60 * 1000L

    data class Event(
        val id: String,
        val title: String,
        val teams: List<String>,
        val kickoffMs: Long,
        val live: Boolean,
    )

    data class Stream(val label: String, val url: String)

    private val http: OkHttpClient = ForkHttp.builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(40, TimeUnit.SECONDS)
        .followRedirects(true)
        .retryOnConnectionFailure(true)
        .build()

    private var cached: List<Event>? = null
    private var cachedAtMs = 0L
    private val lock = Mutex()

    /** The feed, cached for a minute. Empty only when the addon has never answered. */
    suspend fun events(): List<Event> {
        val fresh = cached?.takeIf { System.currentTimeMillis() - cachedAtMs < TTL_MS }
        if (fresh != null) return fresh
        return lock.withLock {
            val again = cached?.takeIf { System.currentTimeMillis() - cachedAtMs < TTL_MS }
            if (again != null) return@withLock again
            val parsed = runCatching { parseEvents(get("$BASE_URL/events.json")) }.getOrNull()
            if (parsed.isNullOrEmpty()) return@withLock cached.orEmpty()
            cached = parsed
            cachedAtMs = System.currentTimeMillis()
            parsed
        }
    }

    /** The links of one game: a label and the addon's proxied URL, which needs no headers. */
    suspend fun streams(eventId: String): List<Stream> {
        if (eventId.isBlank()) return emptyList()
        val raw = runCatching { get("$BASE_URL/stream/tv/$eventId.json") }.getOrNull() ?: return emptyList()
        return parseStreams(raw)
    }

    private fun get(url: String): String {
        val req = Request.Builder().url(url)
            .header("Accept", "application/json")
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 12; TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Safari/537.36")
            .build()
        http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw java.io.IOException("HTTP ${r.code}")
            return r.body?.string() ?: throw java.io.IOException("empty answer")
        }
    }

    /** The response, parsed. Kept separate from the fetch so the shape can be tested. */
    internal fun parseStreams(raw: String): List<Stream> {
        val list = runCatching { JSONObject(raw).optJSONArray("streams") }.getOrNull() ?: return emptyList()
        return (0 until list.length()).mapNotNull { index ->
            val obj = list.optJSONObject(index) ?: return@mapNotNull null
            val url = obj.str("url") ?: return@mapNotNull null
            // The addon labels EVERY entry with the same `name` ("Esencial Sport") and puts the
            // provider it resolved in `resolution` (Fan LAT, TyR, Sport PT…), with the same text as
            // the tail of `title`. Using `name` collapsed three different links into one row.
            val provider = obj.str("resolution")
                ?: obj.str("title")?.substringAfter(" · ", "")?.takeIf { it.isNotBlank() }
            val label = if (provider.isNullOrBlank()) SOURCE_NAME else "$SOURCE_NAME · $provider"
            Stream(label = label, url = url)
        }
    }

    /**
     * The feed entry for one of the app's games: by id when the ids agree (`rb_…`), otherwise by
     * BOTH team names plus a kickoff inside the tolerance, so a duplicated fixture in two sources
     * cannot pick the wrong match.
     */
    fun match(game: SportsEvent, events: List<Event>): Event? {
        events.firstOrNull { it.id == game.id }?.let { return it }
        val ours = listOfNotNull(game.home?.team, game.away?.team)
            .map { normalize(it.name) + "|" + normalize(it.fullName) + "|" + normalize(it.abbr) }
        if (ours.size < 2) return null
        return events.firstOrNull { candidate ->
            val haystack = normalize(candidate.title + " " + candidate.teams.joinToString(" "))
            val namesHit = ours.count { variants ->
                variants.split("|").any { it.isNotBlank() && haystack.contains(it) }
            } >= 2
            val timeHit = candidate.kickoffMs <= 0L || abs(candidate.kickoffMs - game.startMs) <= KICKOFF_TOLERANCE_MS
            namesHit && timeHit
        }
    }

    /** The links of [game] as channels the Sports page can list. */
    /**
     * The links of [game] as channels the Sports page can list.
     *
     * [addonBaseUrl] is the installed add-on's own address (the one the app already knows), so the
     * rows carry the SAME identity an add-on channel carries: `sourceId` is the add-on source and
     * the key starts with the add-on's prefix. Inventing a source id of our own meant the player,
     * `freshSource` and `permitsAddon` all failed to recognise the row and the link never opened.
     */
    suspend fun matches(game: SportsEvent, addonBaseUrl: String? = null, addonName: String? = null): List<ChannelMatch> {
        val event = match(game, events()) ?: return emptyList()
        return rowsFor(event.id, streams(event.id), addonBaseUrl, addonName)
    }

    /** One row per link, with the provider it resolved on, so three links are three rows. */
    internal fun rowsFor(
        eventId: String,
        streams: List<Stream>,
        addonBaseUrl: String? = null,
        addonName: String? = null,
    ): List<ChannelMatch> {
        // With the add-on installed, its identity is used verbatim: that is what the rest of the
        // app recognises as "a sports stream from an add-on".
        val asAddon = addonBaseUrl != null
        val prefix = if (asAddon) "addon:" + Integer.toHexString(addonBaseUrl.hashCode()) + ":" else "$SOURCE_ID:"
        val sourceId = if (asAddon) SportsAddonSource.SOURCE_ID else SOURCE_ID
        val sourceName = addonName?.takeIf { it.isNotBlank() } ?: SOURCE_NAME
        return streams.mapIndexed { index, stream ->
            ChannelMatch(
                channel = LiveChannel(
                    key = "$prefix$eventId:$index",
                    sourceId = sourceId,
                    sourceName = sourceName,
                    name = stream.label,
                    tvgId = null,
                    tvgName = null,
                    logo = null,
                    groupId = if (asAddon) SportsAddonSource.SOURCE_ID else SOURCE_ID,
                    group = if (asAddon) sourceName else "Deportes",
                    number = if (asAddon) 0 else index + 1,
                    url = stream.url,
                    headers = emptyMap(),
                    catchup = null,
                    drm = null,
                ),
                score = SCORE,
                how = sourceName,
                program = null,
                quality = SportsMatcher.nameQuality(stream.label),
                catchup = false,
            )
        }
    }

    internal fun parseEvents(raw: String): List<Event> {
        val doc = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyList()
        val array = doc.optJSONArray("events") ?: doc.optJSONArray("matches") ?: return emptyList()
        return (0 until array.length()).mapNotNull { index ->
            val obj = array.optJSONObject(index) ?: return@mapNotNull null
            val id = obj.str("id") ?: return@mapNotNull null
            Event(
                id = id,
                title = obj.str("title").orEmpty(),
                teams = (obj.optJSONArray("teams") ?: JSONArray()).let { teams ->
                    (0 until teams.length()).mapNotNull { i ->
                        teams.optJSONObject(i)?.str("name") ?: teams.optString(i, "").takeIf { it.isNotBlank() }
                    }
                },
                kickoffMs = obj.str("kickoffMs")?.toLongOrNull() ?: 0L,
                live = obj.str("live")?.toBooleanStrictOrNull() ?: false,
            )
        }
    }

    private fun JSONObject.str(name: String): String? =
        optString(name, "").takeIf { it.isNotBlank() }

    /** Case and accent insensitive, punctuation dropped: "ÉB Pau-Orthez" == "eb pau orthez". */
    private fun normalize(value: String): String = buildString(value.length) {
        for (char in value.lowercase()) {
            when {
                char.isLetterOrDigit() -> append(char)
                char.isWhitespace() || char in "-_.'" -> append(' ')
            }
        }
    }.replace(Regex("\\s+"), " ").trim()
}
