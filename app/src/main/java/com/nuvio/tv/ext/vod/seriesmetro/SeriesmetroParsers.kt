package com.nuvio.tv.ext.vod.seriesmetro

/**
 * Pure parsers for www3.seriesmetro.net (WordPress + Yoast, custom theme), ported line-by-line
 * from the verified Python client (`webapi/seriesmetro-api/seriesmetro.py`).
 *
 * Two traps kept from the verified port:
 *   * Every page repeats a genre MENU (~12 categories); genres are read only from `.entry-meta`.
 *   * No JSON-LD and no itemprop markup: every field comes from the theme's CSS classes.
 */
object SeriesmetroParsers {

    private val WS = Regex("\\s+")
    private val BR = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE)

    fun clean(fragment: String?): String {
        if (fragment.isNullOrEmpty()) return ""
        val unescaped = fragment
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&#039;", "'")
        return unescaped.replace(Regex("<[^>]+>"), " ").replace(WS, " ").trim()
    }

    private fun first(pattern: String, html: String): String? =
        Regex(pattern, setOf(RegexOption.DOT_MATCHES_ALL)).find(html)?.groupValues?.get(1)

    /** The theme renders an empty vote as 0; treat it as "no rating". */
    fun rating(value: String?): Double? {
        if (value.isNullOrEmpty()) return null
        val score = value.toDoubleOrNull() ?: return null
        return if (score > 0) score else null
    }

    fun slugify(text: String): String {
        val decomposed = java.text.Normalizer.normalize(text.lowercase(), java.text.Normalizer.Form.NFKD)
        return decomposed
            .replace(Regex("\\p{M}+"), "")
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
    }

    private val TITLE_YEAR = Regex("^(.*?)\\s*\\((\\d{4})\\)\\s*$")
    private val LIST_ITEM = Regex("<li id=\"post-\\d+\" class=\"([^\"]*)\"(.*?)</li>",
        setOf(RegexOption.DOT_MATCHES_ALL))
    private val DETAIL_LINK =
        Regex("href=\"(?:https://www3\\.seriesmetro\\.net)?/(serie|pelicula)/([^\"/?#]+)/\"")

    /** The theme labels movies as "movies"/"type-movies", not "pelicula". */
    fun kindFromClasses(classes: String): String? {
        val tokens = classes.split(' ').toSet()
        if (tokens.intersect(setOf("series", "type-series")).isNotEmpty()) return "series"
        if (tokens.intersect(setOf("movies", "type-movies", "pelicula", "type-pelicula")).isNotEmpty()) {
            return "peliculas"
        }
        return null
    }

    private fun card(
        block: String,
        kind: String?,
        url: String,
    ): SeriesmetroItem? {
        var title = clean(first("class=\"entry-title\"[^>]*>(.*?)</h2>", block))
        val poster = first("<img[^>]+(?:data-src|src)=\"([^\"]+)\"", block)
        val vote = first("class=\"vote[^\"]*\"[^>]*>(.*?)</span>\\s*</span>", block)
            ?: first("class=\"vote[^\"]*\"[^>]*>(.*?)</div>", block)
        val ratingValue = first("([\\d]+\\.?[\\d]*)", clean(vote))
        if (title.isEmpty() && poster == null) return null
        var cardYear: String? = null
        val labelled = TITLE_YEAR.find(title)
        if (labelled != null) {
            title = labelled.groupValues[1].trim()
            cardYear = labelled.groupValues[2]
        }
        return SeriesmetroItem(
            url = url,
            kind = kind,
            title = title.ifEmpty { null },
            year = first("class=\"year[^\"]*\"[^>]*>\\s*(\\d{4})", block) ?: cardYear,
            rating = rating(ratingValue),
            // Protocol-relative posters (//image.tmdb…) get the https: scheme.
            poster = poster?.let { if (it.startsWith("//")) "https:$it" else it },
        )
    }

    /** Listing and search cards, de-duplicated by URL. */
    fun parseItems(html: String, baseUrl: String = "https://www3.seriesmetro.net"): List<SeriesmetroItem> {
        val items = mutableListOf<SeriesmetroItem>()
        val seen = mutableSetOf<String>()
        for (match in LIST_ITEM.findAll(html)) {
            val kind = kindFromClasses(match.groupValues[1])
            val link = DETAIL_LINK.find(match.groupValues[2]) ?: continue
            val url = "$baseUrl/${link.groupValues[1]}/${link.groupValues[2]}/"
            if (url in seen) continue
            val item = card(match.groupValues[2], kind, url) ?: continue
            seen += url
            items += item
        }
        return items
    }

    /** Highest page number linked by the pager (the theme has no 'de N' text). */
    fun parsePagination(html: String): Int? =
        Regex("/page/(\\d+)/").findAll(html).mapNotNull { it.groupValues[1].toIntOrNull() }.maxOrNull()

    // ------------------------------------------------------------------
    // Episodes (the season rendered on the detail page)
    // ------------------------------------------------------------------

    /**
     * The episode list is not reliably closed by a `</section>`, so everything after the
     * `#episode_by_temp` marker is scanned and the `.episodes` articles are collected.
     */
    fun parseEpisodes(html: String, baseUrl: String = "https://www3.seriesmetro.net"): List<SeriesmetroEpisode> {
        val marker = html.indexOf("id=\"episode_by_temp\"")
        if (marker == -1) return emptyList()
        val section = html.substring(marker)
        val episodes = mutableListOf<SeriesmetroEpisode>()
        val seen = mutableSetOf<Pair<String?, String?>>()
        for (body in Regex("<article class=\"post[^\"]*episodes[^\"]*\"(.*?)</article>",
            setOf(RegexOption.DOT_MATCHES_ALL)).findAll(section).map { it.groupValues[1] }) {
            val link = Regex("href=\"(?:https?://[^\"]+)?(/capitulo/[^\"]+/)\"").find(body)
            val url = link?.groupValues?.get(1)?.let { relative ->
                when {
                    relative.startsWith("//") -> "https:$relative"
                    relative.startsWith("/") -> "$baseUrl$relative"
                    else -> relative
                }
            }
            val number = clean(first("class=\"num-epi\"[^>]*>(.*?)</span>", body)).ifEmpty { null }
            if ((number to url) in seen) continue
            seen += number to url
            episodes += SeriesmetroEpisode(
                number = number,
                title = clean(first("class=\"entry-title\"[^>]*>(.*?)</h2>", body)).ifEmpty { null },
                url = url,
            )
        }
        return episodes
    }

    // ------------------------------------------------------------------
    // Detail
    // ------------------------------------------------------------------

    fun parseDetail(html: String, url: String = "", baseUrl: String = "https://www3.seriesmetro.net"): SeriesmetroDetail {
        val heading = clean(
            first("<h1[^>]*class=\"[^\"]*entry-title[^\"]*\"[^>]*>(.*?)</h1>", html)
                ?: first("<h1[^>]*>(.*?)</h1>", html),
        )
        var title = heading
        var year: String? = null
        val labelled = TITLE_YEAR.find(heading)
        if (labelled != null) {
            title = labelled.groupValues[1].trim()
            year = labelled.groupValues[2]
        }

        // Genres only from the entry-meta block: the page repeats a genre menu.
        val meta = first("class=\"entry-meta\"[^>]*>(.*?)</div>", html).orEmpty()
        val genres = Regex("/category/[^\"]+/\"[^>]*>(.*?)</a>", setOf(RegexOption.DOT_MATCHES_ALL))
            .findAll(meta).map { clean(it.groupValues[1]) }.filter { it.isNotEmpty() }.toList()

        val description = first("class=\"description\"[^>]*>\\s*<p[^>]*>(.*?)</p>", html).orEmpty()
        var originalTitle: String? = null
        var synopsisBody = description
        if (BR.containsMatchIn(description)) {
            val parts = BR.split(description, limit = 2)
            originalTitle = clean(parts[0]).ifEmpty { null }
            synopsisBody = if (parts.size > 1) parts[1] else ""
        }
        val synopsis = clean(synopsisBody)

        val ratingValue = first("class=\"vote[^\"]*\"[^>]*>\\s*<span class=\"num\">\\s*([\\d.]+)", html)
        val seasons = first("class=\"seasons\"[^>]*>\\s*<span>\\s*(\\d+)\\s*</span>", html)

        return SeriesmetroDetail(
            url = url.ifEmpty { null },
            kind = url.trimEnd('/').takeIf { it.isNotEmpty() }
                ?.substringBeforeLast('/')?.substringAfterLast('/')
                ?.let { segment -> if (segment == "serie") "series" else if (segment == "pelicula") "peliculas" else null },
            title = title.ifEmpty { null },
            year = year ?: clean(first("class=\"year[^\"]*\"[^>]*>\\s*(\\d{4})", html)).ifEmpty { null },
            originalTitle = originalTitle,
            rating = rating(ratingValue),
            genres = genres,
            seasons = seasons?.toIntOrNull(),
            synopsis = synopsis.ifEmpty { null },
            episodes = parseEpisodes(html, baseUrl),
            poster = first("<meta[^>]+property=\"og:image\"[^>]+content=\"([^\"]+)\"", html)
                ?: first("<img[^>]+(?:data-src|src)=\"(//image\\.tmdb[^\"]+)\"", html)?.let { "https:$it" },
        )
    }

    // ------------------------------------------------------------------
    // Sitemaps (Yoast; series only — there is no peliculas shard)
    // ------------------------------------------------------------------

    fun parseSitemapLocs(xml: String): List<String> =
        Regex("<loc>(.*?)</loc>", setOf(RegexOption.DOT_MATCHES_ALL)).findAll(xml).mapNotNull { match ->
            val text = match.groupValues[1].trim()
            val cdata = Regex("<!\\[CDATA\\[(.*?)\\]\\]>", setOf(RegexOption.DOT_MATCHES_ALL)).find(text)
            val loc = (cdata?.groupValues?.get(1) ?: text).trim()
            loc.ifEmpty { null }
        }.toList()
}
