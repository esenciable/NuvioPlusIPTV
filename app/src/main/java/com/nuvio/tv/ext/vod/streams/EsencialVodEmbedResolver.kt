package com.nuvio.tv.ext.vod.streams

import android.util.Log
import com.nuvio.tv.ext.vod.net.EsencialVodHttp
import kotlinx.coroutines.CancellationException

/**
 * One embed resolved to its direct CDN stream: url plus the request headers that CDN demands,
 * the quality the host publishes in its playlist segment (or in the plain URL) and the server
 * family label the ranking wears.
 */
internal data class EsencialVodEmbedStream(
    val url: String,
    val quality: String,
    val serverName: String,
    val headers: Map<String, String>,
)

/**
 * Embed resolution for the native esencialvod stream source: a player embed URL (plus the HTTP
 * edge to walk it with) in, a direct stream out — the port of the verified cinemitas embed
 * resolvers (`plugins/esencial-providers/dist/cinemitas-v5.js`): goodstream, streamwish (with
 * its `/dl?op=view&hash=` second step), voe (rot13+base64 JSON), vidhide, uqload, zilla,
 * streamtape, mp4upload and the generic P.A.C.K.E.R. unpacker.
 *
 * The Magis typed-failure contract (S4) applies INSIDE the resolver too: an embed the families
 * cannot crack answers `null` — never a throw, never a silent vanish (one log line per failed
 * embed). `waaw.to` stays blocked exactly as the verified flow keeps it, and the PoW+AES
 * `embed69`/sololatino page family is explicitly out of scope (as Filemoon is).
 */
