package de.ringbuch.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionCompareTest {
    @Test fun zahlFuerZahlVergleichen() {
        assertTrue(VersionCompare.isNewer("1.10.0", "1.9.3"))
        assertTrue(VersionCompare.isNewer("0.1.2", "0.1.1"))
        assertTrue(VersionCompare.isNewer("v2.0.0", "1.99.99"))
        assertTrue(VersionCompare.isNewer("1.0.1", "1.0"))
    }

    @Test fun gleicheOderAeltereVersionIstNichtNeuer() {
        assertFalse(VersionCompare.isNewer("0.1.1", "0.1.1"))
        assertFalse(VersionCompare.isNewer("v0.1.1", "0.1.1"))
        assertFalse(VersionCompare.isNewer("0.1.0", "0.1.1"))
        assertFalse(VersionCompare.isNewer("1.9.3", "1.10.0"))
    }

    @Test fun unleserlicheVersionIstNichtNeuer() {
        assertFalse(VersionCompare.isNewer("abc", "0.1.1"))
    }

    @Test fun releaseNotizenWerdenAufgeraeumt() {
        val body = """
            ## What's Changed
            * Fix: Sticker bleiben in der Einzelseite an ihrer Stelle by @Bn-App in https://github.com/Bn-App/ringbuch-tagebuch/pull/2
            * CI: Lint und Unit-Tests by @Bn-App in https://github.com/Bn-App/ringbuch-tagebuch/pull/3

            **Full Changelog**: https://github.com/Bn-App/ringbuch-tagebuch/compare/v0.1.0...v0.1.1
        """.trimIndent()
        assertEquals(
            "• Fix: Sticker bleiben in der Einzelseite an ihrer Stelle\n• CI: Lint und Unit-Tests",
            VersionCompare.cleanNotes(body),
        )
    }

    @Test fun notizenBegrenzen() {
        val body = (1..20).joinToString("\n") { "* Punkt $it" }
        assertEquals(3, VersionCompare.cleanNotes(body, 3).lines().size)
        assertEquals("", VersionCompare.cleanNotes(""))
    }
}
