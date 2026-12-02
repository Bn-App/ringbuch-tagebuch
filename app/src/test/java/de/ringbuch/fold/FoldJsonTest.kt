package de.ringbuch.fold

import org.junit.Assert.assertEquals
import org.junit.Test

class FoldJsonTest {
    @Test fun rechnetPixelInCssPixelUm() {
        // Fold 5 innen: Knick senkrecht in der Mitte, Dichte 2,625
        assertEquals(
            "{\"state\":\"flat\",\"orientation\":\"vertical\",\"x\":414.86,\"y\":0.0,\"width\":0.0,\"height\":690.29}",
            FoldJson.of(true, true, 1089, 0, 0, 1812, 2.625f),
        )
    }

    @Test fun halbOffenWaagerecht() {
        assertEquals(
            "{\"state\":\"half\",\"orientation\":\"horizontal\",\"x\":0.0,\"y\":400.0,\"width\":800.0,\"height\":0.0}",
            FoldJson.of(false, false, 0, 800, 1600, 0, 2.0f),
        )
    }

    @Test fun keinKnickIstNull() {
        assertEquals("null", FoldJson.NONE)
    }
}
