package de.ringbuch.usage

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.Process
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId

/**
 * Bildschirmzeit pro Tag aus den Nutzungsdaten von Android (wie Digital Wellbeing): Gesamtzeit, Entsperrungen,
 * die drei meistgenutzten Apps. Android hebt die Einzelereignisse nur einige Tage auf, die Seite merkt sich ältere Tage.
 */
class ScreenTime(private val ctx: Context) {
    private val usm get() = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager

    fun granted(): Boolean {
        val ops = ctx.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        return ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName) == AppOpsManager.MODE_ALLOWED
    }

    /** Systemseite „Nutzungszugriff“ öffnen (direkt für diese App, falls das Gerät es kann). */
    fun openSettings() {
        val pkg = android.net.Uri.parse("package:" + ctx.packageName)
        val tries = listOf(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, pkg), Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        for (i in tries) if (runCatching { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
    }

    /** Start- und Systemoberfläche zählen nicht als App-Nutzung. */
    private val ignored: Set<String> by lazy {
        val home = ctx.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .map { it.activityInfo.packageName }
        (home + "com.android.systemui").toSet()
    }

    private fun label(pkg: String): String = runCatching {
        val pm = ctx.packageManager
        @Suppress("DEPRECATION") val info = pm.getApplicationInfo(pkg, 0)
        pm.getApplicationLabel(info).toString()
    }.getOrDefault(pkg.substringAfterLast('.'))

    /** {"JJJJ-MM-TT": {ms, unlocks, top: [{n, ms}]}} für jeden Tag von [from] bis [to]. */
    fun daily(from: LocalDate, to: LocalDate): JSONObject {
        val out = JSONObject()
        if (!granted()) return out
        var d = from
        while (!d.isAfter(to)) { day(d)?.let { out.put(d.toString(), it) }; d = d.plusDays(1) }
        return out
    }

    private fun day(d: LocalDate): JSONObject? {
        val zone = ZoneId.systemDefault()
        val start = d.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = minOf(d.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(), System.currentTimeMillis())
        if (end <= start) return null
        val ev = usm.queryEvents(start, end) ?: return null
        val per = HashMap<String, Long>()
        var cur: String? = null; var since = 0L; var unlocks = 0; var any = false
        fun close(t: Long) { cur?.let { p -> if (p !in ignored) per[p] = (per[p] ?: 0L) + (t - since).coerceAtLeast(0) }; cur = null }
        val e = UsageEvents.Event()
        while (ev.hasNextEvent()) {
            ev.getNextEvent(e); any = true
            when (e.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> { if (cur != e.packageName) { close(e.timeStamp); cur = e.packageName; since = e.timeStamp } }
                UsageEvents.Event.ACTIVITY_PAUSED, UsageEvents.Event.ACTIVITY_STOPPED -> if (cur == e.packageName) close(e.timeStamp)
                UsageEvents.Event.SCREEN_NON_INTERACTIVE -> close(e.timeStamp)
                UsageEvents.Event.KEYGUARD_HIDDEN -> unlocks++
            }
        }
        close(end)
        if (!any) return null // für diesen Tag hat Android keine Daten mehr
        val total = per.values.sum()
        val top = JSONArray()
        per.entries.sortedByDescending { it.value }.take(3).forEach { top.put(JSONObject().put("n", label(it.key)).put("ms", it.value)) }
        return JSONObject().put("ms", total).put("unlocks", unlocks).put("top", top)
    }
}
