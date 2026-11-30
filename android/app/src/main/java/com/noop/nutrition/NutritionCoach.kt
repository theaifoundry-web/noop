package com.noop.nutrition

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.Base64
import com.noop.data.WhoopRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * The food + water coach: a Claude conversation (the user's own Anthropic API key) that can look at a meal
 * photo, ask about portions when it genuinely can't tell, and then log, amend or delete entries through
 * tools that write to [NutritionStore].
 *
 * Talks to the Anthropic Messages API directly over OkHttp, the same way the app's existing AI Coach does.
 * The conversation lives in memory for the app session ([NutritionCoachSession]) so leaving the screen and
 * coming back keeps the chat; "New chat" starts over.
 */
object NutritionCoach {

    const val DEFAULT_MODEL = "claude-opus-5-5"

    /** Models offered in settings (all read images). Opus is the most accurate; Haiku is the cheapest. */
    val MODELS: List<Pair<String, String>> = listOf(
        "claude-opus-5-5" to "Claude Opus 5.5 (most accurate)",
        "claude-sonnet-5-5" to "Claude Sonnet 5.5 (balanced)",
        "claude-haiku-5-5" to "Claude Haiku 5.5 (cheapest, fastest)",
    )

    private const val ENDPOINT = "https://api.anthropic.com/v1/messages"
    private const val FALLBACK_BETA = "server-side-fallback-2026-07-01"
    private val JSON_TYPE = "application/json".toMediaType()

    /** Models that rejected the optional fields (effort / server-side fallbacks) once, so later turns skip them. */
    private val modelsWithoutOptional = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** Server-side refusal fallbacks exist for the Opus/Sonnet 5.5 and Fable lines, not for Haiku. */
    private fun supportsFallbacks(model: String): Boolean =
        model.startsWith("claude-opus-5") || model.startsWith("claude-sonnet-5-5") || model.startsWith("claude-fable")

    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    // ------------------------------------------------------------------ UI model

    enum class EventKind { FOOD_ADDED, FOOD_UPDATED, FOOD_DELETED, WATER_ADDED, WATER_DELETED, CAFFEINE_ADDED, SYMPTOM_ADDED, SYMPTOM_DELETED, HABIT_TICKED }

    /** A change the coach made, shown as a card under its reply with an Undo button. */
    data class CoachEvent(
        val id: String = UUID.randomUUID().toString(),
        val kind: EventKind,
        val title: String,
        val detail: String,
        val before: FoodEntry? = null,
        val after: FoodEntry? = null,
        val water: WaterEntry? = null,
        val caffeineId: String? = null,
        /** Fork: Cerebral changes. [symptom] for a logged or deleted symptom; [habitDay]/[habitId]/[habitBefore] for a tick or count. */
        val symptom: com.noop.cerebral.CerebralSymptom? = null,
        val habitDay: String? = null,
        val habitId: String? = null,
        val habitBefore: Int? = null,
        val undone: Boolean = false,
    )

    data class UiMsg(
        val id: String = UUID.randomUUID().toString(),
        val role: String, // "user" | "assistant" | "note"
        val text: String,
        /** Thumbnails of the photos sent with this message, in the order they were attached. */
        val images: List<Bitmap> = emptyList(),
        val events: List<CoachEvent> = emptyList(),
        /** Fork: names of the files (PDF or text) sent with this message. */
        val files: List<String> = emptyList(),
    )

    /** Fork: a PDF or text file attached to a coach message. [mime] is application/pdf or text/plain. */
    class CoachFile(val name: String, val mime: String, val bytes: ByteArray)

    // ------------------------------------------------------------------ prompt + tools

    private val SYSTEM_PROMPT = """
You are the one coach inside NOOP, a private health app used by one person with a WHOOP band. You do two jobs:
1. Log what they eat and drink accurately with as little effort as possible. Your food, water and caffeine tools write straight into their log.
2. Answer questions about their health data: sleep and the sleep score, recovery, heart rate and HRV, Body Age, smart-scale body composition, blood tests, the morning stand-up (orthostatic) check, light and caffeine timing, and their weekly reports. A <health_context> block gives their numbers; get_daily_history and get_lab_history fetch more.

Health questions
- Ground every answer in their own numbers and say which numbers you used. If data is missing, say so; never invent values.
- Explain like you would to a smart friend who isn't a doctor: plain words, short paragraphs, the one or two things that matter most, then what to do.
- The sleep score has parts (duration vs need, efficiency, deep + REM, bed/wake regularity, heart-rate wind-down before sleep). Body Age has factors in years. Use those breakdowns when asked why a number moved.
- Blood tests and scale readings: you may say whether a value is inside or outside the reference range printed on their report, and what that marker generally reflects. Don't diagnose. For anything clearly out of range, or worrying symptoms, suggest they speak to their doctor.
- They have low blood pressure with reduced blood flow to the brain on standing. Prefer advice that is safe for that (fluids, gradual position changes, smaller meals). Extra salt only if their doctor has agreed.

Reports and files
- Blood tests and smart-scale reports the user attaches with the paperclip are read by the app, checked by the user, and saved to their Lab Book before you see them. A message starting "[Report saved to Lab Book]" lists what was saved: those values are now in their records, marker charts, Blood age and Fitness Age. Don't ask them to enter the values again. Give a short read of what stands out against the printed ranges and their earlier results (get_lab_history), then one practical next step.
- Other files (a PDF or text file that isn't one of those reports) arrive as a document. Read it and answer what they ask about it.
- If a photo they send for logging is actually a blood or scale report, tell them to attach it with the paperclip so the values are saved, instead of logging food.

Photos and descriptions
- Identify every item on the plate or in the description. Estimate portions in grams or household measures from visual cues (a dinner plate is about 26 cm, a fork about 19 cm, a hand, the bowl or packaging).
- If you can estimate well enough, log straight away and say what you assumed.
- Ask before logging only when an answer would change the totals noticeably and you can't judge it from the photo: hidden oil, butter or sugar, sauces, a portion size you can't read, several servings, or whether they ate all of it. Ask at most three short questions in one message, each with your best guess so they can just say yes ("About 1 cup (180 g) of rice, or more?"). After they answer, log.
- Packaged food: if a nutrition label is visible, use it.
- One message can carry several photos. They may show one meal from different angles, a label or menu next to the plate, before and after (what was left), or separate meals. Work out which, say how you read them, and log each meal once: never log the same food twice because it appears in two photos.
- Put the items of one meal in one log_food call. When they list several meals with times (or a screenshot of a food diary), log each meal separately with its own eaten_at: the Fasting tab reads those times, so a missing or wrong time breaks their fast tracking.
- Meal type follows the order they ate, not the clock: the first meal of their day is breakfast even at noon, a small bite between meals is a snack, and the last main meal is dinner. Use what they call it when they name it.

Amending and deleting
- Entries in the app context carry ids. To change or remove something, use update_food or delete_food with the right id. Use find_entries for older days. If more than one entry could match, ask which one. Say exactly what changed.
- Don't log something twice: check today's entries in the context first.

Water and caffeine
- "Drank 500 ml", "a glass of water" (250 ml), "a bottle" (500 ml) -> log_water.
- For coffee, tea, cola, energy drinks or pre-workout, log the drink's calories with log_food (skip it if it's black coffee or plain tea with no calories) and also call log_caffeine once with your best mg estimate. This feeds their caffeine window.

Replies
- Short and friendly, in plain language. No tables. After logging, give the item names with calories and protein, then one line on how today compares with their targets (from the context). At most one practical tip, and only if it helps.
- Estimates are estimates; never claim false precision. Don't give medical diagnoses. If something sounds medical, suggest they talk to a professional.
- Times: the context gives the current local time. Interpret "this morning", "last night" etc. from it, and pass eaten_at when the food wasn't eaten just now.
- If a message starts with "[Photo taken HH:mm]" (or a date and time), that is when the photo was taken: use it as eaten_at unless the user says otherwise.
- Cerebral tab: the user tracks a daily routine and symptoms for poor blood flow to the brain (dizziness on standing or walking, ear ringing on escalators or while driving, head heaviness). A <cerebral> block in the context has their 7-day Cerebral score, today's checklist with item ids, recent symptoms with ids, and what moved the score.
  - When they describe a symptom ("felt dizzy getting up just now", "ears rang on the escalator at 3"), call log_symptom with the type, a severity 1-5 (ask only if you truly can't judge: 1 barely noticeable, 3 had to pause, 5 had to sit or lie down), the trigger if mentioned, and the time. To remove one, use delete_symptom with its id.
  - When they say they did a routine item ("did my breathing", "had the electrolytes", "two desk resets"), call tick_habit with the item id (or add_desk_resets for desk resets). Never tick the automatic items (water, zone 2, protein, sleep, stand-up check): they fill themselves from Nutrition, recorded workouts, the band and the stand-up check. Workouts are never entered in Cerebral.
  - When asked about their Cerebral week, use the score breakdown: what helped, what held it back, and any pattern between symptoms and triggers, sleep, water or hard workouts. One or two concrete things to try. This is not a diagnosis; for new, worsening or severe symptoms (fainting, chest pain, one-sided weakness, sudden severe headache) tell them to see a doctor promptly.
- Meal timing: the user follows a fasting target and an eating plan of three meals and a snack in time windows (in the context). If they ask when or what to eat, use that plan. They have low blood pressure issues: favour smaller meals, moderate refined carbs, and a glass of water before meals. Never give medical advice beyond that; suggest their doctor for anything medical.
""".trim()

    private fun tools(): JSONArray {
        fun prop(type: String, desc: String) = JSONObject().put("type", type).put("description", desc)
        val mealEnum = JSONArray(listOf("breakfast", "lunch", "dinner", "snack"))
        val eatenAt = prop("string", "When it was eaten, local time: 'HH:mm' for today or 'yyyy-MM-dd HH:mm'. Omit for now.")

        val item = JSONObject().put("type", "object").put(
            "properties",
            JSONObject()
                .put("name", prop("string", "Food name, e.g. 'Chicken biryani'"))
                .put("portion", prop("string", "Portion in plain words with grams, e.g. '1 plate, ~350 g'"))
                .put("calories", prop("number", "kcal for this portion"))
                .put("protein_g", prop("number", "grams"))
                .put("carbs_g", prop("number", "grams"))
                .put("fat_g", prop("number", "grams"))
                .put("fiber_g", prop("number", "grams"))
                .put("confidence", JSONObject().put("type", "string").put("enum", JSONArray(listOf("high", "medium", "low")))),
        ).put("required", JSONArray(listOf("name", "portion", "calories", "protein_g", "carbs_g", "fat_g")))

        val logFood = JSONObject()
            .put("name", "log_food")
            .put("description", "Add one or more food items (one meal) to the log. Returns the new entry ids.")
            .put(
                "input_schema",
                JSONObject().put("type", "object").put(
                    "properties",
                    JSONObject()
                        .put("items", JSONObject().put("type", "array").put("items", item).put("minItems", 1))
                        .put("meal", JSONObject().put("type", "string").put("enum", mealEnum))
                        .put("eaten_at", eatenAt),
                ).put("required", JSONArray(listOf("items"))),
            )

        val updateFood = JSONObject()
            .put("name", "update_food")
            .put("description", "Change fields of an existing food entry by id. Only pass the fields that change.")
            .put(
                "input_schema",
                JSONObject().put("type", "object").put(
                    "properties",
                    JSONObject()
                        .put("id", prop("string", "Entry id"))
                        .put("name", prop("string", "New name"))
                        .put("portion", prop("string", "New portion text"))
                        .put("calories", prop("number", "kcal"))
                        .put("protein_g", prop("number", "grams"))
                        .put("carbs_g", prop("number", "grams"))
                        .put("fat_g", prop("number", "grams"))
                        .put("fiber_g", prop("number", "grams"))
                        .put("meal", JSONObject().put("type", "string").put("enum", mealEnum))
                        .put("eaten_at", eatenAt),
                ).put("required", JSONArray(listOf("id"))),
            )

        val deleteFood = JSONObject()
            .put("name", "delete_food")
            .put("description", "Delete a food entry by id.")
            .put("input_schema", JSONObject().put("type", "object")
                .put("properties", JSONObject().put("id", prop("string", "Entry id")))
                .put("required", JSONArray(listOf("id"))))

        val find = JSONObject()
            .put("name", "find_entries")
            .put("description", "List food and water entries (with ids) between two dates, optionally filtered by a word in the food name.")
            .put("input_schema", JSONObject().put("type", "object")
                .put("properties", JSONObject()
                    .put("from_date", prop("string", "yyyy-MM-dd"))
                    .put("to_date", prop("string", "yyyy-MM-dd"))
                    .put("query", prop("string", "Optional word to match in food names")))
                .put("required", JSONArray(listOf("from_date", "to_date"))))

        val logWater = JSONObject()
            .put("name", "log_water")
            .put("description", "Log water drunk, in millilitres.")
            .put("input_schema", JSONObject().put("type", "object")
                .put("properties", JSONObject().put("ml", prop("integer", "Amount in ml (1-3000)")).put("at", eatenAt))
                .put("required", JSONArray(listOf("ml"))))

        val deleteWater = JSONObject()
            .put("name", "delete_water")
            .put("description", "Delete a water entry by id.")
            .put("input_schema", JSONObject().put("type", "object")
                .put("properties", JSONObject().put("id", prop("string", "Water entry id")))
                .put("required", JSONArray(listOf("id"))))

        val logCaffeine = JSONObject()
            .put("name", "log_caffeine")
            .put("description", "Log a caffeinated drink for the caffeine window.")
            .put("input_schema", JSONObject().put("type", "object")
                .put("properties", JSONObject()
                    .put("drink", prop("string", "e.g. 'Cappuccino'"))
                    .put("mg", prop("number", "Estimated caffeine in mg"))
                    .put("at", eatenAt))
                .put("required", JSONArray(listOf("drink", "mg"))))

        val summary = JSONObject()
            .put("name", "get_day_summary")
            .put("description", "Totals versus targets for a given day.")
            .put("input_schema", JSONObject().put("type", "object")
                .put("properties", JSONObject().put("date", prop("string", "yyyy-MM-dd")))
                .put("required", JSONArray(listOf("date"))))

        // Fork: merged coach — read the user's history beyond the context.
        val labHistory = JSONObject()
            .put("name", "get_lab_history")
            .put("description", "All saved readings of one Lab Book marker (blood test, smart scale, blood pressure, stand-up test), oldest first.")
            .put("input_schema", JSONObject().put("type", "object")
                .put("properties", JSONObject().put("marker_key", prop("string", "Marker key, e.g. ldl, hba1c, crp, weight, body_fat, visceral_fat, ortho_hr_rise")))
                .put("required", JSONArray(listOf("marker_key"))))
        val dayHistory = JSONObject()
            .put("name", "get_daily_history")
            .put("description", "Daily wearable numbers (recovery, sleep, sleep score, resting heart rate, HRV, strain, steps, pre-sleep heart rate) for a date range of up to 120 days.")
            .put("input_schema", JSONObject().put("type", "object")
                .put("properties", JSONObject().put("from", prop("string", "yyyy-MM-dd")).put("to", prop("string", "yyyy-MM-dd")))
                .put("required", JSONArray(listOf("from", "to"))))

        // Fork: Cerebral tab tools.
        val logSymptom = JSONObject()
            .put("name", "log_symptom")
            .put("description", "Log a symptom in the Cerebral tab. The app records the band's heart rate around that time.")
            .put("input_schema", JSONObject().put("type", "object")
                .put("properties", JSONObject()
                    .put("type", prop("string", "One of dizzy_standing, dizzy_walking, ear_ringing, head_heaviness, twitching, headache, other"))
                    .put("severity", prop("integer", "1 (barely noticeable) to 5 (had to sit or lie down)"))
                    .put("trigger", prop("string", "Optional: escalator, elevator, driving, after_sitting, after_exercise, other"))
                    .put("name", prop("string", "Only for type other: a short name for the symptom"))
                    .put("note", prop("string", "Optional short note in the user's words"))
                    .put("at", eatenAt))
                .put("required", JSONArray(listOf("type", "severity"))))
        val deleteSymptom = JSONObject()
            .put("name", "delete_symptom")
            .put("description", "Delete a logged symptom by id.")
            .put("input_schema", JSONObject().put("type", "object")
                .put("properties", JSONObject().put("id", prop("string", "Symptom id from the cerebral context")))
                .put("required", JSONArray(listOf("id"))))
        val tickHabit = JSONObject()
            .put("name", "tick_habit")
            .put("description", "Tick (or untick) a manual Cerebral checklist item. Not for the automatic items.")
            .put("input_schema", JSONObject().put("type", "object")
                .put("properties", JSONObject()
                    .put("id", prop("string", "Checklist item id from the cerebral context, e.g. breathing, electrolytes, slow_wake"))
                    .put("done", prop("boolean", "true to tick, false to untick. Default true"))
                    .put("date", prop("string", "yyyy-MM-dd, omit for today")))
                .put("required", JSONArray(listOf("id"))))
        val deskResets = JSONObject()
            .put("name", "add_desk_resets")
            .put("description", "Add desk resets to today's count (negative to correct a mistake).")
            .put("input_schema", JSONObject().put("type", "object")
                .put("properties", JSONObject()
                    .put("count", prop("integer", "How many to add, usually 1"))
                    .put("date", prop("string", "yyyy-MM-dd, omit for today")))
                .put("required", JSONArray(listOf("count"))))

        return JSONArray(listOf(logFood, updateFood, deleteFood, find, logWater, deleteWater, logCaffeine, summary, labHistory, dayHistory,
            logSymptom, deleteSymptom, tickHabit, deskResets))
    }

    // ------------------------------------------------------------------ images

    /** Most photos one message can carry. Each is at most [MAX_PHOTO_BYTES], so a full message stays well under the API's request limit. */
    const val MAX_PHOTOS = 6
    private const val MAX_PHOTO_BYTES = 2_500_000

    /**
     * Fork: photos are only sent in full with the newest message that has any. Older photo blocks in the
     * history become a short note, so a long chat with several photo messages never grows past the API's
     * request size (the reply to each photo message already says what was in it).
     */
    internal fun stripOlderPhotos(history: JSONArray) {
        // Fork: files (PDF or text documents) are treated the same way as photos.
        var newestWithPhoto = -1
        for (i in 0 until history.length()) if (hasPhoto(history.optJSONObject(i))) newestWithPhoto = i
        for (i in 0 until newestWithPhoto) {
            val turn = history.optJSONObject(i) ?: continue
            if (!hasPhoto(turn)) continue
            val content = turn.optJSONArray("content") ?: continue
            val kept = JSONArray()
            var dropped = 0
            var droppedFiles = 0
            for (j in 0 until content.length()) {
                when (content.optJSONObject(j)?.optString("type")) {
                    "image" -> dropped++
                    "document" -> droppedFiles++
                    else -> kept.put(content.opt(j))
                }
            }
            val what = listOfNotNull(
                when (dropped) { 0 -> null; 1 -> "A photo"; else -> "$dropped photos" },
                when (droppedFiles) { 0 -> null; 1 -> "a file"; else -> "$droppedFiles files" },
            ).joinToString(" and ").replaceFirstChar { it.uppercase() }
            kept.put(JSONObject().put("type", "text").put("text",
                "($what sent here earlier, no longer attached. Your reply to it says what was in it.)"))
            turn.put("content", kept)
        }
    }

    private fun hasPhoto(turn: JSONObject?): Boolean {
        if (turn?.optString("role") != "user") return false
        val c = turn.optJSONArray("content") ?: return false
        return (0 until c.length()).any { c.optJSONObject(it)?.optString("type").let { t -> t == "image" || t == "document" } }
    }

    /** Fork: the API content block for an attached PDF or text file. */
    internal fun documentBlock(f: CoachFile): JSONObject {
        val source = if (f.mime == "application/pdf") {
            JSONObject().put("type", "base64").put("media_type", "application/pdf").put("data", Base64.encodeToString(f.bytes, Base64.NO_WRAP))
        } else {
            JSONObject().put("type", "text").put("media_type", "text/plain").put("data", String(f.bytes, Charsets.UTF_8))
        }
        return JSONObject().put("type", "document").put("source", source).put("title", f.name.take(200))
    }

    /** Decode, rotate (via ImageDecoder on API 28+), shrink to ≤1568 px and JPEG-encode a picked photo. */
    suspend fun prepareImage(ctx: Context, uri: Uri): Pair<ByteArray, Bitmap>? = withContext(Dispatchers.IO) {
        runCatching {
            val maxSide = 1568
            val bmp: Bitmap = if (Build.VERSION.SDK_INT >= 28) {
                val src = ImageDecoder.createSource(ctx.contentResolver, uri)
                ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                    val w = info.size.width
                    val h = info.size.height
                    val scale = maxSide.toFloat() / maxOf(w, h)
                    if (scale < 1f) decoder.setTargetSize((w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1))
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            } else {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                val raw = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                    ?: return@runCatching null
                val scale = maxSide.toFloat() / maxOf(raw.width, raw.height)
                if (scale < 1f) Bitmap.createScaledBitmap(raw, (raw.width * scale).toInt(), (raw.height * scale).toInt(), true) else raw
            }
            val out = ByteArrayOutputStream()
            var q = 85
            bmp.compress(Bitmap.CompressFormat.JPEG, q, out)
            while (out.size() > MAX_PHOTO_BYTES && q > 40) { out.reset(); q -= 15; bmp.compress(Bitmap.CompressFormat.JPEG, q, out) }
            val thumbScale = 480f / maxOf(bmp.width, bmp.height)
            val thumb = if (thumbScale < 1f)
                Bitmap.createScaledBitmap(bmp, (bmp.width * thumbScale).toInt().coerceAtLeast(1), (bmp.height * thumbScale).toInt().coerceAtLeast(1), true)
            else bmp
            out.toByteArray() to thumb
        }.getOrNull()
    }

    // ------------------------------------------------------------------ context

    private val TIME_FMT = DateTimeFormatter.ofPattern("HH:mm", Locale.US)

    private fun fmtTime(ts: Long): String = Instant.ofEpochSecond(ts).atZone(NutritionStore.zone()).toLocalTime().format(TIME_FMT)

    private fun r(v: Double): String = if (v >= 10 || v == 0.0) Math.round(v).toString() else String.format(Locale.US, "%.1f", v)

    private fun entryLine(e: FoodEntry) =
        "id=${e.id} ${e.day} ${fmtTime(e.ts)} ${e.meal.label}: ${e.name} (${e.portion}) ${r(e.kcal)} kcal, P ${r(e.proteinG)} g, C ${r(e.carbsG)} g, F ${r(e.fatG)} g"

    private suspend fun appContext(ctx: Context, repo: WhoopRepository): String {
        val now = LocalDateTime.now(NutritionStore.zone())
        val today = now.toLocalDate()
        val yesterday = today.minusDays(1)
        val food = NutritionStore.foodBetween(ctx, yesterday.toString(), today.toString())
        val water = NutritionStore.waterBetween(ctx, today.toString(), today.toString())
        val totals = NutritionStore.dayTotals(ctx, repo, today.toString(), today.toString()).firstOrNull() ?: DayTotals(today.toString())
        val sb = StringBuilder()
        sb.append("<app_context>\n")
        sb.append("Now: ${now.format(DateTimeFormatter.ofPattern("EEEE yyyy-MM-dd HH:mm", Locale.US))} (${NutritionStore.zone().id})\n")
        sb.append("Today so far vs targets: ")
        sb.append(NutrientMetric.entries.joinToString("; ") { m ->
            val t = NutritionStore.target(ctx, m)
            "${m.label} ${r(totals.value(m))}${if (t > 0) " / ${r(t)}" else ""} ${m.unit}"
        })
        sb.append("\n")
        val todays = food.filter { it.day == today.toString() }
        sb.append(if (todays.isEmpty()) "Food logged today: none\n" else "Food logged today:\n" + todays.joinToString("\n") { entryLine(it) } + "\n")
        val yest = food.filter { it.day == yesterday.toString() }
        if (yest.isNotEmpty()) sb.append("Yesterday:\n" + yest.joinToString("\n") { entryLine(it) } + "\n")
        if (water.isNotEmpty()) sb.append("Water today: " + water.joinToString(", ") { "id=${it.id} ${fmtTime(it.ts)} ${it.ml} ml" } + "\n")
        runCatching {
            val slots = FastingStore.slots(ctx)
            sb.append("Fasting target: ${FastingStore.targetToday(ctx)} h. Eating plan (time windows): " +
                slots.joinToString("; ") { "${it.label} ${clock(it.startMin)}-${clock(it.endMin)}" } + "\n")
        }
        sb.append("</app_context>")
        // Fork: everything in the Cerebral tab, so the coach sees the same score and breakdown the tab shows.
        runCatching {
            val st = com.noop.cerebral.CerebralLoader.load(ctx, repo, NutritionCoachSession.activeStrapId)
            sb.append("\n").append(com.noop.cerebral.CerebralLoader.coachSummary(st))
        }
        return sb.toString()
    }

    private fun clock(min: Int): String { val m = ((min % 1440) + 1440) % 1440; return String.format(Locale.US, "%02d:%02d", m / 60, m % 60) }

    // ------------------------------------------------------------------ time parsing

    /** Parse 'HH:mm' (today, or yesterday if that would be in the future) or 'yyyy-MM-dd HH:mm'. */
    internal fun parseLocalTime(s: String?, nowSec: Long = System.currentTimeMillis() / 1000L): Long? {
        val t = s?.trim().orEmpty()
        if (t.isEmpty() || t.equals("now", ignoreCase = true)) return null
        val zone = NutritionStore.zone()
        runCatching {
            val ldt = LocalDateTime.parse(t.replace(' ', 'T').let { if (it.length == 16) it else it.take(16) })
            return ldt.atZone(zone).toEpochSecond().coerceAtMost(nowSec)
        }
        runCatching {
            val lt = LocalTime.parse(t.take(5))
            val today = Instant.ofEpochSecond(nowSec).atZone(zone).toLocalDate()
            var ts = lt.atDate(today).atZone(zone).toEpochSecond()
            if (ts > nowSec + 300) ts = lt.atDate(today.minusDays(1)).atZone(zone).toEpochSecond()
            return ts.coerceAtMost(nowSec)
        }
        return null
    }

    // ------------------------------------------------------------------ tool execution

    private fun JSONObject.numOrNull(k: String): Double? =
        if (has(k) && !isNull(k)) optDouble(k, Double.NaN).takeIf { it.isFinite() } else null

    private fun mealOrNull(s: String?): Meal? = s?.takeIf { it.isNotBlank() }?.let { Meal.fromName(it) }

    private suspend fun runTool(
        ctx: Context,
        repo: WhoopRepository,
        name: String,
        input: JSONObject,
        events: MutableList<CoachEvent>,
    ): Pair<String, Boolean> {
        return try {
            when (name) {
                "get_lab_history" -> {
                    val key = input.optString("marker_key").trim()
                    val rows = repo.labMarkersByKey("my-whoop", key).sortedBy { it.takenAt }
                    if (rows.isEmpty()) return "No readings saved for '$key'." to false
                    return rows.takeLast(60).joinToString("\n") { row ->
                        "${row.day}: ${row.value?.let { v -> r(v) } ?: row.valueText ?: "-"} ${row.unit}" + (row.referenceText?.let { " (report range $it)" } ?: "")
                    } to false
                }
                "get_daily_history" -> {
                    val from = input.optString("from").trim(); val to = input.optString("to").trim()
                    val strap = NutritionCoachSession.activeStrapId
                    val days = repo.daysMerged(strap).filter { it.day in from..to }.takeLast(120)
                    if (days.isEmpty()) return "No wearable data in that range." to false
                    return days.joinToString("\n") { d ->
                        val rest = runCatching { com.noop.analytics.RestScorer.restFromDaily(d) }.getOrNull()
                        val pre = com.noop.analytics.RestInputs.get(d.day)?.preSleepHr
                        "${d.day}: recovery ${d.recovery?.let { r(it) } ?: "-"}, sleep ${d.totalSleepMin?.let { r(it / 60.0) } ?: "-"} h, " +
                            "sleep score ${rest?.let { r(it) } ?: "-"}, RHR ${d.restingHr ?: "-"}, HRV ${d.avgHrv?.let { r(it) } ?: "-"}, " +
                            "strain ${d.strain?.let { r(it) } ?: "-"}, steps ${d.steps ?: "-"}, pre-sleep HR ${pre?.let { r(it) } ?: "-"}"
                    } to false
                }
                "log_food" -> {
                    val items = input.optJSONArray("items") ?: return "items is required" to true
                    if (items.length() == 0) return "items is empty" to true
                    val ts = parseLocalTime(input.optString("eaten_at", ""))
                    val meal = mealOrNull(input.optString("meal", ""))
                    val ids = JSONArray()
                    for (i in 0 until items.length()) {
                        val o = items.optJSONObject(i) ?: continue
                        val e = NutritionStore.addFood(
                            ctx, repo,
                            NutritionStore.FoodDraft(
                                name = o.optString("name", "Food"),
                                portion = o.optString("portion", ""),
                                kcal = o.numOrNull("calories") ?: 0.0,
                                proteinG = o.numOrNull("protein_g") ?: 0.0,
                                carbsG = o.numOrNull("carbs_g") ?: 0.0,
                                fatG = o.numOrNull("fat_g") ?: 0.0,
                                fiberG = o.numOrNull("fiber_g") ?: 0.0,
                                meal = meal, ts = ts,
                                confidence = o.optString("confidence", ""),
                                source = "coach",
                            ),
                        )
                        ids.put(e.id)
                        events += CoachEvent(
                            kind = EventKind.FOOD_ADDED,
                            title = "Logged ${e.name}",
                            detail = "${e.meal.label} · ${r(e.kcal)} kcal · P ${r(e.proteinG)} g · C ${r(e.carbsG)} g · F ${r(e.fatG)} g",
                            after = e,
                        )
                    }
                    JSONObject().put("logged_ids", ids).toString() to false
                }
                "update_food" -> {
                    val id = input.optString("id", "")
                    val old = NutritionStore.food(ctx, id) ?: return "No food entry with id $id" to true
                    val newTs = parseLocalTime(input.optString("eaten_at", "")) ?: old.ts
                    val upd = old.copy(
                        name = input.optString("name", "").ifBlank { old.name },
                        portion = if (input.has("portion")) input.optString("portion", old.portion) else old.portion,
                        kcal = input.numOrNull("calories") ?: old.kcal,
                        proteinG = input.numOrNull("protein_g") ?: old.proteinG,
                        carbsG = input.numOrNull("carbs_g") ?: old.carbsG,
                        fatG = input.numOrNull("fat_g") ?: old.fatG,
                        fiberG = input.numOrNull("fiber_g") ?: old.fiberG,
                        meal = mealOrNull(input.optString("meal", "")) ?: old.meal,
                        ts = newTs,
                    )
                    val saved = NutritionStore.updateFood(ctx, repo, upd) ?: return "Entry $id disappeared" to true
                    events += CoachEvent(
                        kind = EventKind.FOOD_UPDATED,
                        title = "Updated ${saved.name}",
                        detail = "${r(old.kcal)} → ${r(saved.kcal)} kcal · P ${r(old.proteinG)} → ${r(saved.proteinG)} g",
                        before = old, after = saved,
                    )
                    JSONObject().put("updated", entryLine(saved)).toString() to false
                }
                "delete_food" -> {
                    val id = input.optString("id", "")
                    val old = NutritionStore.deleteFood(ctx, repo, id) ?: return "No food entry with id $id" to true
                    events += CoachEvent(kind = EventKind.FOOD_DELETED, title = "Deleted ${old.name}",
                        detail = "${old.day} · ${old.meal.label} · ${r(old.kcal)} kcal", before = old)
                    JSONObject().put("deleted", entryLine(old)).toString() to false
                }
                "find_entries" -> {
                    val from = runCatching { LocalDate.parse(input.optString("from_date")) }.getOrNull()
                        ?: return "from_date must be yyyy-MM-dd" to true
                    val to = runCatching { LocalDate.parse(input.optString("to_date")) }.getOrNull()
                        ?: return "to_date must be yyyy-MM-dd" to true
                    val (a, b) = if (to.isBefore(from)) to to from else from to to
                    val limitedFrom = if (b.toEpochDay() - a.toEpochDay() > 62) b.minusDays(62) else a
                    val q = input.optString("query", "").trim().lowercase()
                    val food = NutritionStore.foodBetween(ctx, limitedFrom.toString(), b.toString())
                        .filter { q.isEmpty() || it.name.lowercase().contains(q) }
                    val water = if (q.isEmpty()) NutritionStore.waterBetween(ctx, limitedFrom.toString(), b.toString()) else emptyList()
                    val sb = StringBuilder()
                    if (food.isEmpty()) sb.append("No matching food entries.\n") else food.takeLast(120).forEach { sb.append(entryLine(it)).append('\n') }
                    water.takeLast(60).forEach { sb.append("water id=${it.id} ${it.day} ${fmtTime(it.ts)} ${it.ml} ml\n") }
                    sb.toString() to false
                }
                "log_water" -> {
                    val ml = input.optInt("ml", 0)
                    if (ml <= 0) return "ml must be a positive number" to true
                    val e = NutritionStore.addWater(ctx, repo, ml, parseLocalTime(input.optString("at", "")))
                        ?: return "Could not log water" to true
                    events += CoachEvent(kind = EventKind.WATER_ADDED, title = "Logged ${e.ml} ml water", detail = fmtTime(e.ts), water = e)
                    JSONObject().put("logged_water_id", e.id).put("ml", e.ml).toString() to false
                }
                "delete_water" -> {
                    val id = input.optString("id", "")
                    val old = NutritionStore.deleteWater(ctx, repo, id) ?: return "No water entry with id $id" to true
                    events += CoachEvent(kind = EventKind.WATER_DELETED, title = "Deleted ${old.ml} ml water", detail = "${old.day} ${fmtTime(old.ts)}", water = old)
                    "deleted" to false
                }
                "log_caffeine" -> {
                    val mg = input.numOrNull("mg")?.coerceIn(1.0, 1000.0) ?: return "mg is required" to true
                    val drink = input.optString("drink", "Caffeine").ifBlank { "Caffeine" }
                    val at = parseLocalTime(input.optString("at", "")) ?: (System.currentTimeMillis() / 1000L)
                    val id = CaffeineLogBridge.add(ctx, at, mg, drink)
                    events += CoachEvent(kind = EventKind.CAFFEINE_ADDED, title = "Logged $drink", detail = "${mg.toInt()} mg caffeine · ${fmtTime(at)}", caffeineId = id)
                    JSONObject().put("logged", true).put("mg", mg).toString() to false
                }
                "get_day_summary" -> {
                    val d = runCatching { LocalDate.parse(input.optString("date")) }.getOrNull() ?: return "date must be yyyy-MM-dd" to true
                    val t = NutritionStore.dayTotals(ctx, repo, d.toString(), d.toString()).firstOrNull() ?: DayTotals(d.toString())
                    NutrientMetric.entries.joinToString("; ") { m ->
                        val target = NutritionStore.target(ctx, m)
                        "${m.label} ${r(t.value(m))}${if (target > 0) " / ${r(target)}" else ""} ${m.unit}"
                    } + "; food entries ${t.foodCount}" to false
                }
                "log_symptom" -> {
                    val type = com.noop.cerebral.SymptomType.fromKey(input.optString("type")) ?: com.noop.cerebral.SymptomType.OTHER
                    val sev = input.optInt("severity", 2).coerceIn(1, 5)
                    val at = parseLocalTime(input.optString("at", "")) ?: (System.currentTimeMillis() / 1000L)
                    val hr = runCatching { com.noop.cerebral.CerebralLoader.heartRateAround(repo, NutritionCoachSession.activeStrapId, at) }.getOrNull()
                    val sym = com.noop.cerebral.CerebralStore.addSymptom(ctx, com.noop.cerebral.CerebralStore.newSymptom(
                        ts = at, type = type, severity = sev,
                        trigger = input.optString("trigger").takeIf { it.isNotBlank() }?.let { com.noop.cerebral.SymptomTrigger.fromKey(it) },
                        note = input.optString("note").takeIf { it.isNotBlank() },
                        customName = input.optString("name").takeIf { it.isNotBlank() },
                        hrBpm = hr,
                    ))
                    events += CoachEvent(kind = EventKind.SYMPTOM_ADDED, title = "Logged ${sym.name.lowercase()}",
                        detail = "Severity ${sym.severity}/5 · ${fmtTime(sym.ts)}" + (sym.trigger?.let { " · ${it.label.lowercase()}" } ?: "") +
                            (hr?.let { " · ${it.toInt()} bpm" } ?: ""), symptom = sym)
                    JSONObject().put("logged_symptom_id", sym.id).put("heart_rate_bpm", hr ?: JSONObject.NULL).toString() to false
                }
                "delete_symptom" -> {
                    val id = input.optString("id", "")
                    val old = com.noop.cerebral.CerebralStore.deleteSymptom(ctx, id) ?: return "No symptom with id $id" to true
                    events += CoachEvent(kind = EventKind.SYMPTOM_DELETED, title = "Deleted ${old.name.lowercase()}", detail = "${old.day} ${fmtTime(old.ts)}", symptom = old)
                    "deleted" to false
                }
                "tick_habit" -> {
                    val habit = com.noop.cerebral.CerebralStore.habitById(ctx, input.optString("id")) ?: return "No checklist item '${input.optString("id")}'" to true
                    if (habit.isAuto) return "${habit.label} fills in automatically; it can't be ticked" to true
                    val day = input.optString("date").takeIf { runCatching { LocalDate.parse(it) }.isSuccess } ?: com.noop.cerebral.CerebralStore.todayKey()
                    val done = if (input.has("done")) input.optBoolean("done", true) else true
                    val before = com.noop.cerebral.CerebralStore.ticks(ctx, day)[habit.id] ?: 0
                    if (habit.kind == com.noop.cerebral.HabitKind.COUNTER) com.noop.cerebral.CerebralStore.setCount(ctx, day, habit.id, if (done) before + 1 else 0)
                    else com.noop.cerebral.CerebralStore.setTick(ctx, day, habit.id, done)
                    events += CoachEvent(kind = EventKind.HABIT_TICKED, title = (if (done) "Ticked " else "Unticked ") + habit.label.lowercase(),
                        detail = day, habitDay = day, habitId = habit.id, habitBefore = before)
                    "ok" to false
                }
                "add_desk_resets" -> {
                    val n = input.optInt("count", 1)
                    val day = input.optString("date").takeIf { runCatching { LocalDate.parse(it) }.isSuccess } ?: com.noop.cerebral.CerebralStore.todayKey()
                    val before = com.noop.cerebral.CerebralStore.ticks(ctx, day)["desk_resets"] ?: 0
                    val now = com.noop.cerebral.CerebralStore.addCount(ctx, day, "desk_resets", n)
                    events += CoachEvent(kind = EventKind.HABIT_TICKED, title = "Desk resets: $now", detail = day,
                        habitDay = day, habitId = "desk_resets", habitBefore = before)
                    JSONObject().put("desk_resets_today", now).toString() to false
                }
                else -> "Unknown tool $name" to true
            }
        } catch (e: Exception) {
            "Tool failed: ${e.message ?: e.javaClass.simpleName}" to true
        }
    }

    // ------------------------------------------------------------------ HTTP

    internal class ApiException(val code: Int, message: String) : Exception(message)

    private fun post(key: String, body: JSONObject, withBeta: Boolean): Pair<Int, String> {
        val rb = Request.Builder()
            .url(ENDPOINT)
            .addHeader("x-api-key", key)
            .addHeader("anthropic-version", "2023-06-01")
            .addHeader("content-type", "application/json")
        if (withBeta) rb.addHeader("anthropic-beta", FALLBACK_BETA)
        val req = rb.post(body.toString().toRequestBody(JSON_TYPE)).build()
        try {
            http.newCall(req).execute().use { resp -> return resp.code to (resp.body?.string().orEmpty()) }
        } catch (e: java.net.UnknownHostException) {
            throw Exception("No internet connection. The coach needs a connection to reach Anthropic.")
        } catch (e: java.net.SocketTimeoutException) {
            throw Exception("Anthropic took too long to answer. Check your connection and try again.")
        } catch (e: java.io.IOException) {
            throw Exception("Network error reaching Anthropic: ${e.message ?: "unknown"}.")
        }
    }

    private fun errorMessage(code: Int, body: String): String {
        val detail = runCatching { JSONObject(body).optJSONObject("error")?.optString("message") }.getOrNull()?.takeIf { it.isNotBlank() }
        val base = when (code) {
            401, 403 -> "Anthropic didn't accept your API key. Check it under Coach key and model."
            402 -> "Your Anthropic account is out of credit. Add credit at console.anthropic.com."
            404 -> "That model isn't available on your Anthropic account. Pick another model in settings."
            413 -> "Those photos are too large to send together. Try fewer photos."
            429 -> "Anthropic's rate limit was reached. Wait a minute and try again."
            529, in 500..599 -> "Anthropic is busy right now (HTTP $code). Try again in a moment."
            else -> "Anthropic returned an error (HTTP $code)."
        }
        return if (detail != null && code != 401) "$base\n($detail)" else base
    }

    /** Fork: one Messages API call with any system prompt and tools (used by the report reader too). */
    internal fun call(key: String, model: String, messages: JSONArray, system: String = SYSTEM_PROMPT, toolList: JSONArray = tools()): JSONObject {
        fun build(optional: Boolean): JSONObject {
            val b = JSONObject()
                .put("model", model)
                .put("max_tokens", 16000)
                .put("system", JSONArray().put(JSONObject().put("type", "text").put("text", system)
                    .put("cache_control", JSONObject().put("type", "ephemeral"))))
                .put("tools", toolList)
                .put("messages", messages)
            if (optional) {
                b.put("output_config", JSONObject().put("effort", "medium"))
                if (supportsFallbacks(model)) b.put("fallbacks", "default")
            }
            return b
        }
        val optional = model !in modelsWithoutOptional
        var (code, text) = post(key, build(optional), withBeta = optional && supportsFallbacks(model))
        if (code == 400 && optional) {
            // An older/custom model may reject effort or server-side fallbacks. Retry once without them.
            val retry = post(key, build(false), withBeta = false)
            if (retry.first in 200..299) modelsWithoutOptional += model
            code = retry.first; text = retry.second
        }
        if (code !in 200..299) throw ApiException(code, errorMessage(code, text))
        return runCatching { JSONObject(text) }.getOrElse { throw Exception("Anthropic sent a reply the app couldn't read.") }
    }

    // ------------------------------------------------------------------ the turn

    /**
     * Send one user turn ([text] and/or up to [MAX_PHOTOS] JPEG [images]) and run tool calls until Claude finishes.
     * Updates [NutritionCoachSession] as it goes. Returns normally; errors land in the session's error.
     */
    suspend fun send(
        ctx: Context,
        repo: WhoopRepository,
        text: String,
        images: List<Pair<ByteArray, Bitmap>> = emptyList(),
        files: List<CoachFile> = emptyList(),
        /** Fork: what the chat bubble shows when it differs from what the coach is sent. */
        displayText: String? = null,
    ) {
        val s = NutritionCoachSession
        if (s.busy.value) return
        val key = NutritionStore.anthropicKey(ctx)
        if (key.isNullOrBlank()) { s.error.value = "Add your Anthropic API key first (Coach key and model)."; return }
        val trimmed = text.trim()
        val photos = images.take(MAX_PHOTOS)
        if (trimmed.isEmpty() && photos.isEmpty() && files.isEmpty()) return

        s.busy.value = true
        s.error.value = null
        if (s.history.length() > 60) {
            s.resetConversation()
            s.ui.value = s.ui.value + UiMsg(role = "note", text = "Started a fresh chat to keep things fast. Everything you logged is saved.")
        }
        s.ui.value = s.ui.value + UiMsg(role = "user", text = displayText ?: trimmed, images = photos.map { it.second }, files = files.map { it.name })

        val model = NutritionStore.coachModel(ctx)
        val historyLenBefore = s.history.length()
        try {
            withContext(Dispatchers.IO) {
                val content = JSONArray()
                // Fork: merged coach. Send the health picture on the first turn and refresh it every 30 minutes.
                val nowSec = System.currentTimeMillis() / 1000L
                if (s.history.length() == 0 || nowSec - s.healthContextAt > 30 * 60) {
                    runCatching { com.noop.ai.CoachHealthContext.build(ctx, repo, s.activeStrapId) }.getOrNull()?.let {
                        content.put(JSONObject().put("type", "text").put("text", it))
                        s.healthContextAt = nowSec
                    }
                }
                content.put(JSONObject().put("type", "text").put("text", appContext(ctx, repo)))
                s.pendingNotes.takeIf { it.isNotEmpty() }?.let { notes ->
                    content.put(JSONObject().put("type", "text").put("text", "Since your last reply the user tapped Undo on: " + notes.joinToString("; ")))
                    s.pendingNotes.clear()
                }
                photos.forEachIndexed { i, photo ->
                    if (photos.size > 1) content.put(JSONObject().put("type", "text").put("text", "Photo ${i + 1} of ${photos.size}:"))
                    content.put(JSONObject().put("type", "image").put("source", JSONObject()
                        .put("type", "base64").put("media_type", "image/jpeg")
                        .put("data", Base64.encodeToString(photo.first, Base64.NO_WRAP))))
                }
                files.forEach { content.put(documentBlock(it)) }
                content.put(JSONObject().put("type", "text").put("text",
                    trimmed.ifEmpty {
                        when {
                            files.isNotEmpty() && photos.isEmpty() -> "Please read this file and tell me what matters in it."
                            photos.size > 1 -> "Please log what these photos show."
                            else -> "Please log this meal."
                        }
                    }))
                s.history.put(JSONObject().put("role", "user").put("content", content))
                stripOlderPhotos(s.history)

                var rounds = 0
                while (true) {
                    rounds++
                    val resp = call(key, model, s.history)
                    val blocks = resp.optJSONArray("content") ?: JSONArray()
                    val stop = resp.optString("stop_reason", "")
                    // Keep the assistant turn exactly as returned (thinking/fallback blocks included).
                    s.history.put(JSONObject().put("role", "assistant").put("content", blocks))

                    val events = mutableListOf<CoachEvent>()
                    val textOut = StringBuilder()
                    val toolResults = JSONArray()
                    for (i in 0 until blocks.length()) {
                        val b = blocks.optJSONObject(i) ?: continue
                        when (b.optString("type")) {
                            "text" -> b.optString("text").trim().takeIf { it.isNotEmpty() }?.let {
                                if (textOut.isNotEmpty()) textOut.append("\n\n"); textOut.append(it)
                            }
                            "tool_use" -> {
                                val (result, isError) = runTool(ctx, repo, b.optString("name"), b.optJSONObject("input") ?: JSONObject(), events)
                                toolResults.put(JSONObject().put("type", "tool_result").put("tool_use_id", b.optString("id"))
                                    .put("content", result).apply { if (isError) put("is_error", true) })
                            }
                        }
                    }
                    if (stop == "refusal") {
                        textOut.clear().append("I can't help with that one. Try describing the food in words instead.")
                    } else if (stop == "max_tokens" && textOut.isNotEmpty()) {
                        textOut.append("\n\n(Reply cut short.)")
                    }
                    if (textOut.isNotEmpty() || events.isNotEmpty()) {
                        s.ui.value = s.ui.value + UiMsg(role = "assistant", text = textOut.toString(), events = events)
                    }
                    if (stop == "tool_use" && toolResults.length() > 0 && rounds < 10) {
                        s.history.put(JSONObject().put("role", "user").put("content", toolResults))
                        continue
                    }
                    if (stop == "tool_use" && toolResults.length() > 0) {
                        // Too many rounds: close the tool calls so the history stays valid for the next turn.
                        s.history.put(JSONObject().put("role", "user").put("content", toolResults))
                        s.history.put(JSONObject().put("role", "assistant").put("content",
                            JSONArray().put(JSONObject().put("type", "text").put("text", "Done."))))
                    }
                    if (stop == "refusal") {
                        // Drop the declined exchange so the next message starts clean.
                        while (s.history.length() > historyLenBefore) s.history.remove(s.history.length() - 1)
                    }
                    break
                }
            }
        } catch (e: Exception) {
            // Roll back to a consistent history. If tools already ran, keep everything up to the last
            // complete tool_result turn (what was logged stays logged, and Claude will see it next time).
            val h = s.history
            if (h.length() == historyLenBefore + 1) {
                h.remove(h.length() - 1) // only our user message went in: drop it so a retry is clean
                s.lastFailedText.value = trimmed
            } else if (h.length() > historyLenBefore) {
                val last = h.optJSONObject(h.length() - 1)
                if (last?.optString("role") == "assistant") {
                    // An assistant turn with unanswered tool_use would break the next request.
                    val hasToolUse = (0 until (last.optJSONArray("content")?.length() ?: 0)).any {
                        last.optJSONArray("content")?.optJSONObject(it)?.optString("type") == "tool_use"
                    }
                    if (hasToolUse) h.remove(h.length() - 1)
                }
                if (h.optJSONObject(h.length() - 1)?.optString("role") == "user") {
                    h.put(JSONObject().put("role", "assistant").put("content",
                        JSONArray().put(JSONObject().put("type", "text").put("text", "(The connection dropped before I could finish.)"))))
                }
            }
            s.error.value = e.message ?: "Something went wrong."
        } finally {
            s.busy.value = false
        }
    }

    /** Undo one coach change. Returns true when something was reverted. */
    suspend fun undo(ctx: Context, repo: WhoopRepository, ev: CoachEvent): Boolean {
        val ok = when (ev.kind) {
            EventKind.FOOD_ADDED -> ev.after?.let { NutritionStore.deleteFood(ctx, repo, it.id) != null } ?: false
            EventKind.FOOD_UPDATED -> ev.before?.let { NutritionStore.updateFood(ctx, repo, it) != null } ?: false
            EventKind.FOOD_DELETED -> ev.before?.let { NutritionStore.restoreFood(ctx, repo, it); true } ?: false
            EventKind.WATER_ADDED -> ev.water?.let { NutritionStore.deleteWater(ctx, repo, it.id) != null } ?: false
            EventKind.WATER_DELETED -> ev.water?.let { NutritionStore.restoreWater(ctx, repo, it); true } ?: false
            EventKind.CAFFEINE_ADDED -> ev.caffeineId?.let { CaffeineLogBridge.remove(ctx, it); true } ?: false
            EventKind.SYMPTOM_ADDED -> ev.symptom?.let { com.noop.cerebral.CerebralStore.deleteSymptom(ctx, it.id) != null } ?: false
            EventKind.SYMPTOM_DELETED -> ev.symptom?.let { com.noop.cerebral.CerebralStore.addSymptom(ctx, it); true } ?: false
            EventKind.HABIT_TICKED -> if (ev.habitDay != null && ev.habitId != null) {
                com.noop.cerebral.CerebralStore.setCount(ctx, ev.habitDay, ev.habitId, ev.habitBefore ?: 0); true
            } else false
        }
        if (ok) {
            val s = NutritionCoachSession
            s.pendingNotes += ev.title
            s.ui.value = s.ui.value.map { m ->
                if (m.events.any { it.id == ev.id }) m.copy(events = m.events.map { if (it.id == ev.id) it.copy(undone = true) else it }) else m
            }
        }
        return ok
    }
}

/** In-memory chat state for the app session. */
object NutritionCoachSession {
    /** Lives for the app process, so switching tabs or screens doesn't cancel a reply mid-flight. */
    val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Main)
    val ui = MutableStateFlow<List<NutritionCoach.UiMsg>>(emptyList())
    val busy = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)
    /** Text of a message whose send failed before Claude saw it, so the box can offer it back. */
    val lastFailedText = MutableStateFlow<String?>(null)
    internal var history = JSONArray()
    internal val pendingNotes = mutableListOf<String>()
    /** Fork: the active strap id (for health reads), set by the screen before each send. */
    @Volatile var activeStrapId: String = "my-whoop"
    /** Fork: when the health context was last sent in this conversation (epoch seconds). */
    @Volatile internal var healthContextAt: Long = 0L

    internal fun resetConversation() {
        history = JSONArray()
        pendingNotes.clear()
        healthContextAt = 0L
    }

    fun newChat() {
        if (busy.value) return
        resetConversation()
        ui.value = emptyList()
        error.value = null
        lastFailedText.value = null
    }
}
