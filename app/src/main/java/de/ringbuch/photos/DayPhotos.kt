package de.ringbuch.photos

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.location.Geocoder
import android.location.Location
import android.media.ExifInterface
import android.net.Uri
import android.provider.MediaStore
import android.util.Size
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/**
 * Fotos des Tages aus der Galerie (MediaStore), nur lesen. Vorschaubilder und große Ansicht werden auf dem Gerät
 * erzeugt; Orte kommen aus den GPS-Angaben der Fotos (Ortsname über den Android-Geocoder).
 */
class DayPhotos(private val ctx: Context) {
    private val zone get() = ZoneId.systemDefault()
    private val images: Uri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI

    private fun range(from: LocalDate, to: LocalDate): Pair<Long, Long> =
        from.atStartOfDay(zone).toInstant().toEpochMilli() to to.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()

    private fun query(from: LocalDate, to: LocalDate, each: (id: Long, taken: Long) -> Unit) {
        val (a, b) = range(from, to)
        ctx.contentResolver.query(
            images,
            arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DATE_TAKEN),
            "${MediaStore.Images.Media.DATE_TAKEN} >= ? AND ${MediaStore.Images.Media.DATE_TAKEN} < ?",
            arrayOf(a.toString(), b.toString()),
            "${MediaStore.Images.Media.DATE_TAKEN} ASC",
        )?.use { c ->
            val iId = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val iT = c.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_TAKEN)
            while (c.moveToNext()) each(c.getLong(iId), c.getLong(iT))
        }
    }

    private fun dayOf(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().toString()

    /** {"JJJJ-MM-TT": Anzahl} */
    fun counts(from: LocalDate, to: LocalDate): JSONObject {
        val out = JSONObject()
        query(from, to) { _, t -> val d = dayOf(t); out.put(d, out.optInt(d) + 1) }
        return out
    }

    /** [{id, t}] eines Tages, älteste zuerst, höchstens [max]. */
    fun list(day: LocalDate, max: Int = 120): JSONArray {
        val out = JSONArray()
        query(day, day) { id, t -> if (out.length() < max) out.put(JSONObject().put("id", id).put("t", t)) }
        return out
    }

    private fun uri(id: Long) = ContentUris.withAppendedId(images, id)

    fun thumb(id: Long, px: Int = 360): ByteArray? = runCatching {
        jpeg(ctx.contentResolver.loadThumbnail(uri(id), Size(px, px), null), 85)
    }.getOrNull()

    /** Große Ansicht, längste Seite höchstens [maxPx]. */
    fun full(id: Long, maxPx: Int = 1800): ByteArray? = runCatching {
        val bmp = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri(id))) { dec, info, _ ->
            val w = info.size.width; val h = info.size.height
            val f = maxPx.toFloat() / maxOf(w, h)
            if (f < 1f) dec.setTargetSize((w * f).toInt().coerceAtLeast(1), (h * f).toInt().coerceAtLeast(1))
            dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        jpeg(bmp, 90)
    }.getOrNull()

    private fun jpeg(b: Bitmap, q: Int): ByteArray =
        ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, q, it) }.toByteArray()

    /** Orte des Tages aus den GPS-Angaben der Fotos; nahe beieinander (300 m) zählt als ein Ort. */
    fun places(day: LocalDate): JSONArray {
        val pts = mutableListOf<DoubleArray>()
        query(day, day) { id, _ ->
            if (pts.size >= 8) return@query
            val ll: DoubleArray = runCatching {
                ctx.contentResolver.openInputStream(MediaStore.setRequireOriginal(uri(id)))?.use { input ->
                    val f = FloatArray(2)
                    if (ExifInterface(input).getLatLong(f)) doubleArrayOf(f[0].toDouble(), f[1].toDouble()) else null
                }
            }.getOrNull() ?: return@query
            if (ll[0] == 0.0 && ll[1] == 0.0) return@query
            val near = pts.any { p -> FloatArray(1).also { Location.distanceBetween(p[0], p[1], ll[0], ll[1], it) }[0] < 300f }
            if (!near) pts += ll
        }
        val out = JSONArray()
        if (pts.isEmpty() || !Geocoder.isPresent()) return out
        val geo = Geocoder(ctx, Locale.GERMANY)
        val seen = mutableSetOf<String>()
        pts.forEach { p ->
            @Suppress("DEPRECATION")
            val a = runCatching { geo.getFromLocation(p[0], p[1], 1)?.firstOrNull() }.getOrNull() ?: return@forEach
            val poi = a.featureName?.takeIf { it.isNotBlank() && !it.any(Char::isDigit) && it != a.thoroughfare && it != a.locality }
            val spot = poi ?: a.subLocality ?: a.thoroughfare
            val name = listOfNotNull(spot, a.locality).distinct().joinToString(", ")
            if (name.isNotBlank() && seen.add(name)) out.put(name)
        }
        return out
    }
}
