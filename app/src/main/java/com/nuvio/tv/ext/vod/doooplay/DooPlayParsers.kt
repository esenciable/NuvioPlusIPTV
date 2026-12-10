package com.nuvio.tv.ext.vod.doooplay

/**
 * Pure parsers for the WordPress DooPlay theme markup, ported line-by-line from the verified
 * Python client of cinemitas.org (`webapi/cinemitas-api/cinemitas.py`) — same regexes, same
 * fallbacks, same drift guards (brand tags vs real genres, base64-inlined AJAX nonce).
 *
 * Every function is String-in/model-out: no network, no Android — the JVM tests pin them with
 * trimmed real-markup fixtures, so a site redesign fails in milliseconds instead of halfway
 * through a crawl.
 */
object DooPlayParsers {

    // ------------------------------------------------------------------
    // HTML helpers
    // ------------------------------------------------------------------

    private val WS = Regex("\\s+")

    /** Strips tags, unescapes entities and collapses whitespace. */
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

    private fun first(pattern: String, html: String, group: Int = 1): String? =
        Regex(pattern, setOf(RegexOption.DOT_MATCHES_ALL)).find(html)?.groupValues?.get(group)

    private fun all(pattern: String, html: String): List<MatchResult> =
        Regex(pattern, setOf(RegexOption.DOT_MATCHES_ALL)).findAll(html).toList()

    // ------------------------------------------------------------------
    // Cards (listing pages)
    // ------------------------------------------------------------------

    private val CARD = Regex("<article[^>]*\\bclass=\"[^\"]*\\bitem\\b[^\"]*\"[^>]*>(.*?)</article>",
        setOf(RegexOption.DOT_MATCHES_ALL))

    /**
     * Parses the movie/tvshow cards of one listing page. Cards are `<article class="item">`
     * blocks; anything else (sliders, widgets) is ignored.
     */
    fun parseCards(html: String): List<DooPlayCard> =
        CARD.findAll(html).mapNotNull { match ->
            val block = match.groupValues[1]
            val url = first("[\"']?href=[\"']([^\"']+/(?:movies|tvshows)/[^\"/]+/)[\"']", block)
                ?: first("href=\"([^\"]+/(?:movies|tvshows)/[^\"]+/)\"", block)
            if (url == null) return@mapNotNull null
            DooPlayCard(
                url = url,
                title = clean(first("<h3[^>]*class=\"[^\"]*title[^\"]*\"[^>]*>(.*?)</h3>", block)),
                year = first("<span>\\s*(\\d{4})\\s*</span>", block),
                poster = first("<img[^>]+(?:data-src|src)=\"([^\"]+)\"", block),
                typeLabel = clean(first("class=\"[^\"]*item_type[^\"]*\"[^>]*>(.*?)</span>", block)),
                rating = clean(first("class=\"[^\"]*rating[^\"]*\"[^>]*>(.*?)</span>", block))
                    ?: first("data-rating=\"([\\d.]+)\"", block),
            )
        }.toList()

    // ------------------------------------------------------------------
    // Detail pages
    // ------------------------------------------------------------------

    /** Cast/directors/creators, as the theme renders every credit with the same `.person` card. */
    data class Persons(
        val cast: List<DooPlayPerson> = emptyList(),
        val directors: List<DooPlayPerson> = emptyList(),
        val creators: List<DooPlayPerson> = emptyList(),
    )

