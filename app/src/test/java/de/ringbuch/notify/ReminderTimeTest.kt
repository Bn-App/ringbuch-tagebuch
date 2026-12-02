package de.ringbuch.notify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

class ReminderTimeTest {
    private val berlin = ZoneId.of("Europe/Berlin")
    private fun ms(y: Int, mo: Int, d: Int, h: Int, mi: Int, zone: ZoneId = berlin) =
        ZonedDateTime.of(LocalDateTime.of(y, mo, d, h, mi), zone).toInstant().toEpochMilli()

    @Test fun nochHeuteWennDieZeitNochNichtErreichtIst() {
        assertEquals(ms(2026, 12, 2, 20, 0), ReminderTime.next(ms(2026, 12, 2, 18, 30), berlin, 20, 0))
    }

    @Test fun morgenWennDieZeitSchonVorbeiIst() {
        assertEquals(ms(2026, 12, 3, 20, 0), ReminderTime.next(ms(2026, 12, 2, 21, 0), berlin, 20, 0))
    }

    @Test fun genauZurZeitPlantDenNaechstenTag() {
        assertEquals(ms(2026, 12, 3, 20, 0), ReminderTime.next(ms(2026, 12, 2, 20, 0), berlin, 20, 0))
    }

    @Test fun ueberMonatsUndJahresgrenze() {
        assertEquals(ms(2027, 1, 1, 8, 15), ReminderTime.next(ms(2026, 12, 31, 9, 0), berlin, 8, 15))
    }

    @Test fun zeitzoneWirdBeruecksichtigt() {
        val tokyo = ZoneId.of("Asia/Tokyo")
        assertEquals(ms(2026, 12, 2, 20, 0, tokyo), ReminderTime.next(ms(2026, 12, 2, 12, 0, tokyo), tokyo, 20, 0))
    }

    @Test fun sommerzeitUmstellungLiefertImmerEineZukuenftigeZeit() {
        val now = ms(2026, 3, 28, 23, 0) // Nacht vor der Umstellung auf Sommerzeit
        val next = ReminderTime.next(now, berlin, 2, 30) // 02:30 gibt es am 29.03. nicht
        assertTrue(next > now)
        assertTrue(next - now < 26 * 3_600_000L)
    }
}
