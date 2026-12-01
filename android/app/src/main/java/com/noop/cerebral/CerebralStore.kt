package com.noop.cerebral

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/**
 * Fork: local storage for the Cerebral tab (checklist ticks, desk-reset counts, symptoms, the user's own
 * checklist items). Android only, in its own SharedPreferences file; nothing leaves the phone. Every write
 * bumps [changes] so the tab, the Today headline and the coach re-read the same state.
 *
 * Water, protein, workouts, sleep and the stand-up check are NOT stored here: they are read from where
 * they already live (Nutrition, Workouts, the band, the Lab Book), so a fact is never kept twice.
 */
object CerebralStore {

    val changes = MutableStateFlow(0)

    private const val FILE = "noop_cerebral"
    private const val KEY_TICKS = "ticks"
    private const val KEY_SYMPTOMS = "symptoms"
    private const val KEY_HIDDEN = "hidden"
    private const val KEY_CUSTOM = "custom"
    private const val KEY_START = "startDay"
    private const val TICK_RETENTION_DAYS = 400L

    private fun prefs(ctx: Context): SharedPreferences = ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private fun bump() { changes.value += 1 }

    fun zone(): ZoneId = ZoneId.systemDefault()
    fun todayKey(): String = LocalDate.now(zone()).toString()
    fun dayKey(ts: Long): String = Instant.ofEpochSecond(ts).atZone(zone()).toLocalDate().toString()

    // ---------------------------------------------------------------- start day

    /** The first day the tab was used. Days before it are left out of the rolling score. */
    fun startDay(ctx: Context): String {
        val p = prefs(ctx)
        p.getString(KEY_START, null)?.let { return it }
        val today = todayKey()
        p.edit().putString(KEY_START, today).apply()
        return today
    }

    /** Move the start day earlier when something is logged for an earlier day. */
    private fun extendStart(ctx: Context, day: String) {
        val cur = startDay(ctx)
        if (day < cur) prefs(ctx).edit().putString(KEY_START, day).apply()
    }

    // ---------------------------------------------------------------- checklist items

    fun hiddenIds(ctx: Context): Set<String> =
        prefs(ctx).getString(KEY_HIDDEN, "").orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    fun setHidden(ctx: Context, id: String, hidden: Boolean) {
        val s = hiddenIds(ctx).toMutableSet()
        if (hidden) s += id else s -= id
        prefs(ctx).edit().putString(KEY_HIDDEN, s.joinToString(",")).apply()
        bump()
    }

