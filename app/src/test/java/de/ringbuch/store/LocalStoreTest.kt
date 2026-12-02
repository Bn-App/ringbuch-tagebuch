package de.ringbuch.store

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LocalStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var root: File
    private lateinit var store: LocalStore

    @Before fun setUp() {
        root = tmp.newFolder("files")
        store = LocalStore(root)
    }

    @Test fun lesenOhneDokumentLiefertNull() {
        assertNull(store.readDoc("data/users/local/settings"))
    }

    @Test fun schreibenUndLesen() {
        store.writeDoc("data/users/local/settings", """{"a":1,"t":"Grüße ä"}""")
        assertEquals("""{"a":1,"t":"Grüße ä"}""", store.readDoc("data/users/local/settings"))
        assertTrue(File(root, "db/data/users/local/settings.json").isFile)
    }

    @Test fun ueberschreibenErsetztInhaltUndHinterlaesstKeineTempDateien() {
        store.writeDoc("a/b", "alt")
        store.writeDoc("a/b", "neu")
        assertEquals("neu", store.readDoc("a/b"))
        assertEquals(listOf("b.json"), File(root, "db/a").list()!!.toList())
    }

    @Test fun sammlungAuflisten() {
        val base = "data/users/local/journal/days"
        store.writeDoc("$base/2026-01-02", """{"d":2}""")
        store.writeDoc("$base/2026-01-01", """{"d":1}""")
        store.writeDoc("data/users/local/journal", """{"meta":true}""") // Dokument gleichen Namens stört nicht
        val list = store.listCollection(base)
        assertEquals(listOf("2026-01-01" to """{"d":1}""", "2026-01-02" to """{"d":2}"""), list)
        assertEquals(emptyList<Pair<String, String>>(), store.listCollection("gibt/es/nicht"))
    }

    @Test fun loeschen() {
        store.writeDoc("x/y", "1")
        store.deleteDoc("x/y")
        assertNull(store.readDoc("x/y"))
        store.deleteDoc("x/y") // zweites Löschen ist harmlos
    }

    @Test fun ungueltigePfadeWerdenAbgelehnt() {
        listOf("", "/", "../x", "a/../b", "a/./b", "a b", "a\\b").forEach { p ->
            try { store.writeDoc(p, "x"); fail("sollte scheitern: '$p'") } catch (_: IllegalArgumentException) {}
        }
        assertFalse(File(root.parentFile, "x.json").exists())
    }

    @Test fun bilderSpeichernLesenLoeschen() {
        val bytes = byteArrayOf(1, 2, 3, 4)
        val id = store.putAsset(bytes, "PNG")
        assertTrue(id.endsWith(".png"))
        assertArrayEquals(bytes, store.assetFile(id)!!.readBytes())
        store.deleteAsset(id)
        assertNull(store.assetFile(id))
    }

    @Test fun unbekannteEndungWirdBin() {
        assertTrue(store.putAsset(byteArrayOf(0), "../../x").endsWith(".bin"))
    }

    @Test fun assetIdMitPfadtrickerWirdNichtAusgeliefert() {
        store.putAsset(byteArrayOf(1), "png")
        assertNull(store.assetFile("../db/x.json"))
        assertNull(store.assetFile("nicht-existent.png"))
        assertNotNull(store.assetFile(store.putAsset(byteArrayOf(2), "jpg")))
    }

    private fun assertTrue(b: Boolean) = org.junit.Assert.assertTrue(b)
    private fun fail(m: String) = org.junit.Assert.fail(m)

    @Test fun sicherungAllesErsetzen() {
        store.writeDoc("a/b/c", "1"); store.writeDoc("alt", "2")
        val oldAsset = store.putAsset(byteArrayOf(9), "png")
        val keepId = "0a0a0a0a-0a0a-0a0a-0a0a-0a0a0a0a0a0a.png"
        store.replaceAll(listOf("a/b/c" to "neu", "x" to "3"), listOf(keepId to byteArrayOf(1, 2)))
        assertEquals(listOf("a/b/c" to "neu", "x" to "3"), store.allDocs())
        assertEquals(listOf(keepId), store.allAssets().map { it.first })
        assertNull(store.assetFile(oldAsset))
        assertArrayEquals(byteArrayOf(1, 2), store.allAssets()[0].second)
    }
}
