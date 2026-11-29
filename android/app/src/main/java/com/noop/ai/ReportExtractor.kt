package com.noop.ai

import android.content.Context
import android.net.Uri
import android.util.Base64
import com.noop.analytics.LabMarkerCategory
import com.noop.analytics.LabUnits
import com.noop.analytics.MarkerCatalog
import com.noop.nutrition.NutritionCoach
import com.noop.nutrition.NutritionStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale
import java.util.UUID

/**
 * Fork: reads a blood-test report or a smart-scale report (photo or PDF) with Claude and turns it into
 * Lab Book values. Nothing is saved here: the caller shows the values for review first.
 */
object ReportExtractor {

    enum class Kind(val label: String, val category: LabMarkerCategory, val sourcePrefix: String) {
        BLOOD("Blood test", LabMarkerCategory.BLOOD_PANEL, "ai-blood"),
        SCALE("Smart scale", LabMarkerCategory.BODY_MEASUREMENT, "ai-scale"),
    }

    /** One value read off the report, editable in the review screen. */
    data class Draft(
        val key: String,
        val name: String,
        val value: Double?,
        val valueText: String?,
        val unit: String,
        val reportValue: String,
        val referenceText: String?,
        /** True when the report's unit couldn't be converted to NOOP's unit for this marker. */
        val unitProblem: Boolean = false,
        val include: Boolean = true,
        val known: Boolean = true,
    )

    data class Result(val reportId: String, val kind: Kind, val day: LocalDate?, val time: LocalTime?, val drafts: List<Draft>, val note: String?)

    private val BLOOD_KEYS = listOf(
        "total_cholesterol", "ldl", "hdl", "triglycerides", "apob", "fasting_glucose", "hba1c", "insulin", "ferritin", "iron",
        "transferrin_saturation", "haemoglobin", "haematocrit", "rbc", "mcv", "rdw", "wbc", "lymphocyte_pct", "lymphocytes_abs",
        "platelets", "vitamin_d", "vitamin_b12", "folate", "tsh", "free_t4", "crp", "egfr", "creatinine", "urea", "uric_acid",
        "albumin", "alp", "alt", "ast", "ggt", "sodium", "potassium", "calcium", "magnesium", "testosterone", "cortisol",
    )
    private val SCALE_KEYS = listOf(
        "weight", "bmi", "body_fat", "fat_mass", "muscle_mass", "muscle_rate", "skeletal_muscle_pct", "lean_mass", "body_water",
        "protein_mass", "protein_pct", "bone_mass", "bmr", "visceral_fat", "subcutaneous_fat", "metabolic_age", "waist",
    )

    private fun keysFor(kind: Kind) = if (kind == Kind.BLOOD) BLOOD_KEYS else SCALE_KEYS

    private fun system(kind: Kind): String {
        val keyLines = keysFor(kind).joinToString("\n") { k ->
            val d = MarkerCatalog.definition(k)
            "- $k: ${d?.displayName ?: k} (NOOP stores it in ${LabUnits.CANONICAL[k] ?: d?.canonicalUnit ?: "the report's unit"})"
        }
        val what = if (kind == Kind.BLOOD) "a blood test (lab) report" else "a smart body-composition scale report"
        return """
You read $what for NOOP, a private health app, and record every measured value with the record_report tool. You never interpret or diagnose.

Rules
- Copy each value exactly as printed, with the unit exactly as printed. Do not convert units yourself; the app converts.
- Map each value to one of these keys when it clearly is that marker:
$keyLines
- Anything else that is a measured number: use key "custom:" plus a short snake_case name (for example custom:esr, custom:standard_weight). Skip names, patient details, barcodes, adverts and scores that are only labels (for example "Overweight").
- Lymphocytes: a percentage goes to lymphocyte_pct, an absolute count to lymphocytes_abs. hs-CRP and CRP both go to crp.
- If a value is printed as "<0.2" or similar, put 0.2 in value and "<0.2" in value_text.
- Smart scales: "Moisture" or "Body water" is body_water; "Muscle rate" is muscle_rate; "Lean body mass" or "fat-free mass" is lean_mass; "Visceral fat index/level/rating" is visceral_fat; "Body age" printed by the scale is metabolic_age.
- reference: the reference range printed next to the value, if any.
- report_date: the date the sample was collected or the measurement taken (YYYY-MM-DD), empty if not printed. report_time HH:mm if printed.
- If the image is not a report of this kind or is unreadable, call the tool with an empty values list and say why in note.
""".trim()
    }

