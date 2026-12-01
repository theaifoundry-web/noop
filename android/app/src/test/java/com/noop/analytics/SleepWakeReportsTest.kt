package com.noop.analytics

import com.noop.data.GravitySample
import com.noop.data.HrSample
import com.noop.data.RrInterval
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The wearer's night reports ([SleepWakeReports]): the storage codec, the awake-stretch painter, which
 * staging windows a report reaches, and the two things the wake-sensitive re-stage must do on a synthetic
 * night: leave a calm night calm, and turn a still stretch with a raised heart rate into wake that the
 * default recipe stages as sleep. Synthetic only; not a fidelity claim against PSG.
 */
class SleepWakeReportsTest {

    @After fun reset() { SleepWakeReports.set(emptyList()) }

    private val t0 = 1_000_000L

    @Test fun codecRoundTripsAndSkipsJunk() {
        val list = listOf(
            SleepWakeReports.Report(100, 900, rough = true, awake = emptyList()),
            SleepWakeReports.Report(1_000, 9_000, rough = false, awake = listOf(2_000L to 2_600L, 4_000L to 4_300L)),
        )
        val text = SleepWakeReports.encode(list)
        assertEquals(list, SleepWakeReports.decode(text))
        assertEquals(list, SleepWakeReports.decode("garbage\n$text\n5,4,1,\n7,9,0,"))  // inverted + empty dropped
        assertTrue(SleepWakeReports.decode(null).isEmpty())
    }

    @Test fun mergeJoinsOverlapsAndTouches() {
        assertEquals(
            listOf(10L to 40L, 50L to 60L),
            SleepWakeReports.mergeIntervals(listOf(30L to 40L, 10L to 20L, 20L to 30L, 50L to 60L, 70L to 70L)),
        )
    }

    @Test fun paintAwakeSplitsAndMergesWithoutGaps() {
        val segs = listOf(StageSegment(0, 100, "light"), StageSegment(100, 200, "deep"), StageSegment(200, 300, "wake"))
        val out = SleepWakeReports.paintAwake(segs, listOf(50L to 120L, 180L to 250L))
        assertEquals(
            listOf(
                StageSegment(0, 50, "light"), StageSegment(50, 120, "wake"),
                StageSegment(120, 180, "deep"), StageSegment(180, 300, "wake"),
            ),
            out,
        )
        assertEquals("input untouched", "light", segs[0].stage)
        assertEquals(0L to 100L, segs[0].start to segs[0].end)
    }

    @Test fun forWindowClipsAndIgnoresOtherNights() {
        SleepWakeReports.set(listOf(SleepWakeReports.Report(1_000, 9_000, false, listOf(500L to 1_500L, 8_500L to 9_500L))))
        assertNull(SleepWakeReports.forWindow(10_000, 20_000))
        val r = SleepWakeReports.forWindow(1_000, 9_000)!!
        assertEquals(listOf(1_000L to 1_500L, 8_500L to 9_000L), r.awake)
        // A rough flag alone applies; an awake stretch outside a fragment does not make it apply.
        assertNull(SleepWakeReports.forWindow(2_000, 8_000))
    }

    @Test fun changesDrainOnceAndNameTheNight() {
        SleepWakeReports.drainChanges()
        SleepWakeReports.set(emptyList(), changedNight = 100L to 200L)
        val c = SleepWakeReports.drainChanges()!!
        assertEquals(false, c.all)
        assertEquals(listOf(100L to 200L), c.nights)
        assertNull(SleepWakeReports.drainChanges())
        SleepWakeReports.set(emptyList())
        assertEquals(true, SleepWakeReports.drainChanges()!!.all)
    }

    @Test fun daysTouchedCoversADayEitherSide() {
        val days = SleepWakeReports.daysTouched(86_400L * 10 + 80_000L to 86_400L * 11 + 25_000L) { (it / 86_400L).toString() }
        assertEquals(setOf("9", "10", "11", "12"), days)
    }

    // ── the wake-sensitive re-stage ──────────────────────────────────────────────────────────────────

