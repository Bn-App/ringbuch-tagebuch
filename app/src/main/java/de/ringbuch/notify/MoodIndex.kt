package de.ringbuch.notify

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** Liest aus den gespeicherten Dokumenten, ob für einen Tag schon eine Stimmung eingetragen ist. */
object MoodIndex {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * [indexJson] = Dokument `moods` (`{"map": {"2026-12-02": "top"}}`),
     * [dayJson] = Tagesdokument (`{"mood": "top", ...}`) als Rückfall, solange der Index noch fehlt.
     */
    fun hasMood(indexJson: String?, dayJson: String?, day: String): Boolean {
        val fromIndex = parse(indexJson)?.get("map")?.let { runCatching { it.jsonObject[day] }.getOrNull() }
        if (fromIndex != null && fromIndex !is JsonNull) return true
        val fromDay = parse(dayJson)?.get("mood")
        return fromDay != null && fromDay !is JsonNull
    }

    private fun parse(text: String?): JsonObject? =
        text?.let { runCatching { json.parseToJsonElement(it).jsonObject }.getOrNull() }
}
