package de.ringbuch.store

import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/**
 * Lokaler Speicher für `window.claude.use('db' | 'assets')`.
 *
 * - Dokumente: JSON-Text unter `<root>/db/<pfad>.json`
 * - Bilder: `<root>/assets/<uuid>.<ext>`
 * - Schreiben ist atomar (temporäre Datei im selben Ordner, fsync, dann umbenennen).
 */
class LocalStore(private val root: File) {
    private val dbDir = File(root, "db")
    private val assetDir = File(root, "assets")

    // ---- Dokumente ----

    fun readDoc(path: String): String? {
        val f = docFile(path)
        return if (f.isFile) f.readText(Charsets.UTF_8) else null
    }

    fun writeDoc(path: String, json: String) {
        writeAtomic(docFile(path), json.toByteArray(Charsets.UTF_8))
    }

    fun deleteDoc(path: String) {
        docFile(path).delete()
    }

    /** Alle Dokumente einer Sammlung als (id, json), nach id sortiert. */
    fun listCollection(path: String): List<Pair<String, String>> {
        val dir = File(dbDir, segments(path).joinToString(File.separator))
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(DOC_EXT) } ?: return emptyList()
        return files.sortedBy { it.name }
            .map { it.name.removeSuffix(DOC_EXT) to it.readText(Charsets.UTF_8) }
    }

    // ---- Bilder ----

    /** Speichert Bytes, liefert die neue id (`<uuid>.<ext>`). */
    fun putAsset(bytes: ByteArray, ext: String): String {
        val safeExt = ext.lowercase().takeIf { it.matches(EXT) } ?: "bin"
        val id = "${UUID.randomUUID()}.$safeExt"
        writeAtomic(File(assetDir, id), bytes)
        return id
    }

    fun assetFile(id: String): File? {
        if (!id.matches(ASSET_ID)) return null
        return File(assetDir, id).takeIf { it.isFile }
    }

    fun deleteAsset(id: String) {
        if (id.matches(ASSET_ID)) File(assetDir, id).delete()
    }

    // ---- Sicherung ----

    /** Alle Dokumente als (Pfad ohne ".json", Inhalt), Pfad mit "/" getrennt. */
    fun allDocs(): List<Pair<String, String>> {
        if (!dbDir.isDirectory) return emptyList()
        return dbDir.walkTopDown().filter { it.isFile && it.name.endsWith(DOC_EXT) }
            .map { it.relativeTo(dbDir).invariantSeparatorsPath.removeSuffix(DOC_EXT) to it.readText(Charsets.UTF_8) }
            .sortedBy { it.first }.toList()
    }

    /** Alle Bilder als (id, Bytes). */
    fun allAssets(): List<Pair<String, ByteArray>> =
        (assetDir.listFiles { f -> f.isFile && f.name.matches(ASSET_ID) } ?: emptyArray())
            .sortedBy { it.name }.map { it.name to it.readBytes() }

    /** Ersetzt den gesamten Inhalt durch die Sicherung (erst schreiben, dann Übriges löschen). */
    fun replaceAll(docs: List<Pair<String, String>>, assets: List<Pair<String, ByteArray>>) {
        docs.forEach { (path, json) -> writeDoc(path, json) }
        assets.forEach { (id, bytes) -> require(id.matches(ASSET_ID)) { "Ungültige Bild-id" }; writeAtomic(File(assetDir, id), bytes) }
        val keepDocs = docs.map { it.first }.toSet()
        allDocs().forEach { (path, _) -> if (path !in keepDocs) deleteDoc(path) }
        val keepAssets = assets.map { it.first }.toSet()
        allAssets().forEach { (id, _) -> if (id !in keepAssets) deleteAsset(id) }
    }

    // ---- intern ----

    private fun docFile(path: String): File {
        val segs = segments(path)
        val parent = File(dbDir, segs.dropLast(1).joinToString(File.separator))
        return File(parent, segs.last() + DOC_EXT)
    }

    private fun segments(path: String): List<String> {
        val segs = path.split('/').filter { it.isNotEmpty() }
        require(segs.isNotEmpty()) { "Leerer Pfad" }
        segs.forEach { require(it.matches(SEGMENT) && it != "." && it != "..") { "Ungültiger Pfad: $path" } }
        return segs
    }

    private fun writeAtomic(target: File, bytes: ByteArray) {
        val dir = target.parentFile ?: error("Kein Zielordner")
        dir.mkdirs()
        val tmp = File.createTempFile(".tmp-", ".part", dir)
        try {
            FileOutputStream(tmp).use { out ->
                out.write(bytes)
                out.flush()
                out.fd.sync()
            }
            try {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } catch (e: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            tmp.delete()
        }
    }

    private companion object {
        const val DOC_EXT = ".json"
        val SEGMENT = Regex("[A-Za-z0-9_.\\-]+")
        val EXT = Regex("[a-z0-9]{1,5}")
        val ASSET_ID = Regex("[0-9a-f\\-]{36}\\.[a-z0-9]{1,5}")
    }
}
