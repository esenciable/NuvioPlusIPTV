package com.nuvio.tv.ext.vod.torofilm

/**
 * Pure parsers for the WordPress torofilm theme (www2.pelisforte.se), ported line-by-line from
 * the verified Python client (`webapi/pelisforte-api/pelisforte.py`).
 *
 * Two traps kept from the verified port:
 *   * The page repeats the whole genre menu, so genres are read only from the header `.genres`
 *     span, never from the whole document.
 *   * Canonical URLs have NO trailing slash; requesting one costs a 301.
 */
object TorofilmParsers {

    private val WS = Regex("\\s+")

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

    private fun all(pattern: String, html: String): List<MatchResult> =
        Regex(pattern, setOf(RegexOption.DOT_MATCHES_ALL)).findAll(html).toList()

    /** "Title (2024)" → (title, year). */
    fun titleYear(text: String?): Pair<String, String?> {
        val t = text ?: ""
        val match = Regex("^(.*?)\\s*\\((\\d{4})\\)\\s*$").find(t)
        if (match != null) return match.groupValues[1].trim() to match.groupValues[2]
        return t.trim() to null
    }

    // ------------------------------------------------------------------
    // Listing + search cards
    // ------------------------------------------------------------------

    private val ARTICLE = Regex("<article class=\"([^\"]*)\"(.*?)</article>",
        setOf(RegexOption.DOT_MATCHES_ALL))
    private val DETAIL_LINK =
        Regex("href=\"(?:https://[^\"/]+)?/(pelicula|serie)/([^\"?#]+)\"")

    /** Cards of a listing or search page, de-duplicated by URL. */
    fun parseItems(html: String, baseUrl: String = "https://www2.pelisforte.se"): List<TorofilmItem> {
        val items = mutableListOf<TorofilmItem>()
        val seen = mutableSetOf<String>()
        for (match in ARTICLE.findAll(html)) {
            val classes = match.groupValues[1]
            val body = match.groupValues[2]
            val link = DETAIL_LINK.find(body) ?: continue
            val segment = link.groupValues[1]
            val slug = link.groupValues[2]
            val url = "$baseUrl/$segment/$slug"
            if (url in seen) continue
            seen += url
            val (title, _) = titleYear(clean(first("class=\"[^\"]*entry-title[^\"]*\"[^>]*>(.*?)</h2>", body)))
            val rating = first("class=\"[^\"]*vote[^\"]*\"[^>]*>\\s*(?:<span>[^<]*</span>)?\\s*([\\d.]+)", body)
            val poster = first("<img[^>]+(?:data-src|src)=\"([^\"]+)\"", body)
            items += TorofilmItem(
                url = url,
                slug = slug,
                kind = segment,
                title = title.ifEmpty { null },
                rating = rating?.toDoubleOrNull(),
                poster = poster,
                quality = classes.split(' ')
                    .firstOrNull { it.startsWith("calidad-") }?.substringAfter('-'),
            )
        }
        return items
    }

    /** Highest page number linked by the pager (`/page/<N>`), else the "Página X de Y" widget. */
    fun parsePagination(html: String): Int? {
        val numbers = Regex("/page/(\\d+)").findAll(html).mapNotNull { it.groupValues[1].toIntOrNull() }.toList()
        if (numbers.isNotEmpty()) return numbers.max()
        val total = first("P[áa]gina\\s+\\d+\\s+de\\s+(\\d+)", html)
        return total?.toIntOrNull()
    }

    // ------------------------------------------------------------------
    // Detail
    // ------------------------------------------------------------------

    fun parseDetail(html: String, url: String = ""): TorofilmDetail {
        val (title, headingYear) = titleYear(clean(first("<h1[^>]*>(.*?)</h1>", html)))

        // `.entry-meta > span.genres` has the title's genres; everywhere else the document
        // repeats the full 21-genre menu.
        val header = first("class=\"[^\"]*\\bgenres\\b[^\"]*\"[^>]*>(.*?)</span>", html).orEmpty()
        val genres = Regex("href=\"[^\"]*/peliculas/[^\"]+\"[^>]*>(.*?)</a>",
            setOf(RegexOption.DOT_MATCHES_ALL))
            .findAll(header).map { clean(it.groupValues[1]) }
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()

        var directors = emptyList<String>()
        var cast = emptyList<String>()
        for (match in all(
            "<li>\\s*<span>\\s*(Director|Actores|Reparto)\\s*</span>\\s*<p>(.*?)</p>\\s*</li>", html,
        )) {
            val label = match.groupValues[1]
            val people = Regex("<a[^>]*>(.*?)</a>", setOf(RegexOption.DOT_MATCHES_ALL))
                .findAll(match.groupValues[2])
                .map { clean(it.groupValues[1]) }
                .filter { it.isNotEmpty() }
                .toList()
            if (label == "Director") directors = people else cast = people
        }

        val synopsis = clean(first("class=\"description\"[^>]*>\\s*<p[^>]*>(.*?)</p>", html))

        return TorofilmDetail(
            url = url.ifEmpty { null },
            kind = url.takeIf { it.isNotEmpty() }?.split('/')?.dropLast(1)?.last(),
            title = title.ifEmpty { null },
            year = first("class=\"[^\"]*\\byear\\b[^\"]*\"[^>]*>\\s*(\\d{4})\\s*<", html) ?: headingYear,
            genres = genres,
            directors = directors,
            cast = cast,
            synopsis = synopsis.ifEmpty { null },
            poster = first("<meta[^>]+property=\"og:image\"[^>]+content=\"([^\"]+)\"", html)
                ?: first("<img[^>]+(?:data-src|src)=\"(https?://[^\"]+uploads[^\"]+)\"", html),
        )
    }

    // ------------------------------------------------------------------
    // Sitemaps (Yoast; plain locs and CDATA)
    // ------------------------------------------------------------------

    fun parseSitemapLocs(xml: String): List<String> =
        Regex("<loc>(.*?)</loc>", setOf(RegexOption.DOT_MATCHES_ALL)).findAll(xml).mapNotNull { match ->
            val text = match.groupValues[1].trim()
            val cdata = Regex("<!\\[CDATA\\[(.*?)\\]\\]>", setOf(RegexOption.DOT_MATCHES_ALL)).find(text)
            val loc = (cdata?.groupValues?.get(1) ?: text).trim()
            loc.ifEmpty { null }
        }.toList()
}
