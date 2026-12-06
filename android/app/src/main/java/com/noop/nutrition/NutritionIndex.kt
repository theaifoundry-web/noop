package com.noop.nutrition

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Fork: the Nutrition Index, a 0–100 score of how healthily the last 7 days were eaten, from what was logged
 * in Nutrition. Pure and Context-free, so the Nutrition tab, the Today ring and Fitness Age all read one number.
 *
 * Six parts, each scored 0–100 and weighted. A part with nothing to score drops out and the others are
 * re-weighted, and the breakdown says so.
 *
 *  - Fibre (25): grams per 1,000 kcal across the logged days. 14 g/1,000 kcal is the US Institute of Medicine
 *    adequate intake; 25–29 g a day went with 15–30% lower mortality in Reynolds 2019 (Lancet). Zero credit
 *    at 4 g/1,000 kcal or under.
 *  - Whole foods (25): how many logged items read as whole foods (vegetables, fruit, pulses, whole grains,
 *    nuts, fish, eggs, yoghurt) against ultra-processed ones (soft drinks, crisps, fried fast food, processed
 *    meat, sweets), from the item names. Ultra-processed food raised all-cause mortality in the Lane 2024
 *    BMJ umbrella review; fruit and vegetables lowered it in Aune 2017. Items that are neither don't count.
 *  - Protein (20): grams per kg of body weight a day on fully logged days. 0.8 g/kg is the adult RDA;
 *    1.2 g/kg or more earns full credit (active adults, ISSN position stand). Zero at 0.6 g/kg.
 *  - Calories on target (15): average intake on fully logged days against the calorie target. Within 10% is
 *    full credit, 40% or more off is none.
 *  - Water (10): average water against the water target. Full credit at the target, none at 30% of it.
 *  - Fat balance (5): fat's share of energy. 20–35% (the acceptable range in the US Dietary Reference Intakes)
 *    is full credit, 10% or 50% is none.
 *
 * A day counts as logged when it has at least one food. It counts as FULLY logged when it reaches half the
 * calorie target, so a day with only breakfast written down doesn't read as a starvation day for calories,
 * protein and water. At least [MIN_LOGGED_DAYS] logged days of the 7 are needed for a score.
 *
 * A wellness read of the logged food, not a dietitian's assessment. Item quality comes from the names
 * people type or the photo coach writes, so it is a coarse signal.
 */
object NutritionIndex {

    const val MIN_LOGGED_DAYS = 3
    const val WINDOW_DAYS = 7
    const val FULL_DAY_FRACTION = 0.5

    enum class Part(val key: String, val label: String, val weight: Double) {
        FIBRE("fibre", "Fibre", 25.0),
        WHOLE_FOODS("whole", "Whole foods", 25.0),
        PROTEIN("protein", "Protein", 20.0),
        CALORIES("calories", "Calories on target", 15.0),
        WATER("water", "Water", 10.0),
        FAT("fat", "Fat balance", 5.0),
    }

    /** One day of logging. [wholeN]/[processedN] are counts of classified items (a mixed item adds 0.5 to each). */
    data class Day(
        val day: String,
        val kcal: Double,
        val proteinG: Double,
        val fatG: Double,
        val fiberG: Double,
        val waterMl: Double,
        val foodCount: Int,
        val wholeN: Double,
        val processedN: Double,
    )

    data class PartResult(
        val part: Part,
        /** 0–100, or null when there was nothing to score. */
        val score: Double?,
        /** Points this part added to the index (its share of 100 after re-weighting). */
        val points: Double,
        /** Most points it could have added after re-weighting. */
        val maxPoints: Double,
        val valueText: String,
        val targetText: String,
        val tip: String?,
    )

    data class Result(
        /** 0–100, or null with fewer than [MIN_LOGGED_DAYS] logged days. */
        val index: Double?,
        val loggedDays: Int,
        val fullDays: Int,
        val parts: List<PartResult>,
        val fromDay: String,
        val toDay: String,
        /** Per-day logged state, oldest first: day key to (logged, fully logged). */
        val days: List<Triple<String, Boolean, Boolean>>,
    ) {
        val daysNeeded: Int get() = maxOf(0, MIN_LOGGED_DAYS - loggedDays)
    }

    /** A plain word for an index value. */
    fun band(index: Double): String = when {
        index >= 80 -> "Excellent"
        index >= 65 -> "Good"
        index >= 50 -> "Fair"
        index >= 35 -> "Needs work"
        else -> "Poor"
    }

    private fun lin(x: Double, zeroAt: Double, fullAt: Double): Double =
        (((x - zeroAt) / (fullAt - zeroAt)) * 100.0).coerceIn(0.0, 100.0)

    private fun f0(v: Double) = v.roundToInt().toString()
    private fun f1(v: Double) = String.format(java.util.Locale.US, "%.1f", v)

