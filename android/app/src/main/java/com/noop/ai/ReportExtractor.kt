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

    private fun keyLines(keys: List<String>): String = keys.joinToString("\n") { k ->
        val d = MarkerCatalog.definition(k)
        "- $k: ${d?.displayName ?: k} (NOOP stores it in ${LabUnits.CANONICAL[k] ?: d?.canonicalUnit ?: "the report's unit"})"
    }

    private fun system(kind: Kind): String {
        val what = if (kind == Kind.BLOOD) "a blood test (lab) report" else "a smart body-composition scale report"
        return """
You read $what for NOOP, a private health app, and record every measured value with the record_report tool. You never interpret or diagnose.

Rules
- Map each value to one of these keys when it clearly is that marker:
${keyLines(keysFor(kind))}
${rules()}
""".trim()
    }

    /**
     * Fork: the Coach's paperclip. The file may be a blood test, a scale report, or anything else, so the
     * model names the kind first and reads values only for the two report kinds.
     */
    private fun autoSystem(): String = """
You read a file for NOOP, a private health app. First decide what it is and set report_kind:
- "blood": a blood test or lab report.
- "scale": a smart body-composition scale report, or a body-composition scan summary (InBody, DEXA and similar).
- "other": anything else (a meal, a prescription, a letter, a screenshot of something else).
For "other", call record_report with an empty values list and a one-line description of the file in note. Don't read values from it.
For "blood" or "scale", record every measured value with the record_report tool. You never interpret or diagnose.

Rules
- Blood test keys, when a value clearly is that marker:
${keyLines(BLOOD_KEYS)}
- Smart-scale keys, when a value clearly is that marker:
${keyLines(SCALE_KEYS)}
${rules()}
""".trim()

    private fun rules(): String = """
- Copy each value exactly as printed, with the unit exactly as printed. Do not convert units yourself; the app converts.
- Anything else that is a measured number: use key "custom:" plus a short snake_case name (for example custom:esr, custom:standard_weight). Skip names, patient details, barcodes, adverts and scores that are only labels (for example "Overweight").
- Lymphocytes: a percentage goes to lymphocyte_pct, an absolute count to lymphocytes_abs. hs-CRP and CRP both go to crp.
- If a value is printed as "<0.2" or similar, put 0.2 in value and "<0.2" in value_text.
- Smart scales: "Moisture" or "Body water" is body_water; "Muscle rate" is muscle_rate; "Lean body mass" or "fat-free mass" is lean_mass; "Visceral fat index/level/rating" is visceral_fat; "Body age" printed by the scale is metabolic_age.
- reference: the reference range printed next to the value, if any.
- report_date: the date the sample was collected or the measurement taken (YYYY-MM-DD), empty if not printed. report_time HH:mm if printed.
- If the image is not a report of this kind or is unreadable, call the tool with an empty values list and say why in note.
""".trim()

    private fun tool(auto: Boolean = false): JSONArray {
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
            .put("note", str("Anything the user should know, e.g. unreadable parts; else empty"))
            .apply {
                if (auto) put("report_kind", JSONObject().put("type", "string")
                    .put("enum", JSONArray().put("blood").put("scale").put("other"))
                    .put("description", "What the file is"))
            })
            .put("required", JSONArray().put("report_date").put("values").apply { if (auto) put("report_kind") })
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

    /** What the Coach's paperclip found: a report to review ([result]), or another file to attach to the chat. */
    class AutoOutcome(
        val result: Result?,
        val name: String,
        val note: String?,
        val image: Pair<ByteArray, android.graphics.Bitmap>?,
        val file: NutritionCoach.CoachFile?,
    )

    /** The report kind the model named, or null for anything that is not a blood or scale report. */
    fun kindOf(inp: JSONObject): Kind? = when (inp.optString("report_kind").trim().lowercase(Locale.US)) {
        "blood" -> Kind.BLOOD
        "scale" -> Kind.SCALE
        else -> null
    }

    /** Largest PDF or text file the Coach will send (base64 grows it by a third; the API caps a request at 32 MB). */
    const val MAX_FILE_BYTES = 15_000_000

    private fun displayName(ctx: Context, uri: Uri): String = runCatching {
        ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "file"

    /**
     * Fork: read any file the user attached in the Coach. A blood or scale report comes back as review drafts,
     * exactly like the Lab Book upload; anything else comes back ready to attach to the next chat message.
     */
    suspend fun extractAuto(ctx: Context, uri: Uri): AutoOutcome = withContext(Dispatchers.IO) {
        val key = NutritionStore.anthropicKey(ctx)
        if (key.isNullOrBlank()) throw Exception("Add your Anthropic API key first (Coach key and model).")
        val name = displayName(ctx, uri)
        val lower = name.lowercase(Locale.US)
        val type = ctx.contentResolver.getType(uri).orEmpty()
        val reportId = UUID.randomUUID().toString().take(12)
        var image: Pair<ByteArray, android.graphics.Bitmap>? = null
        var file: NutritionCoach.CoachFile? = null
        val block: JSONObject = when {
            type == "application/pdf" || lower.endsWith(".pdf") -> {
                val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw Exception("Couldn't open that file.")
                if (bytes.size > MAX_FILE_BYTES) throw Exception("That PDF is over 15 MB. Try a smaller export or a photo of the page.")
                val f = NutritionCoach.CoachFile(name, "application/pdf", bytes)
                file = f
                NutritionCoach.documentBlock(f)
            }
            type.startsWith("text/") || lower.endsWith(".txt") || lower.endsWith(".csv") || lower.endsWith(".md") -> {
                val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw Exception("Couldn't open that file.")
                if (bytes.size > 2_000_000) throw Exception("That text file is over 2 MB. Try a shorter one.")
                val f = NutritionCoach.CoachFile(name, "text/plain", bytes)
                file = f
                NutritionCoach.documentBlock(f)
            }
            type.startsWith("image/") || type.isEmpty() -> {
                val img = NutritionCoach.prepareImage(ctx, uri) ?: throw Exception("Couldn't read that image. Try a clearer photo or a PDF.")
                image = img
                JSONObject().put("type", "image").put("source", JSONObject()
                    .put("type", "base64").put("media_type", "image/jpeg").put("data", Base64.encodeToString(img.first, Base64.NO_WRAP)))
            }
            else -> throw Exception("The coach can read photos, PDFs and text files. That kind of file isn't supported.")
        }
        val content = JSONArray().put(block)
            .put(JSONObject().put("type", "text").put("text", "What is this file? If it is a blood test or smart-scale report, record every value."))
        val messages = JSONArray().put(JSONObject().put("role", "user").put("content", content))
        val resp = NutritionCoach.call(key, NutritionStore.coachModel(ctx), messages, autoSystem(), tool(auto = true))
        if (resp.optString("stop_reason") == "refusal") throw Exception("The AI declined to read that file.")
        val blocks = resp.optJSONArray("content") ?: JSONArray()
        var input: JSONObject? = null
        for (i in 0 until blocks.length()) {
            val b = blocks.optJSONObject(i) ?: continue
            if (b.optString("type") == "tool_use" && b.optString("name") == "record_report") input = b.optJSONObject("input")
        }
        val kind = input?.let { kindOf(it) }
        if (input == null || kind == null) {
            return@withContext AutoOutcome(null, name, input?.optString("note")?.trim()?.takeIf { it.isNotEmpty() }, image, file)
        }
        // A report: keep the original next to the Lab Book's other report files, as the Lab Book upload does.
        val img = image
        val f = file
        if (img != null) ReportFiles.save(ctx, reportId, "jpg", img.first)
        else if (f != null) ReportFiles.save(ctx, reportId, if (f.mime == "application/pdf") "pdf" else "txt", f.bytes)
        AutoOutcome(parse(reportId, kind, input), name, null, image, file)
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

    /**
     * Fork: the message the Coach is sent after a report it read has been saved: what was saved, so it can
     * give a short read without asking for the values again.
     */
    fun coachMessage(kind: Kind, day: LocalDate, rows: List<com.noop.data.LabMarkerRow>, skipped: Int): String {
        val lines = rows.joinToString("\n") { r ->
            val name = MarkerCatalog.definition(r.markerKey)?.displayName ?: r.markerKey.replace('_', ' ')
            val v = r.value?.let { fmt(it) } ?: r.valueText ?: "-"
            "- $name: ${"$v ${r.unit}".trim()}" + (r.referenceText?.let { " (range $it)" } ?: "")
        }
        val again = if (skipped > 0) " ($skipped more were already saved from an earlier upload)" else ""
        return "[Report saved to Lab Book] My ${kind.label.lowercase(Locale.US)} report from $day: ${rows.size} values saved$again.\n" +
            "$lines\nGive me a short read of what stands out."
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
