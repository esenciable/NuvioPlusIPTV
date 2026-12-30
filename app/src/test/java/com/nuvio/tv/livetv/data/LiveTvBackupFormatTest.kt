package com.nuvio.tv.livetv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTvBackupFormatTest {
    private val stores = mapOf(
        "live_tv" to listOf(
            BackupEntry("playlists", "s", """[{"name":"A","url":"http://x/y.m3u"}]"""),
            BackupEntry("show_logos", "b", true),
            BackupEntry("epg_offset_minutes", "i", -60),
            BackupEntry("last_run", "l", 1_790_000_000_000L),
            BackupEntry("scale", "f", 1.25f),
            BackupEntry("ratio", "d", 0.5),
            BackupEntry("favorites", "ss", setOf("a", "b", "c"))
        ),
        "live_tv_device" to listOf(BackupEntry("badge", "s", "HD"))
    )

    @Test
    fun everyKindOfSettingSurvivesAWriteAndRead() {
        val json = LiveTvBackupFormat.encode(stores, savedAt = 1L, app = "7.23")
        val back = LiveTvBackupFormat.decode(json)
        assertEquals(stores, back)
    }

    @Test
    fun somethingThatIsNotABackupIsRefused() {
        assertNull(LiveTvBackupFormat.decode("not json"))
        assertNull(LiveTvBackupFormat.decode("""{"format":"something-else","version":1,"stores":{}}"""))
        assertNull(LiveTvBackupFormat.decode("""{"format":"nuvio-fusion-backup","version":99,"stores":{}}"""))
    }

    @Test
    fun anUnknownKindIsSkippedNotFatal() {
        val raw = """{"format":"nuvio-fusion-backup","version":1,"stores":{"live_tv":[
            {"k":"a","t":"s","v":"x"},{"k":"b","t":"zz","v":"y"}]}}"""
        val back = LiveTvBackupFormat.decode(raw)!!
        assertEquals(listOf(BackupEntry("a", "s", "x")), back["live_tv"])
    }

    @Test
    fun onlyTheNewestFiveAreKept() {
        val names = (1..8).map { "fusion-backup-2026010$it-120000.json" }.shuffled()
        val gone = LiveTvBackupFormat.oldestToDelete(names, keep = 5)
        assertEquals(
            listOf("fusion-backup-20260101-120000.json", "fusion-backup-20260102-120000.json", "fusion-backup-20260103-120000.json"),
            gone
        )
        assertTrue(LiveTvBackupFormat.oldestToDelete(names.take(5), keep = 5).isEmpty())
    }
}
