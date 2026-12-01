package com.noop.analytics

/*
 * SleepWakeReports.kt — the wearer's own word on a night they slept worse than the strap shows (fork).
 *
 * WHY. On-device staging finds wake mostly from wrist movement. Lying awake but still (staring at the
 * ceiling, trying to fall back asleep) moves the wrist very little, so those stretches are staged as light,
 * deep or REM. The stager's own measurements say so: against the strap's band state and against PSG it
 * catches roughly one awake epoch in three to one in six (see the transition-matrix note in
 * [SleepStagerV2]). It also refuses, on purpose, to call a still epoch awake on heart rate alone (#462),
 * because a raised but motionless heart rate is often a supplement, fever, alcohol or a hot room. On a
 * night the wearer KNOWS they lay awake, that refusal is exactly wrong, and nothing in the data alone can
 * tell the two apart. The wearer's report is the missing evidence.
 *
 * WHAT A REPORT DOES. Two independent parts, both scoped to the one night they were made for:
 *   - [Report.rough] ("I slept badly"): the night is re-staged by [SleepStagerV2] in wake-sensitive mode.
 *     A raised heart rate with a still wrist is allowed to count as awake, smaller movements count, and
 *     wake gets a larger share of the benefit of the doubt. Wake is still placed only where the heart rate
 *     and movement point to it; nothing is subtracted evenly across the night.
 *   - [Report.awake] ("I was awake from 3:10 to 4:00"): those minutes are staged awake, full stop. The
 *     wearer's memory of a clock time beats any estimate.
 * Efficiency, the stage split, the sleep score and Charge then follow from the corrected stages through the
 * normal pipeline, because the stager itself applies the report.
 *
 * The analytics layer is Context-free, so the list lives here and the app loads it from preferences
 * ([com.noop.ui.SleepWakeReportStore]) at start-up and whenever the wearer changes a night. [version] moves
 * on every change so the staging and detection memo caches cannot hand back a hypnogram built without it.
 * Android only for now: the Swift twin has no report UI, and a night without a report stages exactly as
 * before on both platforms.
 */
object SleepWakeReports {

    /** One night's report. [nightStart]/[nightEnd] are the night's displayed bounds (unix seconds) when the
     *  report was made; [awake] holds wearer-marked awake stretches, each `start to end` in unix seconds. */
    data class Report(
        val nightStart: Long,
        val nightEnd: Long,
        val rough: Boolean,
        val awake: List<Pair<Long, Long>>,
    ) {
        val isEmpty: Boolean get() = !rough && awake.isEmpty()
    }

    /** Every saved report. Replaced whole, never mutated in place. */
    @Volatile
    var reports: List<Report> = emptyList()
        private set

    /** Bumped on every [set]; folded into the stager/detector memo keys. */
    @Volatile
    var version: Long = 0L
        private set

    /**
     * Replace the saved list (the app's loader and the Sleep screen call this). Empty reports are dropped.
     * [changedNight] names the one night whose report changed, so the engine re-scores only the days around
     * it; null (the start-up load) means any night may have changed.
     */
    fun set(newReports: List<Report>, changedNight: Pair<Long, Long>? = null) {
        reports = newReports.filterNot { it.isEmpty }.toList()
        synchronized(changeLock) {
            if (changedNight == null) changedAll = true else changedNights.add(changedNight)
        }
        version++
    }

    /** What changed since the last drain: every night ([Changes.all]) or just [Changes.nights]. */
    data class Changes(val all: Boolean, val nights: List<Pair<Long, Long>>)

    private val changeLock = Any()
    private var changedAll = false
    private val changedNights = ArrayList<Pair<Long, Long>>()

    /** Hand the pending changes to the engine's day cache, once. Null when nothing changed. */
    fun drainChanges(): Changes? = synchronized(changeLock) {
        if (!changedAll && changedNights.isEmpty()) return null
        val out = Changes(changedAll, changedNights.toList())
        changedAll = false
        changedNights.clear()
        out
    }

    /**
     * The local `yyyy-MM-dd` days a changed night can touch: one day either side of its bounds, so a night
     * that crosses midnight, or is bucketed to the day before or after, is always re-scored. [dayOf] maps a
     * unix second to its local day key.
     */
    fun daysTouched(night: Pair<Long, Long>, dayOf: (Long) -> String): Set<String> {
        val out = LinkedHashSet<String>()
        var t = night.first - 86_400L
        while (t < night.second + 86_400L) { out.add(dayOf(t)); t += 3 * 3_600L }
        out.add(dayOf(night.second + 86_400L))
        return out
    }