    fun customHabits(ctx: Context): List<CerebralHabit> = runCatching {
        val arr = JSONArray(prefs(ctx).getString(KEY_CUSTOM, "[]"))
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            CerebralHabit(
                id = o.optString("id").ifBlank { return@mapNotNull null },
                label = o.optString("label").ifBlank { return@mapNotNull null },
                group = runCatching { HabitGroup.valueOf(o.optString("group")) }.getOrDefault(HabitGroup.DAYTIME),
                weight = o.optInt("weight", 1).coerceIn(1, 3),
                custom = true,
            )
        }
    }.getOrDefault(emptyList())

    fun addCustomHabit(ctx: Context, label: String, group: HabitGroup, weight: Int): CerebralHabit? {
        val name = label.trim().take(60).ifBlank { return null }
        val h = CerebralHabit("c_" + UUID.randomUUID().toString().take(8), name, group, weight.coerceIn(1, 3), custom = true)
        val arr = JSONArray()
        (customHabits(ctx) + h).forEach {
            arr.put(JSONObject().put("id", it.id).put("label", it.label).put("group", it.group.name).put("weight", it.weight))
        }
        prefs(ctx).edit().putString(KEY_CUSTOM, arr.toString()).apply()
        bump()
        return h
    }

    fun deleteCustomHabit(ctx: Context, id: String) {
        val arr = JSONArray()
        customHabits(ctx).filter { it.id != id }.forEach {
            arr.put(JSONObject().put("id", it.id).put("label", it.label).put("group", it.group.name).put("weight", it.weight))
        }
        prefs(ctx).edit().putString(KEY_CUSTOM, arr.toString()).apply()
        bump()
    }

    /** Every item, built-in and custom, hidden ones included (the editor shows them). */
    fun allHabits(ctx: Context): List<CerebralHabit> = CerebralHabit.BUILT_IN + customHabits(ctx)

    /** The items that count today: hidden ones left out. */
    fun activeHabits(ctx: Context): List<CerebralHabit> {
        val hidden = hiddenIds(ctx)
        return allHabits(ctx).filter { it.id !in hidden }
    }

    fun habitById(ctx: Context, id: String): CerebralHabit? {
        val key = id.trim().lowercase()
        return allHabits(ctx).firstOrNull { it.id == key || it.label.lowercase() == key }
    }

    // ---------------------------------------------------------------- ticks

    private fun ticksJson(ctx: Context): JSONObject = runCatching { JSONObject(prefs(ctx).getString(KEY_TICKS, "{}")) }.getOrDefault(JSONObject())

    private fun saveTicks(ctx: Context, o: JSONObject) {
        val cutoff = LocalDate.now(zone()).minusDays(TICK_RETENTION_DAYS).toString()
        o.keys().asSequence().toList().filter { it < cutoff }.forEach { o.remove(it) }
        prefs(ctx).edit().putString(KEY_TICKS, o.toString()).apply()
        bump()
    }

    /** Stored values for [day]: 1 for a ticked item, the count for a counter. */
    fun ticks(ctx: Context, day: String): Map<String, Int> {
        val d = ticksJson(ctx).optJSONObject(day) ?: return emptyMap()
        return d.keys().asSequence().associateWith { d.optInt(it, 0) }.filterValues { it > 0 }
    }

    fun setTick(ctx: Context, day: String, habitId: String, done: Boolean) {
        val o = ticksJson(ctx)
        val d = o.optJSONObject(day) ?: JSONObject()
        if (done) d.put(habitId, 1) else d.remove(habitId)
        o.put(day, d)
        extendStart(ctx, day)
        saveTicks(ctx, o)
    }

    fun setCount(ctx: Context, day: String, habitId: String, count: Int) {
        val o = ticksJson(ctx)
        val d = o.optJSONObject(day) ?: JSONObject()
        if (count <= 0) d.remove(habitId) else d.put(habitId, count.coerceAtMost(99))
        o.put(day, d)
        extendStart(ctx, day)
        saveTicks(ctx, o)
    }

    fun addCount(ctx: Context, day: String, habitId: String, delta: Int): Int {
        val now = (ticks(ctx, day)[habitId] ?: 0) + delta
        setCount(ctx, day, habitId, now)
        return now.coerceIn(0, 99)
    }

    // ---------------------------------------------------------------- automatic desk resets

    private const val KEY_DESK_AUTO = "deskAuto"
    private const val KEY_DESK_SIT_MIN = "deskSitMin"
    private const val KEY_DESK_LAST_BUZZ = "deskLastBuzz"
    private const val KEY_DESK_LAST_WALK = "deskLastWalk"
    private const val KEY_DESK_AUTO_TODAY = "deskAutoCounts"
    private const val KEY_DESK_LAST_BUZZ_INFO = "deskLastBuzzInfo"

    /** Automatic desk resets: walks after sitting counted from the band. On by default. The buzz has its own switch. */
    fun deskAutoEnabled(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_DESK_AUTO, true)
    fun setDeskAutoEnabled(ctx: Context, on: Boolean) { prefs(ctx).edit().putBoolean(KEY_DESK_AUTO, on).apply(); bump() }

    private const val KEY_DESK_BUZZ = "deskBuzz"

    /** The stand-up buzz on its own (Settings and the checklist editor). Off keeps the counting. On by default. */
    fun deskBuzzEnabled(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_DESK_BUZZ, true)
    fun setDeskBuzzEnabled(ctx: Context, on: Boolean) { prefs(ctx).edit().putBoolean(KEY_DESK_BUZZ, on).apply(); bump() }

    /** Minutes of sitting before the band buzzes. */
    fun deskSitMinutes(ctx: Context): Int = prefs(ctx).getInt(KEY_DESK_SIT_MIN, 45).coerceIn(30, 120)
    fun setDeskSitMinutes(ctx: Context, min: Int) { prefs(ctx).edit().putInt(KEY_DESK_SIT_MIN, min.coerceIn(30, 120)).apply(); bump() }

    fun deskState(ctx: Context): DeskResetEngine.State = DeskResetEngine.State(
        lastBuzzAt = prefs(ctx).getLong(KEY_DESK_LAST_BUZZ, 0L),
        lastCountedWalkStart = prefs(ctx).getLong(KEY_DESK_LAST_WALK, 0L),
    )

    fun saveDeskState(ctx: Context, s: DeskResetEngine.State) {
        prefs(ctx).edit().putLong(KEY_DESK_LAST_BUZZ, s.lastBuzzAt).putLong(KEY_DESK_LAST_WALK, s.lastCountedWalkStart).apply()
    }

    /** Add one automatically counted desk reset for the day of [walkStart]; also kept apart so the tab can say how many were automatic. */
    fun addAutoDeskReset(ctx: Context, walkStart: Long) {
        val day = dayKey(walkStart)
        val o = runCatching { JSONObject(prefs(ctx).getString(KEY_DESK_AUTO_TODAY, "{}")) }.getOrDefault(JSONObject())
        val cutoff = LocalDate.now(zone()).minusDays(14).toString()
        o.keys().asSequence().toList().filter { it < cutoff }.forEach { o.remove(it) }
        o.put(day, o.optInt(day, 0) + 1)
        prefs(ctx).edit().putString(KEY_DESK_AUTO_TODAY, o.toString()).apply()
        addCount(ctx, day, "desk_resets", 1)
    }

    /** How many of [day]'s desk resets were counted automatically. */
    fun autoDeskResets(ctx: Context, day: String): Int =
        runCatching { JSONObject(prefs(ctx).getString(KEY_DESK_AUTO_TODAY, "{}")).optInt(day, 0) }.getOrDefault(0)

    fun setLastDeskBuzz(ctx: Context, ts: Long) { prefs(ctx).edit().putLong(KEY_DESK_LAST_BUZZ_INFO, ts).apply(); bump() }
    fun lastDeskBuzz(ctx: Context): Long = prefs(ctx).getLong(KEY_DESK_LAST_BUZZ_INFO, 0L)

    // ---------------------------------------------------------------- symptoms

    private fun symptomFrom(o: JSONObject): CerebralSymptom? {
        val ts = o.optLong("ts", Long.MIN_VALUE).takeIf { it != Long.MIN_VALUE } ?: return null
        return CerebralSymptom(
            id = o.optString("id").ifBlank { return null },
            ts = ts,
            day = o.optString("day").ifBlank { dayKey(ts) },
            type = SymptomType.fromKey(o.optString("type")) ?: SymptomType.OTHER,
            severity = o.optInt("severity", 2).coerceIn(1, 5),
            trigger = o.optString("trigger").takeIf { it.isNotBlank() }?.let { SymptomTrigger.fromKey(it) },
            note = o.optString("note").takeIf { it.isNotBlank() },
            customName = o.optString("customName").takeIf { it.isNotBlank() },
            hrBpm = if (o.has("hr") && !o.isNull("hr")) o.optDouble("hr").takeIf { it.isFinite() } else null,
        )
    }

    private fun symptomJson(s: CerebralSymptom): JSONObject = JSONObject()
        .put("id", s.id).put("ts", s.ts).put("day", s.day).put("type", s.type.key).put("severity", s.severity)
        .apply {
            s.trigger?.let { put("trigger", it.key) }
            s.note?.let { put("note", it) }
            s.customName?.let { put("customName", it) }
            s.hrBpm?.let { put("hr", it) }
        }

    fun allSymptoms(ctx: Context): List<CerebralSymptom> = runCatching {
        val arr = JSONArray(prefs(ctx).getString(KEY_SYMPTOMS, "[]"))
        (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(::symptomFrom) }
    }.getOrDefault(emptyList()).sortedByDescending { it.ts }

    fun symptomsBetween(ctx: Context, fromDay: String, toDay: String): List<CerebralSymptom> =
        allSymptoms(ctx).filter { it.day in fromDay..toDay }

    private fun saveSymptoms(ctx: Context, list: List<CerebralSymptom>) {
        val arr = JSONArray()
        list.sortedBy { it.ts }.forEach { arr.put(symptomJson(it)) }
        prefs(ctx).edit().putString(KEY_SYMPTOMS, arr.toString()).apply()
        bump()
    }

    fun newSymptom(
        ts: Long,
        type: SymptomType,
        severity: Int,
        trigger: SymptomTrigger? = null,
        note: String? = null,
        customName: String? = null,
        hrBpm: Double? = null,
    ) = CerebralSymptom(
        id = UUID.randomUUID().toString(), ts = ts, day = dayKey(ts), type = type, severity = severity.coerceIn(1, 5),
        trigger = trigger, note = note?.trim()?.take(300)?.takeIf { it.isNotEmpty() },
        customName = customName?.trim()?.take(60)?.takeIf { it.isNotEmpty() }, hrBpm = hrBpm,
    )

    fun addSymptom(ctx: Context, s: CerebralSymptom): CerebralSymptom {
        saveSymptoms(ctx, allSymptoms(ctx).filter { it.id != s.id } + s)
        extendStart(ctx, s.day)
        return s
    }

    fun updateSymptom(ctx: Context, s: CerebralSymptom) {
        val fixed = s.copy(day = dayKey(s.ts))
        saveSymptoms(ctx, allSymptoms(ctx).map { if (it.id == s.id) fixed else it })
    }

    fun deleteSymptom(ctx: Context, id: String): CerebralSymptom? {
        val all = allSymptoms(ctx)
        val old = all.firstOrNull { it.id == id } ?: return null
        saveSymptoms(ctx, all.filter { it.id != id })
        return old
    }
}
