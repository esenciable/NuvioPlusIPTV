package com.nuvio.tv.ext.vod.hackstore

/**
 * Pure parsers for hackstore.is (WordPress + AIOSEO, NOT DooPlay), ported line-by-line from the
 * verified Python client (`webapi/hackstore-api/hackstore.py`) — same regexes, same fallbacks.
 *
 * Deltas from the DooPlay parsers: no nonce and no AJAX search (`/?s=<query>` answers
 * server-rendered HTML), sitemap locs wrapped in CDATA, listing items collected by their detail
 * link from a 900-char window (the cards mix several styles), and a plain-text
 * "Información:" metadata block where most fields live.
 */
object HackstoreParsers {

    private val WS = Regex("\\s+")

    fun clean(fragment: String?): String {
        if (fragment.isNullOrEmpty()) return ""
        val text = fragment.replace(Regex("<[^>]+>"), " ")
        val unescaped = text
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&#039;", "'")
        return unescaped.replace(WS, " ").trim()
    }

    private fun first(pattern: String, html: String): String? =
        Regex(pattern, setOf(RegexOption.DOT_MATCHES_ALL)).find(html)?.groupValues?.get(1)

    /**
     * The site renders credits as one comma-separated line, trailing comma. Drops the " y "
     * connector, "(en 1 Link)" and similar noise, and duplicates.
     */
    fun splitPeople(value: String?): List<String> {
        if (value.isNullOrEmpty()) return emptyList()
        val people = mutableListOf<String>()
        for (chunk in value.replace(" y ", ",").split(",")) {
            val name = chunk.trim().trimEnd('.').trim()
            if (name.isEmpty() || name.startsWith("(")) continue
            if (name.length > 1 && name !in people) people += name
        }
        return people
    }

    fun slugify(text: String): String {
        val decomposed = java.text.Normalizer.normalize(text.lowercase(), java.text.Normalizer.Form.NFKD)
        return decomposed
            .replace(Regex("\\p{M}+"), "")
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
    }

    // ------------------------------------------------------------------
    // Listing + search items
    // ------------------------------------------------------------------

    private val ITEM = Regex("href=\"(?:https://hackstore\\.is)?/(peliculas|series|animes)/([^\"/?#]+)/\"")
    private val TITLE_YEAR = Regex("^(.*?)\\s*\\((\\d{4})\\)\\s*$")

    /**
     * Listing and search results. Both views mix several card styles, so items are collected by
     * their detail link and read from the following window, then de-duplicated by URL. A link
     * without media (no alt/title AND no poster) is ignored.
     */
    fun parseItems(html: String, baseUrl: String = "https://hackstore.is"): List<HackstoreItem> {
        val items = mutableListOf<HackstoreItem>()
        val seen = mutableSetOf<String>()
        for (match in ITEM.findAll(html)) {
            val kind = match.groupValues[1]
            val slug = match.groupValues[2]
            val url = "$baseUrl/$kind/$slug/"
            if (url in seen) continue
            val window = html.substring(match.range.first, minOf(match.range.first + 900, html.length))
            val alt = first("alt=\"([^\"]+)\"", window) ?: first("title=\"([^\"]+)\"", window)
            val poster = first("data-src=\"([^\"]+)\"", window) ?: first("<img[^>]+src=\"(http[^\"]+)\"", window)
            if (alt == null && poster == null) continue
            seen += url
            var title = clean(alt)
            var year: String? = null
            val labelled = TITLE_YEAR.find(title)
            if (labelled != null) {
                title = labelled.groupValues[1].trim()
                year = labelled.groupValues[2]
            }
            items += HackstoreItem(
                url = url,
                kind = kind,
                title = title.ifEmpty { null },
                year = year ?: first("class=\"audio\"[^>]*>\\s*(\\d{4})\\s*<", window),
                poster = poster,
            )
        }
        return items
    }

    /** Total pages of a listing: the "Página X de Y" widget, else the highest linked page. */
    fun parsePagination(html: String): Int? {
        val total = first("P[áa]gina\\s+\\d+\\s+de\\s+(\\d+)", html)
        if (total != null) return total.toIntOrNull()
        return Regex("/page/(\\d+)/").findAll(html).mapNotNull { it.groupValues[1].toIntOrNull() }
            .maxOrNull()
    }

    // ------------------------------------------------------------------
    // Detail
    // ------------------------------------------------------------------

    private val META_LABEL = Regex(
        "(T[íi]tulo Latino|Genero|G[ée]nero|Pa[íi]s|Duraci[óo]n|A[ñn]o|Director|Elenco|" +
            "Servidores Online|Servidores Descarga)\\s*:\\s*",
    )

    /** Anime pages prefix the H1: "Descargar Anime Cyberpunk: Edgerunners (2022)". */
    private val DOWNLOAD_PREFIX =
        Regex("^\\s*Descargar\\s+(?:Pel[íi]cula|Pelicula|Serie|Anime|Animes)\\s+", RegexOption.IGNORE_CASE)

