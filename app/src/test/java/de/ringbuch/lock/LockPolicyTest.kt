package de.ringbuch.lock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LockPolicyTest {
    @Test fun sperrtErstNachMehrAlsEinerMinute() {
        assertFalse(LockPolicy.shouldLock(true, 59_999))
        assertFalse(LockPolicy.shouldLock(true, 60_000))
        assertTrue(LockPolicy.shouldLock(true, 60_001))
    }

    @Test fun sperrtNieOhneAktiveSperreOderOhneHintergrund() {
        assertFalse(LockPolicy.shouldLock(false, 10 * 60_000L))
        assertFalse(LockPolicy.shouldLock(true, null))
    }
}
