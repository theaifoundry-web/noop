package com.noop.analytics

/*
 * ChargeResp.kt — which breathing rate Charge scores a night with (fork).
 *
 * On a WHOOP 4.0 the breathing rate is an estimate from heartbeat timing, and the estimator declines a
 * night whose beat data has gaps. Before this, a declined night left Charge's Respiratory term empty and
 * its Contributors row read "No data" while the Respiratory screen, one tap away, showed a reading from
 * the night before. Breathing rate during sleep moves very little from one night to the next (a fraction
 * of a breath per minute), so the freshest reading from the last [carryDays] nights is a fair stand-in.
 *
 * The ONE resolver: the engine's score, the "What shaped it" rows and the Contributors row all ask
 * [resolve], so they cannot disagree about which reading Charge used. A carried reading keeps its own day,
 * so the screen can say where it came from instead of passing it off as last night's. The stored
 * `respRateBpm` of the night is never rewritten; only the Charge input is resolved.
 */
object ChargeResp {

    /** How many nights back a breathing rate may be carried into Charge. */
    const val carryDays: Int = 2

    /** The breathing rate Charge uses for a night, and the night it was measured on. */
    data class Reading(val day: String, val bpm: Double) {
        /** True when the reading came from an earlier night than the one being scored. */
        fun carriedFor(chargeDay: String): Boolean = day != chargeDay
    }

    /**
     * The night's own reading when it has one, else the newest reading from the [carryDays] nights before
     * [chargeDay], else null. [byDay] maps `yyyy-MM-dd` to that night's breaths/min (null = none). Readings
     * outside the estimator's plausible band are ignored, and a day after [chargeDay] is never used.
     */
    fun resolve(chargeDay: String, byDay: Map<String, Double?>): Reading? {
        fun ok(v: Double?): Boolean = v != null && v.isFinite() && v in SleepStager.respPlausibleRangeBpm
        byDay[chargeDay]?.takeIf { ok(it) }?.let { return Reading(chargeDay, it) }
        val earliest = Baselines.cutoffKey(chargeDay, carryDays)
        if (earliest == chargeDay) return null // unparseable key: never carry blindly
        return byDay.entries
            .filter { it.key < chargeDay && it.key >= earliest && ok(it.value) }
            .maxByOrNull { it.key }
            ?.let { Reading(it.key, it.value!!) }
    }

    /** [resolve] over stored daily rows (several rows for one day: the first with a reading wins). */
    fun resolveFromRows(chargeDay: String, rows: List<com.noop.data.DailyMetric>): Reading? {
        val byDay = HashMap<String, Double?>()
        for (r in rows) if (byDay[r.day] == null) byDay[r.day] = r.respRateBpm
        return resolve(chargeDay, byDay)
    }
}
