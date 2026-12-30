package com.nuvio.tv.livetv.data

import java.text.Normalizer
import java.util.Locale

/**
 * Tidies a provider's channel name ("UK| TNT SPORTS 1 ᴴᴰ ★") for guide matching only; the name
 * on screen never changes. The country is kept, so a German channel never picks up a British
 * guide's listings.
 */
internal object ChannelNameCleaner {

    /**
     * [key]: the tidied name. [loose]: the same with "sports" read as "sport". [tokens]: the words
     * in alphabetical order with a trailing plural "s" dropped, so "Sports TNT 1" and "TNT Sport 1"
     * read the same (word order and plural don't change which channel it is).
     */
    data class Cleaned(val key: String, val loose: String, val country: String?, val tokens: String = "") {
        val wordCount: Int get() = if (tokens.isEmpty()) 0 else tokens.count { it == ' ' } + 1
    }

    private val COUNTRIES = mapOf(
        "uk" to "uk", "gb" to "uk", "ie" to "ie", "us" to "us", "usa" to "us", "ca" to "ca",
        "de" to "de", "ger" to "de", "at" to "at", "ch" to "ch", "it" to "it", "ita" to "it",
        "fr" to "fr", "es" to "es", "esp" to "es", "nl" to "nl", "be" to "be", "pt" to "pt",
        "pl" to "pl", "se" to "se", "no" to "no", "dk" to "dk", "fi" to "fi", "au" to "au",
        "nz" to "nz", "za" to "za", "ng" to "ng", "tr" to "tr", "gr" to "gr", "ro" to "ro"
    )

    /** Countries written out in full. Only read when a separator follows, so "France 24" stays whole. */
    private val COUNTRY_NAMES = mapOf(
        "england" to "uk", "britain" to "uk", "ireland" to "ie", "canada" to "ca", "germany" to "de",
        "deutschland" to "de", "deu" to "de", "austria" to "at", "switzerland" to "ch", "italy" to "it",
        "italia" to "it", "france" to "fr", "fra" to "fr", "spain" to "es", "espana" to "es",
        "netherlands" to "nl", "holland" to "nl", "nederland" to "nl", "nld" to "nl", "belgium" to "be",
        "portugal" to "pt", "prt" to "pt", "poland" to "pl", "polska" to "pl", "sweden" to "se",
        "norway" to "no", "denmark" to "dk", "finland" to "fi", "australia" to "au", "nigeria" to "ng",
        "turkey" to "tr", "turkiye" to "tr", "greece" to "gr", "romania" to "ro"
    )

    /** A provider's server name in front of a group: "[line.example.net] NL | SPORT". */
    private val SERVER_TAG = Regex("""^\s*\[[^\]]*[a-z0-9-]\.[a-z]{2,}[^\]]*]""")
    private val LONG_COUNTRY = Regex("""^united (kingdom|states)(?=\s*[^a-z0-9\s+&])""")

    /** Labels providers put in front of the country ("VIP | UK | …"). */
    private val LEADING_LABELS = setOf("vip", "4k", "uhd", "fhd", "hd")

    /** A country written in square brackets, "TNT SPORTS 1 HD [UK]". */
    private val BRACKET_COUNTRY = Regex("""\[\s*(uk|gb|us|usa|ie|de|fr|es|it|nl|pt|pl|se|tr|gr)\s*]""")
    /** A competition or group tag in front of the name, "UCL| TNT SPORTS 1". */
    private val TAG_PREFIX = Regex("""^[^a-z0-9]*[a-z0-9]{2,6}\s*[^a-z0-9\s+&\[(]\s*""")

    private val TYPOS = mapOf("leauge" to "league", "legue" to "league", "leage" to "league", "premiere" to "premier", "chmpions" to "champions")

    private val MARKS = Regex("\\p{M}+")
    private val NON_ALNUM = Regex("[^a-z0-9]+")
    private val BRACKETED = Regex("""\[[^\]]*]|\([^)]*\)""")
    private val LEADING_SYMBOLS = Regex("""^[^a-z0-9]+""")
    private val FIRST_WORD = Regex("""^([a-z]{4,}|[a-z0-9]{2,3})(?![a-z0-9])(.*)$""")
    private val SEPARATOR = Regex("""^\s*[^a-z0-9\s+&]""")
    private val NOISE = Regex(
        """(?<![a-z0-9])(fhd|uhd|hd|sd|4k|8k|hevc|h\.?26[45]|raw|backup|vip|hq|lq|multi|(?:50|60) ?fps|(?:2160|1080|720|576|480)[pi]?|3840p)(?![a-z0-9])"""
    )

