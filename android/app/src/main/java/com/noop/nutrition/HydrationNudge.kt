package com.noop.nutrition

/**
 * Fork: when to buzz the band about water (and, if turned on, salt).
 *
 * Pace: the water target spread evenly across the waking window (the same pace line the Water tab
 * draws). A nudge fires when you are at least max(250 ml, 10% of the target) behind it, no more often
 * than every [minGapMin] minutes, at most [maxPerDay] times a day, never in the last hour before bed
 * (so it doesn't push drinking late and wake you at night).
 *
 * Morning: drinking about 500 ml of water quickly raises blood pressure within 5–15 minutes for about an
 * hour (the "water pressor effect", Jordan et al., Circulation 2000), which is why orthostatic-intolerance
 * advice puts a big glass first thing. So if nothing is logged in the first 90 minutes after your waking
 * time, one nudge suggests it.
 *
 * Salt: guidance for low blood pressure and orthostatic intolerance (e.g. the 2015 Heart Rhythm Society
 * consensus on POTS, NHS advice on low blood pressure) is 2–3 litres of fluid and extra salt, only when a
 * doctor has agreed, because extra salt is harmful with high blood pressure, heart or kidney disease.
 * The salt line is off by default and only says "if your doctor has agreed".
 */
object HydrationNudge {

    data class Config(
        val enabled: Boolean,
        val salt: Boolean,
        val minGapMin: Int = 90,
        val maxPerDay: Int = 6,
    )

    data class State(val day: String = "", val count: Int = 0, val lastSec: Long = 0L, val morningDone: Boolean = false, val saltCount: Int = 0)

    data class Decision(val buzz: Boolean, val message: String = "", val next: State)

    fun evaluate(
        cfg: Config, st0: State, today: String, nowSec: Long, nowMinute: Int,
        windowStart: Int, windowEnd: Int, consumedMl: Double, targetMl: Double, worn: Boolean, quiet: Boolean,
    ): Decision {
        val st = if (st0.day == today) st0 else State(day = today)
        if (!cfg.enabled || targetMl <= 0 || !worn || quiet) return Decision(false, next = st)
        if (nowMinute < windowStart || nowMinute >= windowEnd - 60) return Decision(false, next = st)
        if (st.count >= cfg.maxPerDay) return Decision(false, next = st)
        if (st.lastSec > 0 && nowSec - st.lastSec < cfg.minGapMin * 60L) return Decision(false, next = st)
        if (consumedMl >= targetMl) return Decision(false, next = st)

        val saltLine = if (cfg.salt && st.saltCount < 2) " If your doctor has agreed extra salt for low blood pressure, have some with it." else ""
        // Morning glass.
        if (!st.morningDone && nowMinute - windowStart in 20..90 && consumedMl < 250) {
            return Decision(true, "Start with a big glass of water (about 500 ml). It lifts blood pressure for about an hour.$saltLine",
                st.copy(count = st.count + 1, lastSec = nowSec, morningDone = true, saltCount = st.saltCount + if (saltLine.isNotEmpty()) 1 else 0))
        }
        val frac = ((nowMinute - windowStart).toDouble() / (windowEnd - windowStart)).coerceIn(0.0, 1.0)
        val expected = targetMl * frac
        val behind = expected - consumedMl
        if (behind < maxOf(250.0, targetMl * 0.10)) return Decision(false, next = st)
        val glass = (Math.round(behind / 50.0) * 50).coerceIn(250, 750)
        return Decision(true, "You're about ${Math.round(behind)} ml behind your water pace. Have about $glass ml now.$saltLine",
            st.copy(count = st.count + 1, lastSec = nowSec, saltCount = st.saltCount + if (saltLine.isNotEmpty()) 1 else 0))
    }
}
