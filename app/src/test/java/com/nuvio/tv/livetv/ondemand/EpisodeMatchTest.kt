package com.nuvio.tv.livetv.ondemand

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EpisodeMatchTest {
    private fun ep(season: Int, episode: Int, title: String) =
        VodEpisode(season, episode, "$season-$episode-$title".hashCode().toString(), "mkv", title, null, null, "http://x/$season/$episode")

    private val show = "Tulsa King"

    @Test fun fileNameNumberBeatsAWrongProviderNumber() {
        // The provider calls it episode 4, the file name says S01E05.
        val list = listOf(ep(1, 4, "Tulsa King - S01E05 - Mr Bojangles"), ep(1, 5, "Tulsa King - S01E06 - Cowboys"))
        assertEquals("Tulsa King - S01E05 - Mr Bojangles", EpisodeMatch.pick(list, 1, 5, null, show)?.title)
    }

    @Test fun episodeNameBeatsNumbers() {
        val list = listOf(ep(1, 1, "Tulsa King - S01E01 - Go West, Old Man"), ep(1, 2, "Tulsa King - S01E02 - Manifest Destiny"))
        // Nuvio's numbering says S01E01 for the second one (a different order).
        assertEquals("Tulsa King - S01E02 - Manifest Destiny", EpisodeMatch.pick(list, 1, 1, "Manifest Destiny", show)?.title)
    }

    @Test fun sameNameInTwoPlacesIsNeverGuessed() {
        val list = listOf(ep(1, 1, "Pilot"), ep(2, 1, "Pilot"))
        assertNull(EpisodeMatch.pick(list, 3, 9, "Pilot", show))
    }

    @Test fun sameNameInTwoPlacesIsSettledByTheNumber() {
        val list = listOf(ep(1, 1, "Pilot"), ep(2, 1, "Pilot"))
        assertEquals(2, EpisodeMatch.pick(list, 2, 1, "Pilot", show)?.season)
    }

    @Test fun placeholderNamesAreIgnored() {
        assertFalse(EpisodeMatch.distinctive(EpisodeMatch.titleKey("Episode 5", show)))
        assertFalse(EpisodeMatch.distinctive(EpisodeMatch.titleKey("TBA", show)))
        assertTrue(EpisodeMatch.distinctive(EpisodeMatch.titleKey("Manifest Destiny", show)))
    }

    @Test fun providerNumbersStillWorkWhenNothingElseDoes() {
        val list = listOf(ep(1, 1, "Episode 1"), ep(1, 2, "Episode 2"))
        assertEquals(2, EpisodeMatch.pick(list, 1, 2, null, show)?.episode)
    }

    @Test fun singleSeasonShowMatchesByEpisodeNumber() {
        val list = listOf(ep(1, 140, "Show 2024-05-01"), ep(1, 141, "Show 2024-05-02"))
        assertEquals(141, EpisodeMatch.pick(list, 4, 141, null, show)?.episode)
    }

    @Test fun nothingFitsGivesNull() {
        val list = listOf(ep(1, 1, "A"), ep(2, 1, "B"))
        assertNull(EpisodeMatch.pick(list, 3, 7, null, show))
    }

    @Test fun multiEpisodeFilesAreNotUsedAsOne() {
        assertNull(EpisodeMatch.fileCoordinates("Show S01E05-E06 Two Parter"))
        assertEquals(1 to 5, EpisodeMatch.fileCoordinates("Show S01E05 Name"))
    }

    @Test fun seriesPrefixIsRemovedFromNames() {
        assertEquals(EpisodeMatch.titleKey("Manifest Destiny", show), EpisodeMatch.titleKey("Tulsa King - Manifest Destiny", show))
    }

    @Test fun rankingPutsHigherResolutionFirst() {
        fun s(label: String, tech: VodTech?) = OnDemandRepository.OnDemandSource(label, "u", emptyMap(), title = label, tech = tech)
        val sd = s("SD copy", null)
        val fhd = s("Show FHD", null)
        val uhd = s("Show 4K HEVC", null)
        assertEquals(listOf("Show 4K HEVC", "Show FHD", "SD copy"), SourceRanking.sort(listOf(sd, fhd, uhd)).map { it.label })
    }

    @Test fun rankingIsStableForTies() {
        fun s(label: String) = OnDemandRepository.OnDemandSource(label, "u", emptyMap(), title = label)
        assertEquals(listOf("a", "b", "c"), SourceRanking.sort(listOf(s("a"), s("b"), s("c"))).map { it.label })
    }
}