    fun clean(name: String): Cleaned {
        // NFKD turns raised letters (ᴴᴰ, ᴿᴬᵂ) into ordinary ones.
        var s = Normalizer.normalize(name, Normalizer.Form.NFKD).replace(MARKS, "").lowercase(Locale.ROOT)
        var country: String? = null
        s = s.replace(SERVER_TAG, "")
        // "[UK] …", "|UK| …", "UK: …", "UK - …", "UK ★ …", "VIP | DE | …"
        for (i in 0 until 3) {
            s = s.replace(LEADING_SYMBOLS, "")
                .replace(LONG_COUNTRY) { if (it.groupValues[1] == "kingdom") "uk" else "usa" }
            val m = FIRST_WORD.find(s) ?: break
            val word = m.groupValues[1]
            val rest = m.groupValues[2]
            val code = COUNTRIES[word]
            val separated = SEPARATOR.containsMatchIn(rest)
            val named = if (separated) COUNTRY_NAMES[word] else null
            if (named != null) {
                country = named
                s = rest
            } else if (code != null && (separated || word == "uk" || word == "usa")) {
                country = code
                s = rest
            } else if (word in LEADING_LABELS && separated) {
                s = rest
            } else break
        }
        // "UCL| TNT SPORTS 1 HD [UK]": the bracket names the country, so the tag in front is only a group label.
        if (country == null) BRACKET_COUNTRY.find(s)?.let { m ->
            country = COUNTRIES[m.groupValues[1]]
            s = s.replace(TAG_PREFIX, "")
        }
        s = s.replace(BRACKETED, " ").replace(NOISE, " ").replace("+", " plus ").replace("&", " and ")
        var words = s.split(NON_ALNUM).filter { it.isNotEmpty() }
        // Providers' own typos for common words ("PREMIER LEAUGE").
        words = words.map { TYPOS[it] ?: it }
        // A channel called just "LFC" is "LFC TV" in the guides (the provider drops the "TV").
        if (words == listOf("lfc")) words = listOf("lfc", "tv")
        // "Auto Motor Sport Channel" is "Auto Motor Sport" in the guide; "Disney Channel" keeps it.
        if (words.size > 2 && words.last() == "channel") words = words.dropLast(1)
        // "Racing TV UK" is "Racing TV" in the guide; only when a country is already known to be British.
        if (words.size > 2 && words.last() == "uk" && country == "uk") words = words.dropLast(1)
        return Cleaned(
            key = words.joinToString(""),
            loose = words.joinToString("") { if (it == "sports") "sport" else it },
            country = country,
            tokens = words.map { singular(it) }.sorted().joinToString(" ")
        )
    }

    /** "sports" is "sport", "movies" is "movie"; short words, numbers and "ss" endings stay. */
    private fun singular(w: String): String =
        if (w.length > 3 && w.endsWith("s") && !w.endsWith("ss") && w.none { it.isDigit() }) w.dropLast(1) else w

    /** A guide channel id ("TNT.Sports.1.uk"): its name and country. */
    fun cleanId(id: String): Cleaned {
        val suffix = COUNTRIES[id.substringAfterLast('.', "").lowercase(Locale.ROOT)]
        val stem = expandAbbreviations(if (suffix != null) id.substringBeforeLast('.') else id)
        val c = clean(stem.replace('.', ' '))
        return c.copy(country = suffix ?: c.country)
    }

    /**
     * Free guides shorten Sky's names in their ids ("SkySp.PL.HD", "SkySpMainEvHD"). Spelled out for matching only.
     */
    internal fun expandAbbreviations(stem: String): String {
        var t = stem
        t = Regex("""(?i)^SkySpMainEv""").replace(t, "Sky Sports Main Event ")
        t = Regex("""(?i)^SkySpBoxOff""").replace(t, "Sky Sports Box Office ")
        if (Regex("""(?i)^SkySp\.""").containsMatchIn(t)) {
            t = Regex("""(?i)^SkySp\.""").replace(t, "Sky Sports.")
            t = Regex("""(?i)\.PL(?=\.|$)""").replace(t, ".Premier League")
            t = Regex("""(?i)\.Fball(?=\.|$)""").replace(t, ".Football")
        }
        return t
    }

    /** The country of a guide file named like "epg_ripper_DE1.xml.gz". */
    fun countryOfGuide(url: String): String? =
        Regex("""_([A-Za-z]{2})\d*\.xml""").find(url)?.let { COUNTRIES[it.groupValues[1].lowercase(Locale.ROOT)] }

    /**
     * Whether a playlist channel and a guide channel are the same. Countries must agree when both
     * are known; a channel with no country only takes British (or unmarked) listings; "sport" and
     * "sports" only count as the same within one known country.
     */
    fun same(channel: Cleaned, guide: Cleaned): Boolean {
        if (channel.loose.length < 3 || channel.loose != guide.loose) return false
        val a = channel.country
        val b = guide.country
        if (a != null && b != null && a != b) return false
        if (a == null && b != null && b != "uk") return false
        return channel.key == guide.key || (a != null && a == b)
    }

    /**
     * Same channel with the words in another order or another plural ("Sky Sports Main Event" and
     * "Main Event Sky Sport"). Needs two or more words, and the same country rules as [same].
     * "+1" channels stay apart: the plus is a word of its own, so "ITV2 +1" never equals "ITV2".
     */
    fun sameWords(channel: Cleaned, guide: Cleaned): Boolean {
        if (channel.wordCount < 2 || channel.tokens != guide.tokens) return false
        val a = channel.country
        val b = guide.country
        if (a != null && b != null && a != b) return false
        if (a == null && b != null && b != "uk") return false
        return true
    }
}
