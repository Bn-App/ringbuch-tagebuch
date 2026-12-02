package de.ringbuch.fold

/** Faltkante als JSON für `window.Ringbuch.onFold(info)` (docs/SPEC.md 7), Maße in CSS-Pixeln. */
object FoldJson {
    /** Kein Knick (Außendisplay, normales Telefon): `null`. */
    fun of(flat: Boolean, vertical: Boolean, left: Int, top: Int, width: Int, height: Int, density: Float): String {
        fun css(px: Int) = Math.round(px / density * 100.0) / 100.0
        return "{\"state\":\"${if (flat) "flat" else "half"}\",\"orientation\":\"${if (vertical) "vertical" else "horizontal"}\"," +
            "\"x\":${css(left)},\"y\":${css(top)},\"width\":${css(width)},\"height\":${css(height)}}"
    }

    const val NONE = "null"
}
