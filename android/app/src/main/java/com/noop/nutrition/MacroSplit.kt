package com.noop.nutrition

import kotlin.math.roundToInt

/**
 * Turns a daily calorie target into protein / carbs / fat grams. General guidance, not a diet plan:
 *  - Protein 1.6 g per kg of body weight when the weight is known (the upper end of the range shown to
 *    help keep muscle and stay full), kept between 20% and 35% of calories; 25% of calories otherwise.
 *  - Fat 30% of calories (inside the usual 20–35% range).
 *  - Carbs fill the rest. This keeps carbs moderate rather than high, which also suits people whose
 *    blood pressure drops after big, carb-heavy meals.
 * The user can still change any of the three afterwards.
 */
object MacroSplit {
    data class Grams(val protein: Int, val carbs: Int, val fat: Int)

    const val PROTEIN_G_PER_KG = 1.6
    const val FAT_SHARE = 0.30

    fun recommend(kcal: Double, weightKg: Double?): Grams {
        if (kcal <= 0) return Grams(0, 0, 0)
        val byWeight = weightKg?.takeIf { it in 30.0..300.0 }?.let { it * PROTEIN_G_PER_KG }
        val proteinG = (byWeight ?: (kcal * 0.25 / 4)).coerceIn(kcal * 0.20 / 4, kcal * 0.35 / 4)
        val fatG = kcal * FAT_SHARE / 9
        val carbsG = ((kcal - proteinG * 4 - fatG * 9) / 4).coerceAtLeast(0.0)
        return Grams(proteinG.roundToInt(), carbsG.roundToInt(), fatG.roundToInt())
    }
}
