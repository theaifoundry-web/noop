package com.noop.nutrition

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.time.LocalDate
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Fork: where you are (rounded to about 1 km, kept on the phone) and today's hourly UV forecast from
 * Open-Meteo (free, no key, no account). Only the rounded coordinates are sent. The forecast is cached
 * for the day, so the screen still works offline once it has loaded, and falls back to a clear-sky
 * estimate from the sun's position when there's no forecast at all.
 */
object LightStore {
    private const val PREFS = "noop_light"
    private val http = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()

    data class Place(val lat: Double, val lon: Double, val label: String)

    fun place(ctx: Context): Place? {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!p.contains("lat")) return null
        return Place(p.getFloat("lat", 0f).toDouble(), p.getFloat("lon", 0f).toDouble(), p.getString("label", "") ?: "")
    }

    fun savePlace(ctx: Context, place: Place) {
        // Two decimals ≈ 1 km: plenty for UV, and less precise than a home address.
        val lat = Math.round(place.lat * 100) / 100.0
        val lon = Math.round(place.lon * 100) / 100.0
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putFloat("lat", lat.toFloat()).putFloat("lon", lon.toFloat()).putString("label", place.label)
            .remove("cacheDay").remove("cache").apply()
    }

    fun hasLocationPermission(ctx: Context): Boolean =
        ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** The phone's last known position from any provider (no GPS fix is started). */
    @SuppressLint("MissingPermission")
    fun lastKnown(ctx: Context): Place? {
        if (!hasLocationPermission(ctx)) return null
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val best = runCatching {
            lm.getProviders(true).mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }
        }.getOrNull() ?: return null
        return Place(best.latitude, best.longitude, "Current location")
    }

    /** Look a town up by name (Open-Meteo geocoding, free, no key). */
    suspend fun search(name: String): Place? = withContext(Dispatchers.IO) {
        val url = "https://geocoding-api.open-meteo.com/v1/search?count=1&language=en&format=json&name=" + URLEncoder.encode(name.trim(), "UTF-8")
        runCatching {
            http.newCall(Request.Builder().url(url).build()).execute().use { r ->
                if (!r.isSuccessful) return@use null
                val o = JSONObject(r.body?.string().orEmpty()).optJSONArray("results")?.optJSONObject(0) ?: return@use null
                Place(o.getDouble("latitude"), o.getDouble("longitude"),
                    listOfNotNull(o.optString("name").takeIf { it.isNotBlank() }, o.optString("country").takeIf { it.isNotBlank() }).joinToString(", "))
            }
        }.getOrNull()
    }

    data class Forecast(val hours: List<LightWindow.Hour>, val sunrise: Long?, val sunset: Long?, val cloudyMorning: Boolean, val fromCache: Boolean)

    /** Today's forecast: cached copy if it's from today, otherwise a fresh fetch; null when neither is available. */
    suspend fun forecast(ctx: Context, place: Place, today: LocalDate, refresh: Boolean = false): Forecast? = withContext(Dispatchers.IO) {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val cached = p.getString("cache", null)?.takeIf { p.getString("cacheDay", null) == today.toString() }
        if (cached != null && !refresh) parse(cached, today, true)?.let { return@withContext it }
        val url = String.format(Locale.US,
            "https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f&hourly=uv_index,cloud_cover&daily=sunrise,sunset&timezone=auto&forecast_days=2&timeformat=unixtime",
            place.lat, place.lon)
        val fresh = runCatching {
            http.newCall(Request.Builder().url(url).build()).execute().use { r -> if (r.isSuccessful) r.body?.string() else null }
        }.getOrNull()
        if (fresh != null) {
            parse(fresh, today, false)?.let {
                p.edit().putString("cache", fresh).putString("cacheDay", today.toString()).apply()
                return@withContext it
            }
        }
        cached?.let { parse(it, today, true) }
    }

    private fun parse(json: String, today: LocalDate, fromCache: Boolean): Forecast? = runCatching {
        val o = JSONObject(json)
        val offset = o.optLong("utc_offset_seconds", 0L)
        val hourly = o.getJSONObject("hourly")
        val t = hourly.getJSONArray("time"); val uv = hourly.getJSONArray("uv_index")
        val cloud = hourly.optJSONArray("cloud_cover")
        val dayStart = today.toEpochDay() * 86_400L - offset
        val hours = ArrayList<LightWindow.Hour>()
        var morningCloud = 0.0; var mc = 0
        for (i in 0 until t.length()) {
            val ts = t.getLong(i)
            if (ts < dayStart || ts >= dayStart + 86_400L) continue
            val v = if (uv.isNull(i)) 0.0 else uv.getDouble(i)
            hours += LightWindow.Hour(ts, v.coerceAtLeast(0.0))
            val localHour = ((ts - dayStart) / 3600L).toInt()
            if (cloud != null && !cloud.isNull(i) && localHour in 6..9) { morningCloud += cloud.getDouble(i); mc++ }
        }
        if (hours.size < 12) return@runCatching null
        val daily = o.optJSONObject("daily")
        var rise: Long? = null; var set: Long? = null
        daily?.optJSONArray("sunrise")?.let { a -> for (i in 0 until a.length()) { val v = a.getLong(i); if (v in dayStart until dayStart + 86_400L) rise = v } }
        daily?.optJSONArray("sunset")?.let { a -> for (i in 0 until a.length()) { val v = a.getLong(i); if (v in dayStart until dayStart + 86_400L) set = v } }
        Forecast(hours, rise, set, mc > 0 && morningCloud / mc >= 70.0, fromCache)
    }.getOrNull()
}