    /**
     * Parses one movie or tvshow detail page: core metadata, synopsis (the plot paragraph, NOT
     * the SEO byline "Ver … (year)"), genres with the brand-tag drift guard, and credits.
     */
    fun parseDetail(html: String, url: String = ""): DooPlayDetail {
        val title = clean(
            first("<div class=\"data\">\\s*<h1[^>]*>(.*?)</h1>", html)
                ?: first("<h1[^>]*>(.*?)</h1>", html),
        )
        val tags = tags(html)
        val persons = persons(html)

        // The SEO byline is always "Ver <title> / <original title> (<year>)".
        val byline = clean(first("<h3[^>]*>\\s*<em>\\s*(Ver\\s.{0,200}?\\(\\d{4}\\))", html))
        var originalTitle: String? = null
        if (byline.contains("/")) {
            originalTitle = byline.substringAfter("/").trim().ifEmpty { null }
            if (originalTitle != null) {
                originalTitle = originalTitle.replace(Regex("\\s*\\(\\d{4}\\)\\s*$"), "").ifEmpty { null }
            }
        }
        var description = first("itemprop=\"description\"[^>]*>(.*?)</div>", html)
        if (description == null) {
            // tvshow pages mark the synopsis only with the "Sinopsis" heading.
            description = first(
                "<h2[^>]*>\\s*Sinopsis\\s*</h2>\\s*<(?:div|section)[^>]*>(.*?)</div>", html,
            ).orEmpty()
        }
        val firstParagraph = first("<p[^>]*>(.*?)</p>", description ?: "") ?: description.orEmpty()

        return DooPlayDetail(
            id = first("data-id=\"(\\d+)\"", html) ?: first("postid-(\\d+)", html),
            url = url.ifEmpty { null },
            title = title,
            originalTitle = originalTitle,
            year = first("\\((\\d{4})\\)", title)
                ?: first("class='date'[^>]*>\\s*.*?(\\d{4})", html),
            tagline = clean(first("class='tagline'[^>]*>(.*?)</span>", html)),
            releaseDate = clean(first("itemprop='dateCreated'[^>]*>(.*?)</span>", html)),
            country = clean(first("class='country'[^>]*>(.*?)</span>", html)),
            runtime = clean(first("class='runtime'[^>]*>(.*?)</span>", html)),
            rating = toFloat(clean(first("itemprop=\"ratingValue\"[^>]*>(.*?)<", html))),
            ratingCount = clean(first("itemprop=\"ratingCount\"[^>]*>(.*?)<", html)),
            poster = first(
                "class=\"poster\"[^>]*>\\s*<img[^>]+(?:src|data-src)=\"([^\"]+)\"", html,
            ) ?: first("itemprop=\"image\"[^>]+(?:src|content)=\"([^\"]+)\"", html),
            synopsis = clean(firstParagraph),
            tags = tags.map { it.second },
            genres = tags.filter { it.first !in BRAND_TAGS }.map { it.second },
            cast = persons.cast,
            directors = persons.directors,
            creators = persons.creators,
        )
    }

    private fun toFloat(value: String?): Double? {
        if (value.isNullOrEmpty()) return null
        return value.replace(",", ".").trim().toDoubleOrNull()
    }

    // ------------------------------------------------------------------
    // Persons (cast / directors / creators)
    // ------------------------------------------------------------------

    private val SECTION = Regex(
        "<h2[^>]*>\\s*(Sinopsis|Reparto|Director|Creador|T[ií]tulos similares|Video trailer)\\s*</h2>",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
    )

    private val PERSON_ROLES = mapOf(
        "Director" to "directors",
        "Creador" to "creators",
        "Reparto" to "cast",
    )

