package com.nuvio.tv.livetv.ui

import com.nuvio.tv.livetv.model.ChannelGroup
import org.junit.Assert.assertEquals
import org.junit.Test

class GuideChipsTest {
    private fun g(id: String, title: String, count: Int, special: Boolean = false, locked: Boolean = false) =
        ChannelGroup(id, title, count, special = special, locked = locked)

    @Test fun findsKindsByNameAndTakesTheBiggest() {
        val chips = guideChips(listOf(
            g(ChannelGroup.ALL, "All channels", 900, special = true),
            g(ChannelGroup.FAVORITES, "Favorites", 5, special = true),
            g("a", "UK | Sports HD", 40), g("b", "Sports Extra", 90), g("c", "Movies", 60), g("d", "UK News", 12)
        ))
        assertEquals(listOf("All", "Favorites", "Sports", "Movies", "News"), chips.map { it.label })
        assertEquals("b", chips.first { it.label == "Sports" }.groupId)
    }

    @Test fun leavesOutKindsWithNoGroupAndLockedGroups() {
        val chips = guideChips(listOf(g("a", "Adult Movies", 30, locked = true), g("b", "Documentaries", 20)))
        assertEquals(listOf("All"), chips.map { it.label })
    }
}
