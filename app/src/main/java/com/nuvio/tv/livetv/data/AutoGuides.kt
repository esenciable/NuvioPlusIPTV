package com.nuvio.tv.livetv.data

/**
 * Free per-country TV guides from epgshare01 (a community project, not run by this app), chosen
 * from the countries named in your own channels. Guides you add and your playlists' guides always
 * come first; these only fill the gaps.
 */
internal object AutoGuides {

    private const val BASE = "https://epgshare01.online/epgshare01/epg_ripper_"

    /** Country (as [ChannelNameCleaner] reads it) to that country's file on the server. */
    private val FILES = mapOf(
        "uk" to "UK1", "ie" to "IE1", "us" to "US2", "ca" to "CA2", "de" to "DE1", "at" to "AT1",
        "ch" to "CH1", "it" to "IT1", "fr" to "FR1", "es" to "ES1", "nl" to "NL1", "be" to "BE2",
        "pt" to "PT1", "pl" to "PL1", "se" to "SE1", "no" to "NO1", "dk" to "DK1", "fi" to "FI1",
        "au" to "AU1", "nz" to "NZ1", "za" to "ZA1", "ng" to "NG1", "tr" to "TR3", "gr" to "GR1",
        "ro" to "RO1"
    )

    /** A country with only a stray channel or two isn't worth a download. */
    private const val MIN_CHANNELS = 3

    /** Keeps a low-memory TV stick from reading dozens of guides. */
    private const val MAX_COUNTRIES = 12

    /**
     * The countries to fetch, given how many channels name each. The UK is always one: channels
     * that name no country are matched against British listings only.
     */
    fun countries(counts: Map<String, Int>): List<String> {
        val others = counts.entries
            .filter { it.key != "uk" && it.key in FILES && it.value >= MIN_CHANNELS }
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .take(MAX_COUNTRIES - 1)
            .map { it.key }
        // A fixed order, so the stored guide isn't re-matched just because a count moved.
        return listOf("uk") + others.sorted()
    }

    fun fileName(country: String): String? = FILES[country]

    fun url(country: String): String? = FILES[country]?.let { "$BASE$it.xml.gz" }
}
