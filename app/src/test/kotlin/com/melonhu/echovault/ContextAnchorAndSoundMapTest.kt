package com.melonhu.echovault

import com.melonhu.echovault.audio.*
import com.melonhu.echovault.storage.soundMapWhere
import java.time.LocalDateTime
import org.junit.Assert.*
import org.junit.Test

class ContextAnchorAndSoundMapTest {
    @Test fun privacy() {
        val salt = ByteArray(32)
        assertNull(placeKey(salt, "w", "\"<unknown ssid>\""))
        val wifi = placeKey(salt, "w", "\"test place\"")
        assertEquals(wifi, placeKey(salt, "w", " test place "))
        assertNotEquals(wifi, placeKey(ByteArray(32) { 1 }, "w", "test place"))
        val cell = cellArea("001", "02", 20, 256)
        assertEquals(cell, cellArea("001", "02", 20, 511))
        assertNull(cellArea("001", "02", Int.MAX_VALUE, 42))
        assertFalse(placeKey(salt, "c", cell)!!.contains(cell!!))
        assertEquals("CaptureContext(redacted)", CaptureContext("pkg", "bt", wifi, cell).toString())
        for (i in 0..15) assertEquals(i == 15, maySample(i and 1 > 0, i and 2 > 0, i and 4 > 0, i and 8 > 0))
    }

    @Test fun scheduleAndPriority() {
        val slot = WeeklyClass.parse("1 08:00-09:30")
        val start = LocalDateTime.parse("2026-12-14T08:00")
        assertTrue(slot.active(start))
        assertFalse(slot.active(start.plusMinutes(90)))
        assertFalse(slot.active(start.plusDays(1)))
        assertTrue(runCatching { WeeklyClass.parse("1 08:60-11:00") }.isFailure)
        fun scene(zone: Boolean, scheduled: Boolean, night: Boolean, economy: Boolean = true) =
            SceneAutomationEngine.resolve(SceneRules(automatic = true, economy = economy),
                null, null, false, night, night, 23, zone, scheduled)
        assertTrue(scene(true, true, true).muted)
        assertEquals(32000, scene(false, true, true).bitrate)
        assertTrue(scene(false, false, true).sleep)
        assertEquals(16000, scene(false, false, false).bitrate)
        assertEquals(24000, scene(false, false, false, false).bitrate)

        // Disconnected Wi-Fi must NOT mute outdoor recording even when privateWifi is set.
        val priv = SceneRules(privateWifi = ByteArray(32) { 7 })
        assertFalse(SceneAutomationEngine.resolve(priv, null, null, false, false, false, 12, wifiConnected = false).muted)
        // Connected Wi-Fi with unreadable SSID must fail closed (muted).
        assertTrue(SceneAutomationEngine.resolve(priv, null, null, false, false, false, 12, wifiConnected = true).muted)
        assertTrue(SceneAutomationEngine.resolve(priv, ByteArray(32) { 7 }, null, false, false, false, 12, wifiConnected = true).muted)
    }

    @Test fun halfOpenRange() {
        for (wifi in listOf(false, true)) {
            val predicate = soundMapWhere(wifi)
                .replaceFirst("?", "'target'").replaceFirst("?", "10").replaceFirst("?", "20")
            val sql = """
                CREATE TABLE a(cell_id TEXT,wifi_ssid TEXT,start_epoch_ms INTEGER,flags INTEGER);
                INSERT INTO a VALUES('target','other',10,0),('other','target',11,0),
                  ('target','target',9,0),('target','target',20,0),('target','target',18,4);
                SELECT start_epoch_ms FROM a WHERE $predicate;
            """.trimIndent()
            val proc = ProcessBuilder("python3", "-c",
                "import sqlite3,sys; db=sqlite3.connect(':memory:'); a,b=sys.argv[1].split('SELECT'); " +
                    "db.executescript(a); print(db.execute('SELECT'+b).fetchall())", sql).start()
            assertEquals(if (wifi) "[(11,)]" else "[(10,)]", proc.inputStream.bufferedReader().readText().trim())
            assertEquals(0, proc.waitFor())
        }
    }

    @Test fun soundMapDiskCacheSelectsOldestTilesAbove20MbCap() {
        val entries = listOf(
            "newest.png" to (8L * 1024 * 1024 to 3000L),
            "oldest.png" to (9L * 1024 * 1024 to 1000L),
            "middle.png" to (8L * 1024 * 1024 to 2000L)
        )
        // Total = 25 MB, cap = 20 MB -> evict oldest (9 MB), leaving 16 MB <= 20 MB.
        val victims = com.melonhu.echovault.ui.SlippyTileCache.selectLruEvictions(
            entries = entries,
            maxBytes = 20L * 1024 * 1024
        )
        assertEquals(listOf("oldest.png"), victims)

        // Under cap produces zero evictions.
        assertTrue(
            com.melonhu.echovault.ui.SlippyTileCache.selectLruEvictions(
                entries = entries.take(2),
                maxBytes = 20L * 1024 * 1024
            ).isEmpty()
        )
    }
}
