package de.ringbuch.health

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.request.AggregateGroupByPeriodRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import org.json.JSONArray
import java.time.Duration
import java.time.Instant
import androidx.health.connect.client.time.TimeRangeFilter
import org.json.JSONObject
import java.time.LocalDate
import java.time.Period

/**
 * Schritte pro Tag aus Health Connect (Samsung Health teilt seine Schritte dorthin). Nur lesen, alles bleibt auf dem Gerät.
 * Health Connect fasst die Quellen selbst zusammen, doppelt gezählte Schritte (Uhr + Handy) gibt es dabei nicht.
 */
class StepsReader(private val ctx: Context) {
    private val stepsPerm = HealthPermission.getReadPermission(StepsRecord::class)
    private val client by lazy { HealthConnectClient.getOrCreate(ctx) }

    fun sdkStatus(): Int = HealthConnectClient.getSdkStatus(ctx)

    /** Zu erfragende Berechtigungen: Schritte und, falls das Gerät es kann, auch Tage vor der Freigabe. */
    fun permissions(): Set<String> {
        val s = mutableSetOf(stepsPerm)
        if (historyAvailable()) s += HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY
        return s
    }

    private fun historyAvailable(): Boolean = runCatching {
        client.features.getFeatureStatus(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_HISTORY) ==
            HealthConnectFeatures.FEATURE_STATUS_AVAILABLE
    }.getOrDefault(false)

    suspend fun status(): JSONObject {
        val s = sdkStatus()
        val o = JSONObject()
            .put("available", s == HealthConnectClient.SDK_AVAILABLE)
            .put("needsUpdate", s == HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED)
        if (s == HealthConnectClient.SDK_AVAILABLE) {
            val granted = runCatching { client.permissionController.getGrantedPermissions() }.getOrDefault(emptySet())
            o.put("granted", stepsPerm in granted)
        } else o.put("granted", false)
        return o
    }

    /**
     * Apps, die in den letzten 30 Tagen Schritte an Health Connect geliefert haben, mit Kontrollwerten:
     * [{pkg, name, today (Schritte seit Mitternacht, nur diese App), last (Ende des letzten Eintrags, ms), n (Einträge)}].
     */
    suspend fun sources(): JSONArray {
        val end = Instant.now()
        val midnight = LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant()
        data class Src(var today: Long = 0, var last: Long = 0, var n: Int = 0)
        val per = LinkedHashMap<String, Src>()
        var token: String? = null
        var pages = 0
        do { // alle Seiten lesen: das Handy schreibt viele kleine Einträge, ältere Quellen stünden sonst nicht drin
            val res = client.readRecords(
                ReadRecordsRequest(StepsRecord::class, TimeRangeFilter.between(end.minus(Duration.ofDays(30)), end), emptySet(), false, 1000, token),
            )
            res.records.forEach { r ->
                val s = per.getOrPut(r.metadata.dataOrigin.packageName) { Src() }
                s.n++
                s.last = maxOf(s.last, r.endTime.toEpochMilli())
                if (!r.startTime.isBefore(midnight)) s.today += r.count
            }
            token = res.pageToken
        } while (token != null && ++pages < 30)
        val out = JSONArray()
        per.forEach { (pkg, s) ->
            val name = runCatching {
                val pm = ctx.packageManager
                @Suppress("DEPRECATION") val info = pm.getApplicationInfo(pkg, 0)
                pm.getApplicationLabel(info).toString()
            }.getOrDefault("")
            out.put(JSONObject().put("pkg", pkg).put("name", name).put("today", s.today).put("last", s.last).put("n", s.n))
        }
        return out
    }

    /**
     * {"JJJJ-MM-TT": Schritte} für alle Tage von [from] bis [to] (jeweils einschließlich), Tage ohne Daten fehlen.
     * [source] = Paketname einer App (z. B. nur das Fitnessband); null = alle Quellen nach der Priorität in Health Connect.
     */
    suspend fun daily(from: LocalDate, to: LocalDate, source: String? = null): JSONObject {
        val out = JSONObject()
        if (to.isBefore(from)) return out
        val res = client.aggregateGroupByPeriod(
            AggregateGroupByPeriodRequest(
                metrics = setOf(StepsRecord.COUNT_TOTAL),
                timeRangeFilter = TimeRangeFilter.between(from.atStartOfDay(), to.plusDays(1).atStartOfDay()),
                timeRangeSlicer = Period.ofDays(1),
                dataOriginFilter = source?.let { setOf(DataOrigin(it)) } ?: emptySet(),
            ),
        )
        res.forEach { r ->
            val c = r.result[StepsRecord.COUNT_TOTAL]
            if (c != null && c > 0) out.put(r.startTime.toLocalDate().toString(), c)
        }
        return out
    }
}