    /**
     * The index over [days] (the 7-day window, oldest first, empty days included). [kcalTarget] and
     * [waterTargetMl] are the user's targets (0 = unset); [weightKg] is the profile weight (0 = unset).
     */
    fun compute(days: List<Day>, kcalTarget: Double, waterTargetMl: Double, weightKg: Double): Result {
        val logged = days.filter { it.foodCount > 0 && it.kcal > 0 }
        val fullFloor = if (kcalTarget > 0) kcalTarget * FULL_DAY_FRACTION else 1000.0
        val full = logged.filter { it.kcal >= fullFloor }
        val dayStates = days.map { d -> Triple(d.day, d.foodCount > 0 && d.kcal > 0, d.foodCount > 0 && d.kcal >= fullFloor) }
        val from = days.firstOrNull()?.day.orEmpty(); val to = days.lastOrNull()?.day.orEmpty()

        val raw = LinkedHashMap<Part, Triple<Double?, String, Pair<String, String?>>>() // score, value, (target, tip)

        // Fibre density over every logged day.
        val kcalAll = logged.sumOf { it.kcal }
        if (kcalAll > 0) {
            val density = logged.sumOf { it.fiberG } / kcalAll * 1000.0
            val s = lin(density, 4.0, 14.0)
            raw[Part.FIBRE] = Triple(s, "${f1(density)} g per 1,000 kcal",
                "14 g per 1,000 kcal" to if (s < 70) "Add pulses, vegetables, fruit, oats or whole grains." else null)
        } else raw[Part.FIBRE] = Triple(null, "Nothing logged", "14 g per 1,000 kcal" to null)

        // Whole vs ultra-processed items.
        val whole = logged.sumOf { it.wholeN }; val proc = logged.sumOf { it.processedN }
        if (whole + proc >= 1.0) {
            val share = whole / (whole + proc)
            val s = share * 100.0
            raw[Part.WHOLE_FOODS] = Triple(s, "${f0(share * 100)}% whole (${f0(whole)} whole, ${f0(proc)} processed)",
                "Mostly whole foods" to if (s < 70) "Swap a processed item (fried, sugary drink, processed meat, sweets) for a whole one." else null)
        } else raw[Part.WHOLE_FOODS] = Triple(null, "No items recognised yet", "Mostly whole foods" to
            "Name foods plainly (e.g. \"lentil dal\", \"apple\", \"fries\") so they can be recognised.")

        // Protein per kg on fully logged days.
        if (full.isNotEmpty()) {
            val avgP = full.sumOf { it.proteinG } / full.size
            if (weightKg > 0) {
                val gkg = avgP / weightKg
                val s = lin(gkg, 0.6, 1.2)
                raw[Part.PROTEIN] = Triple(s, "${f1(gkg)} g/kg (${f0(avgP)} g a day)",
                    "1.2 g/kg or more" to if (s < 70) "Add a protein food at each meal: eggs, yoghurt, pulses, fish, chicken, tofu." else null)
            } else {
                val share = full.sumOf { it.proteinG * 4 } / full.sumOf { it.kcal } * 100.0
                val s = lin(share, 8.0, 15.0)
                raw[Part.PROTEIN] = Triple(s, "${f0(share)}% of calories", "15% of calories or more" to
                    "Add your weight in Settings to score protein per kg.")
            }
        } else raw[Part.PROTEIN] = Triple(null, "No fully logged day", "1.2 g/kg or more" to null)

        // Calories against target on fully logged days.
        if (full.isNotEmpty() && kcalTarget > 0) {
            val avg = full.sumOf { it.kcal } / full.size
            val dev = abs(avg - kcalTarget) / kcalTarget
            val s = lin(dev, 0.40, 0.10)
            raw[Part.CALORIES] = Triple(s, "${f0(avg)} kcal a day",
                "${f0(kcalTarget)} kcal (±10%)" to if (s < 70) (if (avg > kcalTarget) "Running over target on average." else "Running under target on average.") else null)
        } else raw[Part.CALORIES] = Triple(null, if (kcalTarget > 0) "No fully logged day" else "No calorie target", "Within 10% of target" to null)

        // Water against target on logged days.
        if (logged.isNotEmpty() && waterTargetMl > 0) {
            val avg = logged.sumOf { it.waterMl } / logged.size
            val s = lin(avg / waterTargetMl, 0.30, 1.0)
            raw[Part.WATER] = Triple(s, "${f1(avg / 1000.0)} L a day",
                "${f1(waterTargetMl / 1000.0)} L" to if (s < 70) "Drink a glass with each meal." else null)
        } else raw[Part.WATER] = Triple(null, "No water target", "Your water target" to null)

        // Fat share of energy.
        if (kcalAll > 0) {
            val pct = logged.sumOf { it.fatG * 9 } / kcalAll * 100.0
            val s = when {
                pct < 20 -> lin(pct, 10.0, 20.0)
                pct > 35 -> lin(pct, 50.0, 35.0)
                else -> 100.0
            }
            raw[Part.FAT] = Triple(s, "${f0(pct)}% of calories", "20–35% of calories" to
                if (s < 70) (if (pct > 35) "Fat is high; fewer fried and creamy foods." else "Fat is low; add nuts, olive oil or fish.") else null)
        } else raw[Part.FAT] = Triple(null, "Nothing logged", "20–35% of calories" to null)

        val present = raw.filterValues { it.first != null }
        val totalW = present.keys.sumOf { it.weight }
        val parts = Part.entries.map { p ->
            val r = raw.getValue(p)
            val maxPts = if (r.first != null && totalW > 0) p.weight / totalW * 100.0 else 0.0
            PartResult(p, r.first, (r.first ?: 0.0) / 100.0 * maxPts, maxPts, r.second, r.third.first, r.third.second)
        }
        val index = if (logged.size >= MIN_LOGGED_DAYS && totalW > 0) parts.sumOf { it.points } else null
        return Result(index, logged.size, full.size, parts, from, to, dayStates)
    }

