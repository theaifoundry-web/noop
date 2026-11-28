package com.noop.nutrition

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/**
 * Fork: when to get daylight today, from the hourly UV index where you are.
 *
 * Research it follows:
 * - Morning light sets the body clock. Bright light soon after waking shifts the clock earlier and makes
 *   you sleepy earlier at night; outdoor light is 10–100× brighter than indoor even when cloudy. Expert
 *   consensus (Brown et al., PLOS Biology 2022) asks for at least 250 "melanopic lux" through the day,
 *   under 10 in the 3 hours before bed and under 1 while sleeping. Practical guidance: 10–15 minutes
 *   outdoors on a clear morning, 20–30 when overcast, within about an hour of waking.
 * - UV index (WHO): 0–2 low (no protection needed), 3–5 moderate, 6–7 high, 8–10 very high, 11+ extreme.
 *   Sun protection from UV 3. Vitamin D is made mainly when UV is 3 or more; about 10–15 minutes on arms
 *   and legs at a moderate UV is enough for lighter skin, longer for darker skin. Avoid long unprotected
 *   time at UV 8+.
 * - Evening: dim and warm light in the last 2–3 hours before bed.
 *
 * Without a forecast, UV is estimated from the sun's height for a clear sky (UVI ≈ 12.5 · cos(zenith)^2.42,
 * Madronich 2007), which over-estimates on cloudy days, so the screen says it's an estimate.
 */
object LightWindow {

    data class Hour(val epochSec: Long, val uv: Double)

    data class Plan(
        val sunrise: Long?,
        val sunset: Long?,
        val wake: Long,
        val bed: Long,
        /** Best morning-light window (body clock). */
        val morningStart: Long,
        val morningEnd: Long,
        /** Suggested minutes outside in the morning window. */
        val morningMinutes: Int,
        /** First stretch with UV 3–6 (vitamin D with short exposure), if any. */
        val vitaminDStart: Long?,
        val vitaminDEnd: Long?,
        /** UV 3+ (use protection) and 8+ (keep unprotected time short). */
        val protectStart: Long?,
        val protectEnd: Long?,
        val strongStart: Long?,
        val strongEnd: Long?,
        val peakUv: Double,
        val peakAt: Long?,
        /** Lights-down time: 2.5 h before bed. */
        val dimFrom: Long,
        val estimated: Boolean,
        val hours: List<Hour>,
    )

    // ------------------------------------------------------------------ sun position (NOAA)

    private fun rad(d: Double) = d * PI / 180.0
    private fun deg(r: Double) = r * 180.0 / PI

    /** Solar elevation in degrees at [epochSec] for [lat]/[lon]. */
    fun elevation(epochSec: Long, lat: Double, lon: Double): Double {
        val jd = epochSec / 86400.0 + 2440587.5
        val n = jd - 2451545.0
        val l = (280.460 + 0.9856474 * n).mod(360.0)
        val g = rad((357.528 + 0.9856003 * n).mod(360.0))
        val lambda = rad(l + 1.915 * sin(g) + 0.020 * sin(2 * g))
        val eps = rad(23.439 - 0.0000004 * n)
        val dec = asin(sin(eps) * sin(lambda))
        val ra = kotlin.math.atan2(cos(eps) * sin(lambda), cos(lambda))
        val gmst = (18.697374558 + 24.06570982441908 * n).mod(24.0)
        val lst = rad((gmst * 15.0 + lon).mod(360.0))
        val ha = lst - ra
        val sinEl = sin(rad(lat)) * sin(dec) + cos(rad(lat)) * cos(dec) * cos(ha)
        return deg(asin(sinEl.coerceIn(-1.0, 1.0)))
    }

    /** Clear-sky UV index estimate from solar elevation. */
    fun clearSkyUv(elevationDeg: Double): Double {
        if (elevationDeg <= 0) return 0.0
        val mu = cos(rad(90.0 - elevationDeg))
        return 12.5 * mu.pow(2.42)
    }

    /** Sunrise/sunset (elevation crosses −0.833°) found by scanning the local day in 2-minute steps. */
    fun sunTimes(dayStartSec: Long, lat: Double, lon: Double): Pair<Long?, Long?> {
        var rise: Long? = null; var set: Long? = null
        var prev = elevation(dayStartSec, lat, lon)
        var t = dayStartSec + 120
        while (t <= dayStartSec + 86_400) {
            val e = elevation(t, lat, lon)
            if (prev < -0.833 && e >= -0.833 && rise == null) rise = t
            if (prev >= -0.833 && e < -0.833 && rise != null) set = t
            prev = e; t += 120
        }
        return rise to set
    }

    /** Hourly clear-sky UV for the local day. */
    fun estimatedHours(dayStartSec: Long, lat: Double, lon: Double): List<Hour> =
        (0 until 24).map { h -> val t = dayStartSec + h * 3600L + 1800; Hour(dayStartSec + h * 3600L, clearSkyUv(elevation(t, lat, lon))) }

    // ------------------------------------------------------------------ plan

    /** First and last hour-start where [pred] holds (contiguous from the first match), as [start, end). */
    private fun span(hours: List<Hour>, pred: (Double) -> Boolean): Pair<Long, Long>? {
        val i = hours.indexOfFirst { pred(it.uv) }
        if (i < 0) return null
        var j = i
        while (j + 1 < hours.size && pred(hours[j + 1].uv)) j++
        return hours[i].epochSec to hours[j].epochSec + 3600L
    }

    fun plan(hours: List<Hour>, sunrise: Long?, sunset: Long?, wake: Long, bed: Long, estimated: Boolean, cloudy: Boolean = false): Plan {
        val hs = hours.sortedBy { it.epochSec }
        // Morning window: from waking (or sunrise if later) for up to 90 minutes, ending early if UV reaches 3.
        val start = max(wake, sunrise ?: wake)
        val uv3 = hs.firstOrNull { it.uv >= 3.0 && it.epochSec + 3600 > start }?.epochSec
        var end = start + 90 * 60L
        if (uv3 != null && uv3 > start + 20 * 60L) end = minOf(end, uv3)
        if (sunset != null) end = minOf(end, sunset)
        if (end <= start) end = start + 30 * 60L
        val vitD = span(hs) { it in 3.0..6.0 }
        val protect = span(hs) { it >= 3.0 }
        val strong = span(hs) { it >= 8.0 }
        val peak = hs.maxByOrNull { it.uv }
        return Plan(
            sunrise = sunrise, sunset = sunset, wake = wake, bed = bed,
            morningStart = start, morningEnd = end, morningMinutes = if (cloudy) 25 else 12,
            vitaminDStart = vitD?.first, vitaminDEnd = vitD?.second,
            protectStart = protect?.first, protectEnd = protect?.second,
            strongStart = strong?.first, strongEnd = strong?.second,
            peakUv = peak?.uv ?: 0.0, peakAt = peak?.epochSec,
            dimFrom = bed - 150 * 60L,
            estimated = estimated, hours = hs,
        )
    }

    /** WHO category for a UV index. */
    fun category(uv: Double): String = when {
        uv < 3 -> "Low"
        uv < 6 -> "Moderate"
        uv < 8 -> "High"
        uv < 11 -> "Very high"
        else -> "Extreme"
    }
}
