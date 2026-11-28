package com.noop.nutrition

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.noop.R
import com.noop.data.WhoopRepository
import java.time.LocalDateTime

/** Fork: prefs + the check the band client runs after each sync, and the matching phone notification. */
object HydrationNudgeRunner {
    private const val PREFS = "noop_hydration_nudge"
    private const val CHANNEL_ID = "noop_hydration"
    private const val NOTIF_ID = 4290

    fun enabled(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("enabled", false)
    fun salt(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("salt", false)
    fun setEnabled(ctx: Context, v: Boolean) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("enabled", v).apply()
    fun setSalt(ctx: Context, v: Boolean) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("salt", v).apply()

    private fun state(ctx: Context): HydrationNudge.State {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return HydrationNudge.State(p.getString("day", "") ?: "", p.getInt("count", 0), p.getLong("last", 0L), p.getBoolean("morning", false), p.getInt("saltCount", 0))
    }

    private fun save(ctx: Context, s: HydrationNudge.State) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("day", s.day).putInt("count", s.count)
            .putLong("last", s.lastSec).putBoolean("morning", s.morningDone).putInt("saltCount", s.saltCount).apply()
    }

    /** Returns the message to show if the band should buzz now, else null. Persists state either way. */
    suspend fun check(ctx: Context, repo: WhoopRepository, worn: Boolean, quiet: Boolean): String? {
        if (!enabled(ctx)) return null
        val now = LocalDateTime.now(NutritionStore.zone())
        val today = now.toLocalDate().toString()
        val window = NutritionStore.paceWindow(ctx)
        val consumed = NutritionStore.waterBetween(ctx, today, today).sumOf { it.ml.toDouble() }
        val target = NutritionStore.target(ctx, NutrientMetric.WATER)
        val d = HydrationNudge.evaluate(
            HydrationNudge.Config(enabled = true, salt = salt(ctx)), state(ctx), today, System.currentTimeMillis() / 1000L,
            now.hour * 60 + now.minute, window.startMinute, window.endMinute, consumed, target, worn, quiet,
        )
        save(ctx, d.next)
        return if (d.buzz) d.message else null
    }

    @SuppressLint("MissingPermission")
    fun notify(ctx: Context, message: String) {
        runCatching {
            if (!NotificationManagerCompat.from(ctx).areNotificationsEnabled()) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val mgr = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                if (mgr.getNotificationChannel(CHANNEL_ID) == null) {
                    mgr.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Water reminders", NotificationManager.IMPORTANCE_DEFAULT)
                        .apply { description = "A nudge when you fall behind your water pace." })
                }
            }
            val open = PendingIntent.getActivity(ctx, 9, com.noop.ui.appLaunchIntent(ctx), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val n = NotificationCompat.Builder(ctx, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_heart)
                .setContentTitle("Time for water")
                .setContentText(message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(message))
                .setContentIntent(open)
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .build()
            NotificationManagerCompat.from(ctx).notify(NOTIF_ID, n)
        }
    }
}