    /** Deterministic 7 h 40 min night: light sleep at 53-55 bpm, deep-ish early, a REM period late in each
     *  90-min cycle, a brief turn every ~50 min, and optional still stretches at 69-75 bpm (lying awake). */
    private fun night(quietWake: List<Pair<Int, Int>>): Triple<List<GravitySample>, List<HrSample>, List<RrInterval>> {
        val dur = 7 * 3600 + 40 * 60
        val g = ArrayList<GravitySample>(dur); val h = ArrayList<HrSample>(dur); val rr = ArrayList<RrInterval>(dur)
        var seed = 12345L
        fun next(n: Int): Int { seed = (seed * 6364136223846793005L + 1442695040888963407L); return ((seed ushr 33) % n).toInt() }
        for (i in 0 until dur) {
            val ts = t0 + i
            val cyc = i % 5400
            val rem = i > 3600 && cyc in 3900..5100
            val deep = i < 3 * 3600 && cyc in 600..2400
            val awake = quietWake.any { i in it.first until it.second }
            val bpm = when { awake -> 69 + next(7); rem -> 57 + next(6); deep -> 50; else -> 53 + next(3) }
            val turning = i % 3000 < 4
            g.add(GravitySample("t", ts, if (turning) 0.3 else 0.001 * (next(3) - 1), 0.0, 1.0))
            h.add(HrSample("t", ts, bpm))
            val amp = if (deep) 40.0 else if (awake || rem) 10.0 + next(30) else 25.0
            rr.add(RrInterval("t", ts, (60_000 / bpm + amp * sin(2 * PI * i / 4.0)).roundToInt()))
        }
        return Triple(g, h, rr)
    }

    private fun wakeShare(segs: List<StageSegment>, from: Long, to: Long): Double =
        segs.filter { it.stage == "wake" }.sumOf { maxOf(0L, minOf(it.end, to) - maxOf(it.start, from)) }.toDouble() / (to - from)

    private val end = t0 + 7 * 3600 + 40 * 60
    private val lyingAwake = listOf(5_400 to 7_800, 12_600 to 14_400, 21_000 to 22_800)

    private fun stage(quietWake: List<Pair<Int, Int>>, rough: Boolean?): List<StageSegment> {
        val (g, h, rr) = night(quietWake)
        SleepWakeReports.set(if (rough == null) emptyList() else listOf(SleepWakeReports.Report(t0, end, rough, emptyList())))
        return SleepStagerV2.stageSession(t0, end, g, h, rr, emptyList())
    }

    @Test fun defaultRecipeMissesLyingAwakeStill() {
        // The behaviour the report exists for: 100 min awake with a still wrist reads as almost all sleep.
        val segs = stage(lyingAwake, rough = null)
        val caught = lyingAwake.sumOf { (a, b) -> wakeShare(segs, t0 + a, t0 + b) * (b - a) } / lyingAwake.sumOf { it.second - it.first }
        assertTrue("default caught ${caught}", caught < 0.25)
    }

    @Test fun roughReportFindsLyingAwakeStill() {
        val segs = stage(lyingAwake, rough = true)
        val caught = lyingAwake.sumOf { (a, b) -> wakeShare(segs, t0 + a, t0 + b) * (b - a) } / lyingAwake.sumOf { it.second - it.first }
        assertTrue("rough caught ${caught}", caught > 0.5)
    }

    @Test fun roughReportLeavesACalmNightCalm() {
        val base = wakeShare(stage(emptyList(), rough = null), t0, end)
        val rough = wakeShare(stage(emptyList(), rough = true), t0, end)
        assertTrue("calm night wake $base -> $rough", rough - base < 0.05)
    }

    @Test fun reportOnAnotherNightChangesNothing() {
        val (g, h, rr) = night(lyingAwake)
        SleepWakeReports.set(emptyList())
        val plain = SleepStagerV2.stageSession(t0, end, g, h, rr, emptyList())
        SleepWakeReports.set(listOf(SleepWakeReports.Report(end + 86_400, end + 2 * 86_400, true, listOf(end + 90_000 to end + 91_000))))
        assertEquals(plain, SleepStagerV2.stageSession(t0, end, g, h, rr, emptyList()))
    }

    @Test fun markedStretchIsAwakeExactly() {
        val (g, h, rr) = night(emptyList())
        SleepWakeReports.set(listOf(SleepWakeReports.Report(t0, end, false, listOf(t0 + 10_000 to t0 + 12_000))))
        val segs = SleepStagerV2.stageSession(t0, end, g, h, rr, emptyList())
        assertEquals(1.0, wakeShare(segs, t0 + 10_000, t0 + 12_000), 1e-9)
        assertEquals(t0, segs.first().start); assertEquals(end, segs.last().end)
        for (k in 1 until segs.size) assertEquals(segs[k - 1].end, segs[k].start)
    }
}
