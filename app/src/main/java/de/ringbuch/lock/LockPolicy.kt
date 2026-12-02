package de.ringbuch.lock

/** Wann die App nach der Rückkehr aus dem Hintergrund wieder sperrt (docs/SPEC.md 4). */
object LockPolicy {
    const val GRACE_MS = 60_000L

    /** [awayMs] = Zeit im Hintergrund, `null` wenn die App nicht im Hintergrund war. */
    fun shouldLock(enabled: Boolean, awayMs: Long?): Boolean = enabled && awayMs != null && awayMs > GRACE_MS
}