    // ------------------------------------------------------------------ item classification

    private val processedWords = listOf(
        "soda", "cola", "coke", "pepsi", "sprite", "fanta", "energy drink", "red bull", "monster energy", "soft drink",
        "chips", "crisps", "fries", "french fries", "nachos", "burger", "cheeseburger", "pizza", "hot dog", "hotdog",
        "sausage", "bacon", "salami", "pepperoni", "ham", "nugget", "nuggets", "fried chicken", "kfc", "mcdonalds",
        "mcdonald's", "donut", "doughnut", "cake", "pastry", "croissant", "cookie", "biscuit", "brownie", "muffin",
        "candy", "sweets", "chocolate bar", "ice cream", "milkshake", "instant noodles", "maggi", "cup noodles",
        "white bread", "dessert", "gulab jamun", "jalebi", "samosa", "pakora", "pakoda", "bhatura", "namkeen",
        "frappuccino", "syrup", "mayonnaise", "mayo", "fried", "deep fried", "tempura", "shawarma", "kebab roll",
        "frozen meal", "ready meal", "popcorn", "pretzel", "waffle", "pancake", "churro", "cheesecake", "lollipop",
        "gummy", "gummies", "sugary", "processed",
    )
    private val wholeWords = listOf(
        "salad", "vegetable", "vegetables", "veg", "veggies", "broccoli", "spinach", "kale", "carrot", "cucumber",
        "tomato", "pepper", "capsicum", "cabbage", "cauliflower", "zucchini", "courgette", "okra", "bhindi", "palak",
        "beans", "lentil", "lentils", "dal", "daal", "dhal", "chickpea", "chickpeas", "chana", "rajma", "hummus",
        "tofu", "tempeh", "edamame", "quinoa", "oat", "oats", "oatmeal", "porridge", "brown rice", "millet", "barley",
        "whole wheat", "wholewheat", "wholegrain", "whole grain", "wholemeal", "fruit", "apple", "banana", "orange",
        "berry", "berries", "blueberries", "strawberries", "grapes", "mango", "papaya", "pear", "kiwi", "melon",
        "watermelon", "pomegranate", "guava", "avocado", "nuts", "almond", "almonds", "walnut", "walnuts", "cashew",
        "cashews", "pistachio", "pistachios", "peanuts", "seeds", "chia", "flax", "fish", "salmon", "tuna", "sardine",
        "sardines", "mackerel", "egg", "eggs", "omelette", "yogurt", "yoghurt", "greek yogurt", "curd", "dahi",
        "sprouts", "sweet potato", "grilled chicken", "chicken breast", "roti", "chapati", "sabzi", "soup", "dates",
    )

    private fun pattern(words: List<String>): Regex =
        Regex("\\b(" + words.sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) } + ")\\b")

    private val processedRx by lazy { pattern(processedWords) }
    private val wholeRx by lazy { pattern(wholeWords) }

    /** How one logged item reads: (whole share, processed share), each 0, 0.5 or 1. Unknown items are (0, 0). */
    fun classify(name: String): Pair<Double, Double> {
        val n = name.lowercase()
        val p = processedRx.containsMatchIn(n)
        val w = wholeRx.containsMatchIn(n)
        return when {
            p && w -> 0.5 to 0.5
            p -> 0.0 to 1.0
            w -> 1.0 to 0.0
            else -> 0.0 to 0.0
        }
    }

    // ------------------------------------------------------------------ Fitness Age reading

    /** The persisted 7-day index ending on [endDay], or the nearest earlier one within 2 days. */
    fun pickForEnd(rows: Map<String, Double>, endDay: String, earliestDay: String): Double? =
        rows.filterKeys { it <= endDay && it >= earliestDay }.maxByOrNull { it.key }?.value
}