    /** The plain-text 'Información:' block where every field lives. */
    private fun metadataBlock(html: String): String {
        val marker = html.indexOf("Información:")
        if (marker == -1) return ""
        val start = html.lastIndexOf("<p", marker)
        val end = html.indexOf("</p>", marker)
        return html.substring(start, if (end != -1) end else minOf(marker + 4000, html.length))
    }

    private fun metaFields(block: String): Map<String, String> {
        val fields = mutableMapOf<String, String>()
        val matches = META_LABEL.findAll(block).toList()
        for ((index, match) in matches.withIndex()) {
            val label = match.groupValues[1]
            val stop = if (index + 1 < matches.size) matches[index + 1].range.first else block.length
            fields[slugify(label)] = clean(block.substring(match.range.last + 1, stop))
        }
        return fields
    }

    /**
     * One movie, series or anime detail page. Movies and series share one layout (an
     * "Información:" block); anime pages use a legacy one with `<sub>Titulo original:` and
     * `#ggenre`, so each field falls back to the other layout and finally to the page metadata.
     */
    fun parseDetail(html: String, url: String = "", baseUrl: String = "https://hackstore.is"): HackstoreDetail {
        var heading = clean(first("<h1[^>]*>(.*?)</h1>", html))
        heading = DOWNLOAD_PREFIX.replace(heading, "").trim()
        var title = heading
        var year: String? = null
        val labelled = TITLE_YEAR.find(heading)
        if (labelled != null) {
            title = labelled.groupValues[1].trim()
            year = labelled.groupValues[2]
        }

        val block = metadataBlock(html)
        val fields = metaFields(block)

        var genres = Regex("href=\"[^\"]*/genero/[^\"]+/\"[^>]*>(.*?)</a>", setOf(RegexOption.DOT_MATCHES_ALL))
            .findAll(block).map { clean(it.groupValues[1]) }.toList()
        if (genres.none { it.isNotEmpty() }) {
            val ggenre = first("id=\"ggenre\"(.*?)</div>", html).orEmpty()
            genres = Regex("href=\"[^\"]*/genero/[^\"]+/\"[^>]*>(.*?)</a>", setOf(RegexOption.DOT_MATCHES_ALL))
                .findAll(ggenre).map { clean(it.groupValues[1]) }.toList()
        }

        val synopsisBlock = first(
            "class=\"watch-text\"[^>]*>(.*?)(?:Informaci[óo]n:|<strong)", html,
        ).orEmpty()
        var synopsis = clean(first("<p[^>]*>(.*?)</p>", synopsisBlock))
        if (synopsis.isEmpty()) {
            synopsis = clean(
                first("<meta[^>]+property=\"og:description\"[^>]+content=\"([^\"]*)\"", html)
                    ?: first("<meta[^>]+name=\"description\"[^>]+content=\"([^\"]*)\"", html),
            )
        }

        var latin = fields["titulo-latino"].orEmpty()
        val stripped = TITLE_YEAR.find(latin)
        if (stripped != null) latin = stripped.groupValues[1].trim()
        val original = clean(first("<sub>\\s*Titulo original:\\s*(.*?)</sub>", html)).ifEmpty { latin }

        return HackstoreDetail(
            url = url.ifEmpty { null },
            kind = url.trimEnd('/').takeIf { it.isNotEmpty() }?.substringBeforeLast('/')
                ?.substringAfterLast('/'),
            title = title.ifEmpty { null },
            year = year ?: fields["ano"],
            originalTitle = original.ifEmpty { null },
            country = fields["pais"],
            runtime = fields["duracion"],
            genres = genres.filter { it.isNotEmpty() },
            directors = splitPeople(fields["director"]),
            cast = splitPeople(fields["elenco"]),
            onlineServers = splitPeople(fields["servidores-online"]),
            downloadServers = splitPeople(fields["servidores-descarga"]),
            synopsis = synopsis.ifEmpty { null },
            poster = first("<meta[^>]+property=\"og:image\"[^>]+content=\"([^\"]+)\"", html)
                ?: first("data-src=\"(https?://[^\"]+)\"", html),
        )
    }

    // ------------------------------------------------------------------
    // Sitemaps (AIOSEO wraps every <loc> in CDATA)
    // ------------------------------------------------------------------

    private val CDATA = Regex("<!\\[CDATA\\[(.*?)\\]\\]>", setOf(RegexOption.DOT_MATCHES_ALL))

    fun parseSitemapLocs(xml: String): List<String> =
        Regex("<loc>(.*?)</loc>", setOf(RegexOption.DOT_MATCHES_ALL)).findAll(xml).mapNotNull { match ->
            val text = match.groupValues[1].trim()
            val cdata = CDATA.find(text)
            val loc = (cdata?.groupValues?.get(1) ?: text).trim()
            loc.ifEmpty { null }
        }.toList()
}