    private fun tool(): JSONArray {
        fun str(desc: String) = JSONObject().put("type", "string").put("description", desc)
        val item = JSONObject().put("type", "object").put("properties", JSONObject()
            .put("key", str("A key from the list, or custom:snake_case_name"))
            .put("name", str("The marker name as printed"))
            .put("value", JSONObject().put("type", "number").put("description", "The number as printed; omit if the value is not a number"))
            .put("value_text", str("The value as printed if it is not a plain number (e.g. <0.2, Negative); else empty"))
            .put("unit", str("Unit exactly as printed; empty if none"))
            .put("reference", str("Reference range as printed; empty if none")))
            .put("required", JSONArray().put("key").put("name").put("unit"))
        val schema = JSONObject().put("type", "object").put("properties", JSONObject()
            .put("report_date", str("YYYY-MM-DD or empty"))
            .put("report_time", str("HH:mm or empty"))
            .put("values", JSONObject().put("type", "array").put("items", item))
            .put("note", str("Anything the user should know, e.g. unreadable parts; else empty")))
            .put("required", JSONArray().put("report_date").put("values"))
        return JSONArray().put(JSONObject().put("name", "record_report")
            .put("description", "Record every measured value read from the report.")
            .put("input_schema", schema))
    }

    private fun mimeOf(ctx: Context, uri: Uri): String =
        ctx.contentResolver.getType(uri) ?: when {
            uri.toString().lowercase(Locale.US).endsWith(".pdf") -> "application/pdf"
            else -> "image/jpeg"
        }

    /** Read [uri], send it to Claude, return drafts for review. Throws with a plain-language message on failure. */
    suspend fun extract(ctx: Context, uri: Uri, kind: Kind): Result = withContext(Dispatchers.IO) {
        val key = NutritionStore.anthropicKey(ctx)
        if (key.isNullOrBlank()) throw Exception("Add your Anthropic API key in Coach settings first. The report is read by the same AI coach.")
        val mime = mimeOf(ctx, uri)
        val reportId = UUID.randomUUID().toString().take(12)
        val content = JSONArray()
        if (mime == "application/pdf") {
            val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw Exception("Couldn't open that file.")
            if (bytes.size > 25_000_000) throw Exception("That PDF is over 25 MB. Try a smaller export or a photo of the page.")
            ReportFiles.save(ctx, reportId, "pdf", bytes)
            content.put(JSONObject().put("type", "document").put("source", JSONObject()
                .put("type", "base64").put("media_type", "application/pdf").put("data", Base64.encodeToString(bytes, Base64.NO_WRAP))))
        } else {
            val img = NutritionCoach.prepareImage(ctx, uri) ?: throw Exception("Couldn't read that image. Try a clearer photo or a PDF.")
            ReportFiles.save(ctx, reportId, "jpg", img.first)
            content.put(JSONObject().put("type", "image").put("source", JSONObject()
                .put("type", "base64").put("media_type", "image/jpeg").put("data", Base64.encodeToString(img.first, Base64.NO_WRAP))))
        }
        content.put(JSONObject().put("type", "text").put("text", "Record every value from this ${kind.label.lowercase(Locale.US)} report."))
        val messages = JSONArray().put(JSONObject().put("role", "user").put("content", content))
        val resp = NutritionCoach.call(key, NutritionStore.coachModel(ctx), messages, system(kind), tool())
        val blocks = resp.optJSONArray("content") ?: JSONArray()
        var input: JSONObject? = null
        var text = ""
        for (i in 0 until blocks.length()) {
            val b = blocks.optJSONObject(i) ?: continue
            if (b.optString("type") == "tool_use" && b.optString("name") == "record_report") input = b.optJSONObject("input")
            if (b.optString("type") == "text") text += b.optString("text")
        }
        if (resp.optString("stop_reason") == "refusal") throw Exception("The AI declined to read that file.")
        val inp = input ?: throw Exception(text.trim().ifEmpty { "The AI didn't return any values. Try a clearer photo." })
        parse(reportId, kind, inp)
    }

