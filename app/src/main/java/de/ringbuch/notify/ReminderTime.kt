package de.ringbuch.notify

import java.time.Instant
import java.time.ZoneId

/** Berechnet den nächsten Zeitpunkt der täglichen Erinnerung (docs/SPEC.md 5). */
object ReminderTime {
    /** Nächstes `hour:minute` in [zone], das echt nach [nowMillis] liegt (Epoch-Millisekunden). */
    fun next(nowMillis: Long, zone: ZoneId, hour: Int, minute: Int): Long {
        val now = Instant.ofEpochMilli(nowMillis).atZone(zone)
        var at = now.toLocalDate().atTime(hour, minute).atZone(zone)
        if (!at.toInstant().isAfter(now.toInstant())) {
            at = now.toLocalDate().plusDays(1).atTime(hour, minute).atZone(zone)
        }
        return at.toInstant().toEpochMilli()
    }
}