    /**
     * The theme renders every credit with the same `.person` card; only the preceding `<h2>`
     * heading tells the role apart.
     */
    private fun persons(html: String): Persons {
        val sections = SECTION.findAll(html)
            .map { it.groupValues[1] to it.range.first }
            .toList()
        val starts = Regex("class=\"person\"").findAll(html).map { it.range.first }.toList()
        val cast = mutableListOf<DooPlayPerson>()
        val directors = mutableListOf<DooPlayPerson>()
        val creators = mutableListOf<DooPlayPerson>()
        for ((index, start) in starts.withIndex()) {
            val end = if (index + 1 < starts.size) starts[index + 1] else start + 1500
            val block = html.substring(start, minOf(end, html.length))
            var role: String? = null
            for ((heading, position) in sections) {
                if (position < start) role = PERSON_ROLES[heading]
            }
            if (role == null) continue
            val name = clean(first("<meta[^>]+content=\"([^\"]*)\"", block))
                ?: clean(first("class=\"name\"[^>]*>\\s*<a[^>]*>(.*?)</a>", block))
            if (name.isNullOrEmpty()) continue
            val person = DooPlayPerson(
                name = name,
                character = clean(first("class=\"caracter\"[^>]*>(.*?)</div>", block)).ifEmpty { null },
            )
            when (role) {
                "cast" -> if (person !in cast) cast += person
                "directors" -> if (person !in directors) directors += person
                "creators" -> if (person !in creators) creators += person
            }
        }
        return Persons(cast = cast, directors = directors, creators = creators)
    }

    // ------------------------------------------------------------------
    // Genre tags with the brand-keyword drift guard
    // ------------------------------------------------------------------

    /**
     * The theme files real genres AND SEO keyword tags under the same `/genre/` base. These slugs
     * are the streaming-brand keywords it injects into every title; `parseDetail` drops them from
     * `genres` (they stay in `tags`), so a catalog never shows "Cuevana3" as a genre.
     */
    val BRAND_TAGS: Set<String> = setOf(
        "aquipelis", "cinecalidad", "cinemitas-net", "cinetux", "cuevana3",
        "cuevana3-vip", "elitestream", "gnula", "inkapelis", "marvel",
        "newpelis-org", "paraveronline", "peliculas-castellano",
        "peliculas-espanol-latino", "peliculas-mas-vistas",
        "peliculas-subtituladas", "peliculasflix", "pelis24", "pelis28",
        "pelisflix", "pelishouse", "pelismart", "pelisplanet", "pelisplay",
        "pelisplus", "pelispop", "poseidonhd", "repelis", "repelishd-tv",
        "series-castellano", "series-espanol-latino", "series-subtituladas",
        "seriesflix", "ultrapelishd", "verpeliculasultra",
    )

    /** (slug, label) pairs of the `/genre/` taxonomy links, de-duplicated. */
    fun tags(html: String): List<Pair<String, String>> {
        val found = all(
            "href=\"(?:https?://[^/\"]+)?/genre/([^\"]+)/\"[^>]*>(.*?)</a>", html,
        )
        val out = mutableListOf<Pair<String, String>>()
        val seen = mutableSetOf<String>()
        for (match in found) {
            val slug = match.groupValues[1].lowercase()
            val label = clean(match.groupValues[2]).ifEmpty { slug.replace("-", " ") }
            if (slug.isNotEmpty() && seen.add(slug)) out += slug to label
        }
        return out
    }

    /**
     * Every `/genre/` link of a title, classified brand keyword or real genre. Drift guard: when
     * the site invents a new streaming-brand tag, it shows up here as `brand=false` next to real
     * genres, so it is easy to spot and blocklist instead of silently polluting `genres`.
     */
    fun tagInventory(html: String): List<DooPlayTag> =
        tags(html).map { (slug, label) -> DooPlayTag(slug, label, brand = slug in BRAND_TAGS) }

    // ------------------------------------------------------------------
    // Pagination
    // ------------------------------------------------------------------

    private val PAGINATION = Regex(
        "href=\"(?:https?://[^\"/]+)?(?<path>/[^\"]*?/page/(?<number>\\d+)/?)\"",
    )

    /** Total pages of a listing: the "Página X de Y" widget, else the highest linked page. */
    fun parsePagination(html: String): Int? {
        val total = first("P[áa]gina\\s+\\d+\\s+de\\s+(\\d+)", html)
        if (total != null) return total.toIntOrNull()
        return PAGINATION.findAll(html).mapNotNull { it.groups["number"]?.value?.toIntOrNull() }
            .maxOrNull()
    }

