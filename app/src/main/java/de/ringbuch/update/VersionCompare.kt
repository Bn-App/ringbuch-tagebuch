package de.ringbuch.update

/** Reine Hilfsfunktionen für den Update-Knopf (ohne Android, gut testbar). */
object VersionCompare {
    /** "1.10.0" ist neuer als "1.9.3". Ein führendes "v" wird ignoriert. */
    fun isNewer(remote: String, local: String): Boolean {
        val r = parts(remote)
        val l = parts(local)
        for (i in 0 until maxOf(r.size, l.size)) {
            val d = r.getOrElse(i) { 0 } - l.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        return false
    }

    private fun parts(v: String) = v.trim().removePrefix("v").split(".").map { it.toIntOrNull() ?: 0 }

    /**
     * Macht aus den automatisch erzeugten GitHub-Release-Notizen eine kurze Liste:
     * "* Fix: Sticker … by @name in https://…/pull/2" wird zu "• Fix: Sticker …".
     */
    fun cleanNotes(body: String, maxLines: Int = 8): String =
        body.lines()
            .map { it.trim() }
            .filter { it.startsWith("* ") || it.startsWith("- ") }
            .map { line ->
                line.drop(2)
                    .replace(Regex("\\s+by @\\S+ in \\S+$"), "")
                    .replace(Regex("\\s+in https?://\\S+$"), "")
                    .trim()
            }
            .filter { it.isNotEmpty() }
            .take(maxLines)
            .joinToString("\n") { "• $it" }
}