    /** Turn the tool input into review drafts (unit conversion, catalog names). */
    fun parse(reportId: String, kind: Kind, inp: JSONObject): Result {
        val day = runCatching { LocalDate.parse(inp.optString("report_date").trim()) }.getOrNull()
            ?.takeIf { !it.isAfter(LocalDate.now().plusDays(1)) && it.year >= 1990 }
        val time = runCatching { LocalTime.parse(inp.optString("report_time").trim()) }.getOrNull()
        val arr = inp.optJSONArray("values") ?: JSONArray()
        val seen = HashSet<String>()
        val drafts = ArrayList<Draft>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val rawKey = o.optString("key").trim()
            val name = o.optString("name").trim()
            val unit = o.optString("unit").trim()
            val v: Double? = if (o.isNull("value")) null else o.optDouble("value").takeIf { !it.isNaN() }
            val vt = o.optString("value_text").trim().takeIf { it.isNotEmpty() && it != "null" }
            val ref = o.optString("reference").trim().takeIf { it.isNotEmpty() && it != "null" }
            val snake = rawKey.removePrefix("custom:").lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), "_").trim('_')
                .ifEmpty { name.lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), "_").trim('_') }
            // Fork: fold lab spellings ("Serum Creatinine", "Alkaline Phosphatase") onto catalog keys.
            val key = if (MarkerCatalog.definition(snake) != null) snake
                else com.noop.analytics.LabAliases.canonicalKey(rawKey, name, unit) ?: snake
            val custom = MarkerCatalog.definition(key) == null
            if (key.isBlank() || !seen.add(key)) continue
            val printed = (vt ?: v?.let { fmt(it) } ?: "—") + if (unit.isNotEmpty()) " $unit" else ""
            if (custom) {
                drafts += Draft(key, name.ifEmpty { key }, v, vt, unit, printed, ref, known = false, include = v != null || vt != null)
                continue
            }
            val canonUnit = LabUnits.CANONICAL[key] ?: MarkerCatalog.definition(key)?.canonicalUnit ?: unit
            val conv = v?.let { LabUnits.toCanonical(key, it, unit) }
            drafts += Draft(
                key = key,
                name = MarkerCatalog.definition(key)?.displayName ?: name,
                value = conv ?: v,
                valueText = vt,
                unit = if (conv != null || v == null) canonUnit else unit,
                reportValue = printed,
                referenceText = ref,
                unitProblem = v != null && conv == null,
                include = (v != null || vt != null),
            )
        }
        return Result(reportId, kind, day, time, drafts, inp.optString("note").trim().takeIf { it.isNotEmpty() })
    }

    private fun fmt(v: Double): String = if (v == Math.floor(v) && kotlin.math.abs(v) < 1e7) v.toLong().toString() else String.format(Locale.US, "%.2f", v).trimEnd('0').trimEnd('.')

    /** Lab Book rows for the drafts the user kept. */
    fun rows(result: Result, drafts: List<Draft>, day: LocalDate, time: LocalTime, zone: ZoneId = ZoneId.systemDefault()): List<com.noop.data.LabMarkerRow> {
        val takenAt = day.atTime(time).atZone(zone).toEpochSecond()
        return drafts.filter { it.include && (it.value != null || it.valueText != null) }.map { d ->
            com.noop.data.LabMarkerRow(
                id = "${result.kind.sourcePrefix}-${result.reportId}-${d.key}",
                deviceId = "my-whoop",
                markerKey = d.key,
                category = (if (d.known) MarkerCatalog.definition(d.key)?.category ?: result.kind.category else result.kind.category).raw,
                day = day.toString(),
                takenAt = takenAt,
                value = d.value,
                valueText = d.valueText,
                unit = d.unit,
                source = "${result.kind.sourcePrefix}:${result.reportId}",
                note = if (d.unitProblem) "Unit not converted: report said ${d.reportValue}" else "From report: ${d.reportValue}",
                referenceText = d.referenceText,
            )
        }
    }
}

/** Fork: keeps the original report files (photo or PDF) next to the app's data, and a small index of reports. */
object ReportFiles {
    private fun dir(ctx: Context) = File(ctx.filesDir, "reports").apply { mkdirs() }

    fun save(ctx: Context, id: String, ext: String, bytes: ByteArray) {
        runCatching { File(dir(ctx), "$id.$ext").writeBytes(bytes) }
    }

    fun fileFor(ctx: Context, id: String): File? = dir(ctx).listFiles()?.firstOrNull { it.name.startsWith("$id.") }

    data class Entry(val id: String, val kind: String, val day: String, val savedAt: Long, val count: Int)

    private const val PREFS = "noop_reports"

    fun add(ctx: Context, e: Entry) {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val arr = runCatching { JSONArray(p.getString("index", "[]")) }.getOrDefault(JSONArray())
        arr.put(JSONObject().put("id", e.id).put("kind", e.kind).put("day", e.day).put("savedAt", e.savedAt).put("count", e.count))
        p.edit().putString("index", arr.toString()).apply()
    }

    fun all(ctx: Context): List<Entry> {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val arr = runCatching { JSONArray(p.getString("index", "[]")) }.getOrDefault(JSONArray())
        return (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let { Entry(it.optString("id"), it.optString("kind"), it.optString("day"), it.optLong("savedAt"), it.optInt("count")) }
        }.sortedByDescending { it.day }
    }

    /** Remove a file that was read but never saved (the user cancelled the review). */
    fun discard(ctx: Context, id: String) { runCatching { fileFor(ctx, id)?.delete() } }
}
