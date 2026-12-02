package de.ringbuch.notify

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import de.ringbuch.MainActivity
import de.ringbuch.R
import de.ringbuch.store.LocalStore
import java.time.LocalDate
import java.time.ZoneId

/** Tägliche Stimmungs-Erinnerung (docs/SPEC.md 5): AlarmManager, Benachrichtigung, Neustart-Festigkeit. */
object MoodReminder {
    private const val CHANNEL = "daily_reminder"
    private const val REQUEST_ALARM = 4711
    private const val NOTIFICATION_ID = 1
    private const val PREFS = "ringbuch"

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun hasPermission(c: Context): Boolean =
        android.os.Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** Merkt sich, ob die Berechtigung schon einmal erfragt wurde (einmal beim ersten Einschalten). */
    fun wasAsked(c: Context) = prefs(c).getBoolean("notif_asked", false)
    fun markAsked(c: Context) = prefs(c).edit().putBoolean("notif_asked", true).apply()

    /** Einstellung speichern und den Alarm neu planen oder entfernen. */
    fun configure(c: Context, enabled: Boolean, hour: Int, minute: Int) {
        prefs(c).edit().putBoolean("rem_on", enabled).putInt("rem_h", hour.coerceIn(0, 23)).putInt("rem_m", minute.coerceIn(0, 59)).apply()
        schedule(c)
    }

    /** Plant den nächsten Alarm (nach Neustart, Zeitumstellung, Update und nach jedem Auslösen). */
    fun schedule(c: Context) {
        val am = c.getSystemService(AlarmManager::class.java)
        val pending = alarmIntent(c)
        val p = prefs(c)
        if (!p.getBoolean("rem_on", false)) { am.cancel(pending); return }
        val at = ReminderTime.next(System.currentTimeMillis(), ZoneId.systemDefault(), p.getInt("rem_h", 20), p.getInt("rem_m", 0))
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
    }

    private fun alarmIntent(c: Context): PendingIntent = PendingIntent.getBroadcast(
        c, REQUEST_ALARM, Intent(c, ReminderReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** Alarm ist ausgelöst: nächsten Tag planen, dann nur erinnern, wenn heute noch keine Stimmung steht. */
    fun onAlarm(c: Context) {
        schedule(c)
        val today = LocalDate.now().toString()
        val store = LocalStore(c.filesDir)
        val moods = runCatching { store.readDoc("data/users/local/moods") }.getOrNull()
        val day = runCatching { store.readDoc("data/users/local/journal/days/$today") }.getOrNull()
        if (MoodIndex.hasMood(moods, day, today)) return
        show(c, today)
    }

    @SuppressLint("MissingPermission") // hasPermission() prüft POST_NOTIFICATIONS direkt davor
    private fun show(c: Context, today: String) {
        if (!hasPermission(c)) return
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Tägliche Erinnerung", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(
            c, 0,
            Intent(c, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_OPEN_DAY, today)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(c, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Ringbuch")
            .setContentText("Wie war dein Tag? Trag deine Stimmung ein.")
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(c).notify(NOTIFICATION_ID, n)
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = MoodReminder.onAlarm(context)
}

/** Plant die Erinnerung neu nach Neustart, Uhrzeit-/Zeitzonenwechsel und App-Update. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = MoodReminder.schedule(context)
}
