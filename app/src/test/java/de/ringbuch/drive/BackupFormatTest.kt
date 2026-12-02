package de.ringbuch.drive

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class BackupFormatTest {
    @Test fun hinUndZurueck() {
        val docs = listOf("data/users/local/journal/days/2026-01-02" to """{"t":"Grüße \"ä\"\n"}""", "data/users/local/settings" to "{}")
        val assets = listOf("0a0a0a0a-0a0a-0a0a-0a0a-0a0a0a0a0a0a.png" to byteArrayOf(0, 1, 2, -1, 127))
        val b = BackupFormat.parse(BackupFormat.build("2026-01-02T03:04:05Z", docs, assets))
        assertEquals("2026-01-02T03:04:05Z", b.exported)
        assertEquals(docs.toSet(), b.docs.toSet())
        assertEquals(1, b.assets.size)
        assertEquals(assets[0].first, b.assets[0].first)
        assertArrayEquals(assets[0].second, b.assets[0].second)
    }

    @Test fun leereSicherungIstGueltig() {
        val b = BackupFormat.parse(BackupFormat.build("x", emptyList(), emptyList()))
        assertEquals(0, b.docs.size + b.assets.size)
    }

    @Test fun fremdeDateiWirdAbgelehnt() {
        assertThrows(IllegalArgumentException::class.java) { BackupFormat.parse("""{"app":"Anderes","format":2}""") }
        assertThrows(IllegalArgumentException::class.java) { BackupFormat.parse("kein json") }
    }
}
