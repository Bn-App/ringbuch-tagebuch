package de.ringbuch.drive

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.Base64

/** Sicherungsdatei (eine JSON-Datei): Dokumente als Text, Bilder als Base64. */
object BackupFormat {
    const val APP = "Ringbuch-Tagebuch"
    const val FORMAT = 2

    class Backup(val exported: String, val docs: List<Pair<String, String>>, val assets: List<Pair<String, ByteArray>>)

    fun build(exported: String, docs: List<Pair<String, String>>, assets: List<Pair<String, ByteArray>>): String =
        buildJsonObject {
            put("app", JsonPrimitive(APP))
            put("format", JsonPrimitive(FORMAT))
            put("exported", JsonPrimitive(exported))
            put("docs", buildJsonObject { docs.forEach { (k, v) -> put(k, JsonPrimitive(v)) } })
            put("assets", buildJsonObject { assets.forEach { (k, v) -> put(k, JsonPrimitive(Base64.getEncoder().encodeToString(v))) } })
        }.toString()

    /** Wirft [IllegalArgumentException], wenn das keine Sicherung dieser App ist. */
    fun parse(text: String): Backup {
        val o = try { Json.parseToJsonElement(text).jsonObject } catch (e: Exception) { throw IllegalArgumentException("Keine gültige Sicherung") }
        require(o["app"]?.jsonPrimitive?.content == APP && o["format"]?.jsonPrimitive?.content == FORMAT.toString()) { "Keine Sicherung vom Ringbuch-Tagebuch" }
        val docs = (o["docs"] as? JsonObject ?: JsonObject(emptyMap())).map { (k, v) -> k to v.jsonPrimitive.content }
        val assets = (o["assets"] as? JsonObject ?: JsonObject(emptyMap())).map { (k, v) -> k to Base64.getDecoder().decode(v.jsonPrimitive.content) }
        return Backup(o["exported"]?.jsonPrimitive?.content ?: "", docs, assets)
    }
}