    // ------------------------------------------------------------------
    // Sitemaps
    // ------------------------------------------------------------------

    /** Every `<loc>` of one sitemap XML document. */
    fun parseSitemapLocs(xml: String): List<String> =
        Regex("<loc>\\s*([^<]+?)\\s*</loc>").findAll(xml).map { it.groupValues[1].trim() }.toList()

    // ------------------------------------------------------------------
    // The base64-inlined AJAX config (dtGonza)
    // ------------------------------------------------------------------

    private val DATA_SCRIPT = Regex("src=\"data:text/javascript;base64,([A-Za-z0-9+/=]+)\"")

    /**
     * Finds the theme's runtime AJAX config inside the page: LiteSpeed inlines the theme's
     * localized script as a base64 data URL, so the nonce is not visible to a plain text search
     * of the HTML. Answers null when the page carries no readable config.
     */
    fun extractAjaxConfig(html: String): DooPlayAjaxConfig? {
        for (payload in DATA_SCRIPT.findAll(html).map { it.groupValues[1] }) {
            val source = try {
                java.util.Base64.getDecoder().decode(payload).toString(Charsets.UTF_8)
            } catch (_: IllegalArgumentException) {
                continue
            }
            val marker = source.indexOf("dtGonza=")
            if (marker == -1) continue
            val brace = source.indexOf('{', marker)
            val blob = balancedObject(source, brace) ?: continue
            val config = runCatching { parseJsonShallow(blob) }.getOrNull() ?: continue
            val api = config["api"]
            val nonce = config["nonce"]
            if (!api.isNullOrEmpty() && !nonce.isNullOrEmpty()) {
                return DooPlayAjaxConfig(api = api, nonce = nonce)
            }
        }
        return null
    }

    /** The JSON object literal that starts at [start], or null (handles nested braces and strings). */
    internal fun balancedObject(text: String, start: Int): String? {
        if (start < 0 || start >= text.length || text[start] != '{') return null
        var depth = 0
        var inString = false
        var escaped = false
        for (index in start until text.length) {
            val char = text[index]
            if (inString) {
                when {
                    escaped -> escaped = false
                    char == '\\' -> escaped = true
                    char == '"' -> inString = false
                }
                continue
            }
            when {
                char == '"' -> inString = true
                char == '{' -> depth++
                char == '}' -> {
                    depth--
                    if (depth == 0) return text.substring(start, index + 1)
                }
            }
        }
        return null
    }

    /**
     * Top-level string fields of a flat JSON object, without a JSON dependency: the dtGonza blob
     * is flat (`api`, `nonce`, nested `strings` are skipped).
     */
    private fun parseJsonShallow(blob: String): Map<String, String> {
        val out = mutableMapOf<String, String>()
        var index = 1
        while (index < blob.length - 1) {
            val keyStart = blob.indexOf('"', index)
            if (keyStart == -1) break
            val keyEnd = blob.indexOf('"', keyStart + 1)
            if (keyEnd == -1) break
            val key = blob.substring(keyStart + 1, keyEnd)
            val colon = blob.indexOf(':', keyEnd)
            if (colon == -1) break
            when (blob.getOrNull(colon + 1)) {
                '"' -> {
                    val valueEnd = findStringEnd(blob, colon + 2)
                    if (valueEnd != null) {
                        out[key] = blob.substring(colon + 2, valueEnd)
                        index = valueEnd + 1
                    } else break
                }
                '{' -> {
                    val nestedEnd = balancedObject(blob, colon + 1)?.length ?: break
                    index = colon + 1 + nestedEnd
                }
                else -> {
                    index = colon + 1
                }
            }
        }
        return out
    }

    private fun findStringEnd(text: String, start: Int): Int? {
        var escaped = false
        for (i in start until text.length) {
            when {
                escaped -> escaped = false
                text[i] == '\\' -> escaped = true
                text[i] == '"' -> return i
            }
        }
        return null
    }
}
