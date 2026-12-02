package de.ringbuch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VersionCodeTest {
    @Test fun berechnetVersionCodeWieInDerSpezifikation() {
        assertEquals(10307, VersionCode.of("v1.3.7"))
        assertEquals(100, VersionCode.of("v0.1.0"))
        assertEquals(101, VersionCode.of("0.1.1"))
        assertEquals(20000, VersionCode.of("v2.0.0"))
        assertEquals(10000 + 99 * 100 + 99, VersionCode.of("v1.99.99"))
    }

    @Test fun neuereVersionHatImmerGroessereCode() {
        val tags = listOf("v0.1.0", "v0.1.1", "v0.2.0", "v1.0.0", "v1.0.1", "v1.10.0")
        val codes = tags.map { VersionCode.of(it)!! }
        assertEquals(codes.sorted(), codes)
        assertEquals(codes.size, codes.toSet().size)
    }

    @Test fun ungueltigeVersionenLiefernNull() {
        listOf("", "v1", "v1.2", "v1.2.3.4", "v1.x.3", "v1.100.0", "v1.0.100", "v-1.0.0").forEach {
            assertNull(it, VersionCode.of(it))
        }
    }

    @Test fun gradleBerechnungStimmtMitHilfsfunktionUeberein() {
        assertEquals(BuildConfig.VERSION_CODE, VersionCode.of(BuildConfig.VERSION_NAME))
    }
}
