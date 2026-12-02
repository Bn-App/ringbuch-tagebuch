package de.ringbuch

/** Versionslogik: `v1.3.7` -> 1*10000 + 3*100 + 7 = 10307 (siehe docs/SPEC.md 8.4). */
object VersionCode {
    /** Zerlegt `vX.Y.Z` oder `X.Y.Z` in drei Zahlen, sonst `null`. */
    fun parse(version: String): Triple<Int, Int, Int>? {
        val parts = version.trim().removePrefix("v").split(".")
        if (parts.size != 3) return null
        val n = parts.map { p -> p.toIntOrNull()?.takeIf { it >= 0 } ?: return null }
        if (n[1] > 99 || n[2] > 99) return null
        return Triple(n[0], n[1], n[2])
    }

    /** Liefert den versionCode oder `null` bei ungültiger Version (Minor/Patch müssen 0..99 sein). */
    fun of(version: String): Int? = parse(version)?.let { (a, b, c) -> a * 10000 + b * 100 + c }
}