internal class EsencialVodEmbedResolver(
    private val http: EsencialVodHttp,
    /** Failure sink, one line per failed embed (tests capture it; production goes to logcat). */
    private val logFailure: (String) -> Unit = { Log.w(LOG_TAG, it) },
) {

    /**
     * The one entry point: [embedUrl] → its direct stream, or `null` when no family resolver
     * cracks it. The family dispatch mirrors `flatResolveEmbed` of the verified flow.
     */
    suspend fun resolve(embedUrl: String): EsencialVodEmbedStream? {
        if (isBlocked(embedUrl)) return null
        val family = familyOf(embedUrl)
        return try {
            val stream = when (family) {
                FAMILY_GOODSTREAM -> goodstream(embedUrl)
                FAMILY_STREAMWISH -> streamWish(embedUrl)
                FAMILY_VOE -> voe(embedUrl)
                FAMILY_VIDHIDE -> vidhide(embedUrl)
                FAMILY_UQLOAD -> uqload(embedUrl)
                FAMILY_ZILLA -> zilla(embedUrl)
                FAMILY_STREAMTAPE -> streamtape(embedUrl)
                FAMILY_MP4UPLOAD -> mp4upload(embedUrl)
                // Unknown family (including the packer/lacloud/doodstream hosts, which the
                // verified flow also falls to generic): the generic unpacker, plus the
                // morencius vidhide fallback the port keeps.
                else -> {
                    val direct = generic(embedUrl)
                    if (direct == null && family == null && isMorencius(embedUrl)) vidhide(embedUrl) else direct
                }
            }
            if (stream == null) {
                logFailure("embed resolve sin resultado (${family ?: "generico"}) host=${hostOf(embedUrl)}")
            }
            stream
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logFailure("embed resolve error (${family ?: "generico"}): ${e::class.java.simpleName} host=${hostOf(embedUrl)}")
            null
        }
    }

    // ------------------------------------------------------------------
    // Family resolvers
    // ------------------------------------------------------------------

    private suspend fun goodstream(embedUrl: String): EsencialVodEmbedStream? {
        val page = getHtml(
            embedUrl,
            mapOf("Referer" to "https://goodstream.one", "Origin" to "https://goodstream.one", "User-Agent" to BROWSER_UA),
        ) ?: return null
        val url = Regex("file:\\s*\"([^\"]+)\"").find(page)?.groupValues?.get(1) ?: return null
        return EsencialVodEmbedStream(
            url = url,
            quality = qualityFromUrl(url),
            serverName = "GoodStream",
            headers = mapOf(
                "Referer" to embedUrl,
                "Origin" to "https://goodstream.one",
                "User-Agent" to BROWSER_UA,
            ),
        )
    }

    private suspend fun streamWish(embedUrl: String): EsencialVodEmbedStream? {
        val swapped = embedUrl.replace("hglink.to", "vibuxer.com")
        val origin = Regex("^(https?://[^/]+)").find(swapped)?.groupValues?.get(1) ?: "https://hlswish.com"
        val page = getHtml(
            swapped,
            mapOf("Referer" to "https://embed69.org/", "Origin" to "https://embed69.org", "User-Agent" to BROWSER_UA),
        ) ?: return null

        fun stream(url: String) = EsencialVodEmbedStream(
            url = url,
            quality = qualityFromUrl(url),
            serverName = "StreamWish",
            headers = mapOf("User-Agent" to BROWSER_UA, "Referer" to "$origin/"),
        )

        // 1. The player carries the playlist in plain sight.
        Regex("file\\s*:\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
            .find(page)?.groupValues?.get(1)
            ?.let { return stream(absolute(it, origin)) }

        // 2. The player is packed: unpack it and read the hls2/hls3/hls4 slot.
        val unpacked = unpackHtml(page)
        if (unpacked != null) {
            val hls = Regex("\\{[^{}]*\"hls[234]\"\\s*:\\s*\"([^\"]+)\"[^{}]*\\}").find(unpacked)?.groupValues?.get(1)
                ?: Regex("[\"']([^\"']{30,}\\.m3u8[^\"']*)['\"]").find(unpacked)?.groupValues?.get(1)
            if (hls != null) return stream(absolute(hls, origin))
        }

        // 3. The /dl?op=view second step: file_code from the embed URL, hash from the page.
        val fileId = Regex("/e/([\\w-]+)").find(swapped)?.groupValues?.get(1)
        val hash = Regex("[0-9a-f]{32}", RegexOption.IGNORE_CASE).find(page)?.value
        val dlPage = if (fileId != null && hash != null) {
            val dlUrl = "$origin/dl?op=view&file_code=${urlEncode(fileId)}&hash=$hash&embed=1&referer=&adb=1&hls4=1"
            getHtml(
                dlUrl,
                mapOf("User-Agent" to BROWSER_UA, "Referer" to swapped, "X-Requested-With" to "XMLHttpRequest"),
            )
        } else {
            null
        }
        val m3u8 = dlPage?.let {
            Regex("https?://[^\\s\"']+\\.m3u8[^\\s\"']*", RegexOption.IGNORE_CASE).find(it)?.value
        } ?: Regex("https?://[^\\s\"']+\\.m3u8[^\\s\"']*", RegexOption.IGNORE_CASE).find(page)?.value
        return m3u8?.let { stream(it) }
    }

    private suspend fun voe(embedUrl: String): EsencialVodEmbedStream? {
        val page = getHtml(embedUrl, mapOf("Referer" to embedUrl, "User-Agent" to BROWSER_UA)) ?: return null

        fun stream(url: String) = EsencialVodEmbedStream(
            url = url,
            quality = qualityFromUrl(url),
            serverName = "VOE",
            headers = mapOf("Referer" to embedUrl, "User-Agent" to BROWSER_UA),
        )

        // The rot13+base64 JSON payload first: it names the real playlist.
        val jsonPayload = Regex("<script type=\"application/json\">([\\s\\S]*?)</script>")
            .find(page)?.groupValues?.get(1)
        if (jsonPayload != null) {
            val json = voeRot13(jsonPayload.trim())
            val url = json?.let { obj ->
                listOf("source", "direct_access_url").firstNotNullOfOrNull { key ->
                    (obj.opt(key) as? String)?.takeIf { it.isNotEmpty() }
                }
            }
            if (url != null) return stream(url)
        }

        // Fallback: the plain mp4/hls slots, base64-prefixed ones decoded.
        val candidates = Regex("(?:mp4|hls)['\"]\\s*:\\s*['\"]([^'\"]+)['\"]", RegexOption.IGNORE_CASE)
            .findAll(page).mapNotNull { it.groupValues.getOrNull(1) }.toList()
        for (candidate in candidates) {
            if (candidate.isEmpty()) continue
            val url = if (candidate.startsWith("aHR0")) b64ToUtf8(candidate) else candidate
            return stream(url)
        }
        return null
    }

    private suspend fun vidhide(embedUrl: String): EsencialVodEmbedStream? {
        val host = embedUrl.split("/").getOrNull(2) ?: return null
        val page = getHtml(embedUrl, mapOf("Referer" to "https://$host/", "User-Agent" to BROWSER_UA)) ?: return null
        var playlist = Regex("\"hls[24]\"\\s*:\\s*\"([^\"]+)\"").find(page)?.groupValues?.get(1)
            ?: Regex("file\\s*:\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).find(page)?.groupValues?.get(1)
        if (playlist == null) {
            val unpacked = unpackHtml(page)
            playlist = unpacked?.let { Regex("\"hls[24]\"\\s*:\\s*\"([^\"]+)\"").find(it)?.groupValues?.get(1) }
        }
        playlist ?: return null
        if (!playlist.startsWith("http")) playlist = "https://$host$playlist"
        if (!playlist.contains("referer=")) {
            playlist += (if (playlist.contains("?")) "&" else "?") + "referer=embed69.org"
        }
        return EsencialVodEmbedStream(
            url = playlist,
            quality = qualityFromUrl(playlist),
            serverName = "VidHide",
            headers = mapOf(
                "Referer" to embedUrl.substringBefore("?"),
                "Origin" to "https://$host",
                "X-Requested-With" to "XMLHttpRequest",
                "User-Agent" to BROWSER_UA,
            ),
        )
    }

    private suspend fun uqload(embedUrl: String): EsencialVodEmbedStream? {
        val page = getHtml(embedUrl, mapOf("User-Agent" to BROWSER_UA)) ?: return null
        var sources = Regex("sources\\s*[=:]\\s*\\[([^\\]]+)\\]").find(page)?.groupValues?.get(1)
        if (sources == null) {
            val unpacked = unpackHtml(page)
            sources = unpacked?.let { Regex("sources\\s*[=:]\\s*\\[([^\\]]+)\\]").find(it)?.groupValues?.get(1) }
        }
        sources ?: return null
        val url = Regex("https?://[^\\s\"'<>]+").find(sources)?.value ?: return null
        return EsencialVodEmbedStream(
            url = url,
            quality = qualityFromUrl(url),
            serverName = "Uqload",
            headers = mapOf("Referer" to "https://uqload.com/", "User-Agent" to BROWSER_UA),
        )
    }

    /**
     * Zilla publishes the m3u8 directly on its player host; the verified flow probes it for the
     * RESOLUTION lines, this port reads the same playlist-quality fallback from the URL instead
     * (one request fewer, same quality label when the host names the segment).
     */
    private fun zilla(embedUrl: String): EsencialVodEmbedStream? {
        val id = Regex("/play/([a-fA-F0-9]{32})").find(embedUrl)?.groupValues?.get(1)
            ?: Regex("/([a-fA-F0-9]{32})").find(embedUrl)?.groupValues?.get(1)
        val url = id?.let { "https://player.zilla-networks.com/m3u8/$it" } ?: embedUrl.replace("/play/", "/m3u8/")
        return EsencialVodEmbedStream(
            url = url,
            quality = qualityFromUrl(url),
            serverName = "Zilla",
            headers = mapOf(
                "User-Agent" to BROWSER_UA,
                "Referer" to "https://player.zilla-networks.com/",
                "Origin" to "https://player.zilla-networks.com",
            ),
        )
    }

    private suspend fun streamtape(embedUrl: String): EsencialVodEmbedStream? {
        val pageUrl = embedUrl.replace("/v/", "/e/")
        val page = getHtml(pageUrl, mapOf("Referer" to pageUrl, "User-Agent" to BROWSER_UA)) ?: return null
        val match = Regex(
            "document\\.getElementById\\(['\"](?:robotlink|ideoolink|noroot)['\"]\\)\\.innerHTML\\s*=\\s*" +
                "['\"]([^'\"]+)['\"]\\s*\\+\\s*(?:\\(['\"]([^'\"]+)['\"]\\)\\.substring\\((\\d+)\\)|['\"]([^'\"]+)['\"])",
            RegexOption.IGNORE_CASE,
        ).find(page) ?: return null
        val substringFrom = match.groupValues[3].toIntOrNull()
        val tail = if (match.groupValues[2].isNotEmpty() && substringFrom != null) {
            // JS String.substring semantics: an index past the end answers "" instead of throwing.
            if (substringFrom <= match.groupValues[2].length) match.groupValues[2].substring(substringFrom) else ""
        } else {
            match.groupValues[4]
        }
        val url = "https:" + match.groupValues[1] + tail
        return EsencialVodEmbedStream(
            url = url,
            quality = qualityFromUrl(url),
            serverName = "Streamtape",
            headers = mapOf("User-Agent" to BROWSER_UA, "Referer" to pageUrl),
        )
    }

    private suspend fun mp4upload(embedUrl: String): EsencialVodEmbedStream? {
        val page = getHtml(embedUrl, mapOf("Referer" to "https://www.mp4upload.com/", "User-Agent" to BROWSER_UA)) ?: return null
        val quality = when {
            page.contains(Regex("FHD|1080")) -> "1080p"
            page.contains(Regex("HD|720")) -> "720p"
            page.contains(Regex("SD|480")) -> "480p"
            else -> "1080p"
        }
        val unpacked = unpackHtml(page)
        val url = unpacked?.let { Regex("https?://[^\"'\\s]+\\.mp4[^\"'\\s]*", RegexOption.IGNORE_CASE).find(it)?.value }
            ?: Regex("https?://[a-zA-Z0-9.-]+\\.mp4upload\\.com(?::\\d+)?/[a-zA-Z0-9/._-]+\\.mp4", RegexOption.IGNORE_CASE)
                .find(page)?.value
            ?: return null
        return EsencialVodEmbedStream(
            url = url,
            quality = quality,
            serverName = "MP4Upload",
            headers = mapOf("User-Agent" to BROWSER_UA, "Referer" to embedUrl),
        )
    }

    private suspend fun generic(embedUrl: String): EsencialVodEmbedStream? {
        val page = getHtml(embedUrl, mapOf("Referer" to "https://embed69.org/", "User-Agent" to BROWSER_UA)) ?: return null
        val unpacked = unpackHtml(page)
        var playlist = unpacked?.let {
            Regex("[\"'](https?://[^\"']+\\.(?:m3u8|mp4)[^\"']*)[\"']", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1)
                ?: Regex("[\"']([^\"']*master\\.txt[^\"']*)[\"']").find(it)?.groupValues?.get(1)
        }
        if (playlist == null) {
            playlist = Regex("file\\s*:\\s*[\"']([^\"']+\\.(?:m3u8|mp4)[^\"']*)[\"']", RegexOption.IGNORE_CASE)
                .find(page)?.groupValues?.get(1)
        }
        playlist ?: return null
        val url = absolute(playlist, embedUrl)
        return EsencialVodEmbedStream(
            url = url,
            quality = qualityFromUrl(url),
            serverName = "Directo",
            headers = mapOf("Referer" to embedUrl, "User-Agent" to BROWSER_UA),
        )
    }

    // ------------------------------------------------------------------
    // Transport
    // ------------------------------------------------------------------

    private suspend fun getHtml(url: String, headers: Map<String, String>): String? = try {
        val response = http.get(url, headers + mapOf("Accept" to HTML_ACCEPT))
        if (response.code in 200..299) response.body else null
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    // ------------------------------------------------------------------
    // URL helpers
    // ------------------------------------------------------------------

    private fun hostOf(url: String): String = url.substringAfter("://").substringBefore('/')

    /** The same origin-absolutizing the verified flow applies before handing a URL over. */
    internal fun absolute(url: String, baseUrl: String): String {
        if (url.startsWith("http")) return url
        val origin = Regex("^(https?://[^/]+)").find(baseUrl)?.groupValues?.get(1).orEmpty()
        return if (url.startsWith("/")) origin + url else "$origin/$url"
    }

    private fun urlEncode(value: String): String = java.net.URLEncoder.encode(value, "UTF-8")

    // ------------------------------------------------------------------
    // P.A.C.K.E.R. unpacker (flatUnpack / flatUnpackHtml)
    // ------------------------------------------------------------------

    internal fun unpackHtml(html: String): String? {
        val match = PACKER_EVAL.find(html) ?: return null
        val base = match.groupValues[2].toIntOrNull() ?: return null
        return unpack(match.groupValues[1], base, match.groupValues[4].split("|"))
    }

    /**
     * The packer word substitution: every base-[base] word index inside the payload is swapped
     * for its dictionary entry; a word the dictionary does not cover stays as-is.
     */
    internal fun unpack(payload: String, base: Int, dict: List<String>): String =
        Regex("\\b([0-9a-zA-Z]+)\\b").replace(payload) { match ->
            val token = match.groupValues[1]
            var value = 0L
            for (char in token) {
                val digit = PACKER_ALPHABET.indexOf(char)
                if (digit == -1) return@replace match.value
                value = value * base + digit
                // Beyond the dictionary the JS port keeps the token too: bail out early.
                if (value >= dict.size) return@replace match.value
            }
            if (value < 0) match.value else dict[value.toInt()].ifEmpty { match.value }
        }

    // ------------------------------------------------------------------
    // VOE rot13 + base64 JSON (flatVoeRot13)
    // ------------------------------------------------------------------

    internal fun voeRot13(payload: String): org.json.JSONObject? = try {
        var text = rot13(payload)
        for (marker in VOE_MARKERS) text = text.replace(marker, "")
        val decoded = b64ToUtf8(text)
        val shifted = buildString { for (char in decoded) append((char.code - 3).toChar()) }
        org.json.JSONObject(b64ToUtf8(shifted.reversed()))
    } catch (_: Exception) {
        null
    }

    private fun rot13(value: String): String = buildString {
        for (char in value) {
            append(
                when {
                    char in 'A'..'Z' -> ('A'.code + (char.code - 'A'.code + 13) % 26)
                    char in 'a'..'z' -> ('a'.code + (char.code - 'a'.code + 13) % 26)
                    else -> char.code
                }.toChar(),
            )
        }
    }

    // ------------------------------------------------------------------
    // base64 (flatB64ToBytes / flatBytesToUtf8) — the tolerant decode the
    // VOE payload needs: junk stripped, incomplete tail dropped, never a throw.
    // ------------------------------------------------------------------

    internal fun b64Bytes(value: String): ByteArray {
        val cleaned = value.filter { B64_ALPHABET.indexOf(it) != -1 }
        val out = ArrayList<Byte>(cleaned.length * 3 / 4 + 1)
        var index = 0
        while (index < cleaned.length) {
            val a = B64_ALPHABET.indexOf(cleaned[index])
            val b = if (index + 1 < cleaned.length) B64_ALPHABET.indexOf(cleaned[index + 1]) else -1
            val c = if (index + 2 < cleaned.length) B64_ALPHABET.indexOf(cleaned[index + 2]) else -1
            val d = if (index + 3 < cleaned.length) B64_ALPHABET.indexOf(cleaned[index + 3]) else -1
            if (a != -1 && b != -1) {
                val combined = (a shl 18) or (b shl 12) or ((if (c == -1) 0 else c) shl 6) or (if (d == -1) 0 else d)
                out.add(((combined shr 16) and 0xFF).toByte())
                if (c != -1) out.add(((combined shr 8) and 0xFF).toByte())
                if (d != -1) out.add((combined and 0xFF).toByte())
            }
            index += 4
        }
        return out.toByteArray()
    }

    internal fun b64ToUtf8(value: String): String = String(b64Bytes(value), Charsets.UTF_8)

    internal companion object {
        const val LOG_TAG = "EsencialVod"

        /** The browser UA the verified flow sends everywhere (S6: no credentials, no keys). */
        const val BROWSER_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/120.0.0.0 Safari/537.36"
        const val HTML_ACCEPT = "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"

        const val FAMILY_VOE = "voe"
        const val FAMILY_STREAMWISH = "streamwish"
        const val FAMILY_VIDHIDE = "vidhide"
        const val FAMILY_UQLOAD = "uqload"
        const val FAMILY_ZILLA = "zilla"
        const val FAMILY_STREAMTAPE = "streamtape"
        const val FAMILY_MP4UPLOAD = "mp4upload"
        const val FAMILY_GOODSTREAM = "goodstream"
        const val FAMILY_VIMEOS = "vimeos"

        private const val FAMILY_LACLOUD = "lacloud"
        private const val FAMILY_DOODSTREAM = "doodstream"
        private const val FAMILY_PACKER = "packer"

        /** The host fingerprint table of the verified flow (`FLAT_FAMILIES`). */
        val FAMILIES: List<Pair<String, List<String>>> = listOf(
            FAMILY_VOE to listOf("voe.sx", "voe-sx", "voex.sx", "marissashare", "cloudwindow"),
            FAMILY_STREAMWISH to listOf(
                "hlswish", "streamwish", "hglink", "audinifer", "embedwish", "awish", "dwish",
                "strwish", "filelions", "wishembed", "wishfast", "hanerix", "vibuxer",
            ),
            FAMILY_VIDHIDE to listOf(
                "vidhide", "minochinos", "dintezuvio", "acek-cdn", "vedonm", "vidhidepro",
                "masukestin", "dramiyos",
            ),
            FAMILY_UQLOAD to listOf("uqload"),
            FAMILY_ZILLA to listOf("zilla-networks"),
            FAMILY_STREAMTAPE to listOf("streamtape"),
            FAMILY_MP4UPLOAD to listOf("mp4upload"),
            FAMILY_GOODSTREAM to listOf("goodstream", "gs.one"),
            FAMILY_VIMEOS to listOf("vimeos"),
            FAMILY_LACLOUD to listOf("lacloud.live"),
            FAMILY_DOODSTREAM to listOf("dood", "d0000d", "ds2video", "ds2play", "dsvplay"),
            FAMILY_PACKER to listOf("earnvids.com", "earnl.one", "vidnova.online", "streamfort.online"),
        )

        fun familyOf(url: String): String? {
            val lowered = url.lowercase()
            for ((family, hosts) in FAMILIES) {
                for (host in hosts) if (lowered.contains(host)) return family
            }
            return null
        }

        /** The label the ranking wears for a family: the verified `flatServerLabel`. */
        fun serverLabelOf(url: String): String = when (familyOf(url)) {
            FAMILY_STREAMWISH -> "StreamWish"
            FAMILY_VOE -> "VOE"
            FAMILY_GOODSTREAM -> "GoodStream"
            FAMILY_VIMEOS -> "Vimeos"
            FAMILY_VIDHIDE -> "VidHide"
            FAMILY_UQLOAD -> "Uqload"
            FAMILY_ZILLA -> "Zilla"
            FAMILY_STREAMTAPE -> "Streamtape"
            FAMILY_MP4UPLOAD -> "MP4Upload"
            FAMILY_DOODSTREAM -> "DoodStream"
            FAMILY_LACLOUD -> "Lacloud"
            FAMILY_PACKER -> "EarnVids"
            else -> "Online"
        }

        private val QUALITY_MAPS: Map<String, Map<String, String>> = mapOf(
            FAMILY_VIMEOS to mapOf("h" to "720p", "n" to "480p"),
            FAMILY_GOODSTREAM to mapOf("x" to "1080p", "h" to "720p", "n" to "480p", "l" to "360p"),
            FAMILY_VIDHIDE to mapOf("n" to "720p", "l" to "480p"),
            FAMILY_STREAMWISH to mapOf("x" to "1080p", "h" to "1080p", "n" to "720p", "l" to "480p"),
            FAMILY_VOE to mapOf("n" to "720p", "l" to "360p"),
        )

        private val QUALITY_HOST_MAPS: List<Pair<String, String>> = listOf(
            "vimeos" to FAMILY_VIMEOS,
            "goodstream" to FAMILY_GOODSTREAM,
            "cloudwindow-route" to FAMILY_VOE,
            "dramiyos" to FAMILY_VIDHIDE,
            "minochinos" to FAMILY_VIDHIDE,
            "vidhide" to FAMILY_VIDHIDE,
            "dintezuvio" to FAMILY_VIDHIDE,
            "acek-cdn" to FAMILY_VIDHIDE,
            "premilkyway" to FAMILY_STREAMWISH,
            "hlswish" to FAMILY_STREAMWISH,
            "vibuxer" to FAMILY_STREAMWISH,
            "streamwish" to FAMILY_STREAMWISH,
            "centaurus" to FAMILY_STREAMWISH,
        )

        private val URLSET = Regex("_,([a-z,]+),\\.urlset")
        private val PLAIN_P = Regex("[_\\-/](\\d{3,4})p")

        /** The playlist quality port of `flatQualityFromUrl`: host map first, plain "…p" second. */
        fun qualityFromUrl(url: String?): String {
            if (url.isNullOrEmpty()) return "Unknown"
            val lowered = url.lowercase()
            val mapName = QUALITY_HOST_MAPS.firstOrNull { (host, _) -> lowered.contains(host) }?.second
            val map = mapName?.let { QUALITY_MAPS[it] }
            if (map != null) {
                val segment = URLSET.find(url)?.groupValues?.get(1)
                if (segment != null) {
                    val variants = segment.split(",").filter { it.isNotEmpty() }
                    for (key in listOf("x", "o", "h", "n", "l")) {
                        if (variants.contains(key) && map.containsKey(key)) return map.getValue(key)
                    }
                }
            }
            return PLAIN_P.find(url)?.let { "${it.groupValues[1]}p" } ?: "Unknown"
        }

        private val PACKER_EVAL = Regex(
            "eval\\(function\\(p,a,c,k,e,[dr]\\)\\{[\\s\\S]*?\\}\\s*\\('([\\s\\S]*?)',\\s*(\\d+),\\s*(\\d+),\\s*'([\\s\\S]*?)'\\.split\\('\\|'\\)",
        )
        private const val PACKER_ALPHABET = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"

        private val VOE_MARKERS = listOf("@\$", "^^", "~@", "%?", "*~", "!!", "#&")

        private const val B64_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

        /** The one host family the verified flow refuses outright (`FLAT_BLOCKED_EMBEDS`). */
        fun isBlocked(url: String): Boolean = url.lowercase().contains("waaw.to")

        fun isMorencius(url: String): Boolean = url.lowercase().contains("morencius.com")
    }
}
