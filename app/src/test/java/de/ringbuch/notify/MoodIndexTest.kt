package de.ringbuch.notify

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MoodIndexTest {
    private val day = "2026-12-02"

    @Test fun stimmungImIndex() {
        assertTrue(MoodIndex.hasMood("""{"map":{"2026-12-02":"top"}}""", null, day))
    }

    @Test fun andererTagImIndexZaehltNicht() {
        assertFalse(MoodIndex.hasMood("""{"map":{"2026-12-01":"top"}}""", null, day))
    }

    @Test fun rueckfallAufTagesdokument() {
        assertTrue(MoodIndex.hasMood(null, """{"mood":"super","texts":[]}""", day))
        assertFalse(MoodIndex.hasMood(null, """{"mood":null}""", day))
    }

    @Test fun fehlendeOderKaputteDokumenteSindKeineStimmung() {
        assertFalse(MoodIndex.hasMood(null, null, day))
        assertFalse(MoodIndex.hasMood("kaputt", "{{", day))
        assertFalse(MoodIndex.hasMood("""{"map":{"2026-12-02":null}}""", null, day))
    }
}