    /** The report for the night whose bounds overlap `[nightStart, nightEnd]`, or null. */
    fun forNight(nightStart: Long, nightEnd: Long): Report? =
        reports.firstOrNull { it.nightStart < nightEnd && nightStart < it.nightEnd }

    /**
     * What applies to a staging window `[start, end]`: every report whose night overlaps it, merged (rough if
     * any is rough; awake stretches unioned and clipped to the window). Null when nothing applies, so a
     * night without a report never leaves the normal, cached path.
     */
    fun forWindow(start: Long, end: Long): Report? {
        if (end <= start) return null
        val hits = reports.filter { it.nightStart < end && start < it.nightEnd }
        if (hits.isEmpty()) return null
        val rough = hits.any { it.rough }
        val awake = mergeIntervals(
            hits.flatMap { it.awake }.mapNotNull { (s, e) ->
                val cs = maxOf(s, start); val ce = minOf(e, end)
                if (ce > cs) cs to ce else null
            }
        )
        if (!rough && awake.isEmpty()) return null
        return Report(start, end, rough, awake)
    }

    /** Sort and merge overlapping or touching intervals. */
    fun mergeIntervals(intervals: List<Pair<Long, Long>>): List<Pair<Long, Long>> {
        val sorted = intervals.filter { it.second > it.first }.sortedBy { it.first }
        val out = ArrayList<Pair<Long, Long>>()
        for (iv in sorted) {
            val last = out.lastOrNull()
            if (last != null && iv.first <= last.second) out[out.size - 1] = last.first to maxOf(last.second, iv.second)
            else out.add(iv)
        }
        return out
    }

    /**
     * Paint "wake" over every [awake] stretch of a hypnogram that tiles its window, keeping the tiling
     * contiguous and merging equal neighbours. Segments are copied, never edited in place.
     */
    fun paintAwake(segments: List<StageSegment>, awake: List<Pair<Long, Long>>): List<StageSegment> {
        if (awake.isEmpty() || segments.isEmpty()) return segments.map { StageSegment(it.start, it.end, it.stage) }
        val marks = mergeIntervals(awake)
        val pieces = ArrayList<StageSegment>()
        for (seg in segments) {
            var cursor = seg.start
            for ((ms, me) in marks) {
                if (me <= cursor || ms >= seg.end) continue
                val a = maxOf(ms, cursor); val b = minOf(me, seg.end)
                if (a > cursor) pieces.add(StageSegment(cursor, a, seg.stage))
                pieces.add(StageSegment(a, b, "wake"))
                cursor = b
            }
            if (cursor < seg.end) pieces.add(StageSegment(cursor, seg.end, seg.stage))
        }
        val merged = ArrayList<StageSegment>()
        for (p in pieces) {
            val last = merged.lastOrNull()
            if (last != null && last.stage == p.stage && last.end == p.start) last.end = p.end else merged.add(p)
        }
        return merged
    }

    // ── Storage format ───────────────────────────────────────────────────────────────────────────────
    // One report per line: `nightStart,nightEnd,rough(0|1),s-e s-e …`. Plain text rather than JSON so the
    // codec is pure JVM (org.json is an Android stub in unit tests). Malformed lines are skipped.

    fun encode(list: List<Report>): String = list.filterNot { it.isEmpty }.joinToString("\n") { r ->
        "${r.nightStart},${r.nightEnd},${if (r.rough) 1 else 0}," +
            r.awake.joinToString(" ") { "${it.first}-${it.second}" }
    }

    fun decode(text: String?): List<Report> {
        if (text.isNullOrBlank()) return emptyList()
        return text.lines().mapNotNull { line ->
            val parts = line.trim().split(",", limit = 4)
            if (parts.size < 3) return@mapNotNull null
            val ns = parts[0].toLongOrNull() ?: return@mapNotNull null
            val ne = parts[1].toLongOrNull() ?: return@mapNotNull null
            if (ne <= ns) return@mapNotNull null
            val rough = parts[2] == "1"
            val awake = parts.getOrNull(3).orEmpty().split(" ").mapNotNull { tok ->
                val se = tok.split("-")
                val s = se.getOrNull(0)?.toLongOrNull(); val e = se.getOrNull(1)?.toLongOrNull()
                if (s != null && e != null && e > s) s to e else null
            }
            Report(ns, ne, rough, mergeIntervals(awake)).takeUnless { it.isEmpty }
        }
    }
}
