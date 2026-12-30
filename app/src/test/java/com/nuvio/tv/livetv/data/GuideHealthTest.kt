package com.nuvio.tv.livetv.data

import com.nuvio.tv.livetv.model.GuideHealth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GuideHealthTest {
    private val sample = GuideHealth(
        at = 1_700_000_000_000L, total = 5512, covered = 807,
        guides = listOf(
            GuideHealth.GuideLine("UK guide", yours = false, channels = 560, withListings = 560, used = 40),
            GuideHealth.GuideLine("Provider", yours = true, channels = 9000, withListings = 0, used = 0)
        ),
        groups = listOf(GuideHealth.GroupLine("UK| SPORTS", 120, 4)),
        missingSports = listOf("UK| LFC FHD", "PPV EVENT x71")
    )

    @Test fun savesAndLoadsBack() {
        val back = GuideHealth.fromJson(sample.toJson())
        assertEquals(sample, back)
    }

    @Test fun percentIsWholeNumber() {
        assertEquals(14, sample.percent)
        assertEquals(0, sample.copy(total = 0, covered = 0).percent)
    }

    @Test fun garbageIsIgnored() {
        assertNull(GuideHealth.fromJson("not json"))
    }
}
