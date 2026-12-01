package com.noop.cerebral

import android.content.Context
import com.noop.data.WhoopRepository
import com.noop.ui.NoopPrefs
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/**
 * Fork: runs [DeskResetEngine] on each band sync (called from the BLE client's offload-complete hook, the
 * same moment the inactivity reminder runs). Reads the motion, last night's wake time and the usual
 * bedtime, counts any desk resets into the Cerebral checklist, and says whether to buzz.
 */
object DeskResetRunner {

    private const val LOOKBACK_S = 6 * 3600L
    private const val MAIN_SLEEP_MIN_S = 3 * 3600L

    /** Returns true when the band should give its one gentle buzz now. */
    suspend fun check(ctx: Context, repo: WhoopRepository, deviceId: String, worn: Boolean, nowSec: Long = System.currentTimeMillis() / 1000L): Boolean {
        if (!CerebralStore.deskAutoEnabled(ctx)) return false
        val grav = repo.gravitySamplesForDevice(deviceId, nowSec - LOOKBACK_S, nowSec)
        if (grav.size < 2) return false
        val zone = CerebralStore.zone()

        val sessions = runCatching { repo.sleepSessionsMerged(deviceId, nowSec - 21 * 86_400L, nowSec) }.getOrDefault(emptyList())
            .filter { it.endTs - (it.startTsAdjusted ?: it.startTs) >= MAIN_SLEEP_MIN_S }
        val today = LocalDate.now(zone)
        val wakeTs = sessions.filter { it.endTs <= nowSec && it.endTs >= nowSec - 20 * 3600L }.maxOfOrNull { it.endTs }
            ?: today.atTime(8, 0).atZone(zone).toEpochSecond()
        val onsets = sessions.map { s ->
            val t = Instant.ofEpochSecond(s.startTsAdjusted ?: s.startTs).atZone(zone).toLocalTime()
            t.hour * 60 + t.minute
        }
        val bedMin = DeskResetEngine.usualBedtimeMinute(onsets) ?: NoopPrefs.caffeineBedtimeMinutes(ctx)
        val wakeDate = Instant.ofEpochSecond(wakeTs).atZone(zone).toLocalDate()
        // Bedtime after noon is that evening; in the small hours it is the next calendar day.
        val bedDate = if (bedMin < 12 * 60) wakeDate.plusDays(1) else wakeDate
        val bedTs = bedDate.atTime(LocalTime.of(bedMin / 60, bedMin % 60)).atZone(zone).toEpochSecond()

        val cfg = DeskResetEngine.Config(sitMinutes = CerebralStore.deskSitMinutes(ctx))
        val prev = CerebralStore.deskState(ctx)
        val d = DeskResetEngine.evaluate(grav, nowSec, wakeTs, bedTs, worn, prev, cfg)
        // The buzz can be switched off on its own (Settings); counting carries on either way.
        val buzz = d.buzz && CerebralStore.deskBuzzEnabled(ctx)
        CerebralStore.saveDeskState(ctx, if (buzz) d.next else d.next.copy(lastBuzzAt = prev.lastBuzzAt))
        d.resets.forEach { CerebralStore.addAutoDeskReset(ctx, it) }
        if (buzz) CerebralStore.setLastDeskBuzz(ctx, nowSec)
        return buzz
    }
}
