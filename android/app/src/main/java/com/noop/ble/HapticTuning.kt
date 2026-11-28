package com.noop.ble

import android.content.Context

/**
 * Fork: how a WHOOP 4.0 buzz feels, set on the band itself (not the phone).
 *
 * The 4.0 haptic command is RUN_HAPTICS_PATTERN `[patternId, repeats, 0, 0, 0]`; there is no published
 * strength byte. Two band-level levers exist:
 *  - STRENGTH: preset 2 is a *graduated* buzz that ramps up. Sending STOP_HAPTICS (cmd 122, the documented
 *    clear) part-way through cuts the ramp before it reaches full strength, so the wrist feels a shorter,
 *    softer tap. Applied to single buzzes; a multi-buzz alert plays at full strength (cutting it would also
 *    cut the later buzzes).
 *  - STYLE: the strap stores several patterns; 2 is the one NOOP has always used. Others are exposed as
 *    "styles" to try with the test button. A pattern id the strap doesn't know is ignored by it.
 * Neither changes a WHOOP 5/MG, whose buzz goes through a different, fixed command.
 */
object HapticTuning {
    const val PREFS = "noop_haptics_prefs"
    const val KEY_STRENGTH = "haptics.strength"
    const val KEY_STYLE = "haptics.style"
    const val DEFAULT_STYLE = 2
    val STYLES = listOf(1, 2, 3, 4)

    enum class Strength(val label: String, val cutAfterMs: Long?) {
        GENTLE("Gentle", 280L),
        MEDIUM("Medium", 600L),
        STRONG("Strong", null),
    }

    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun strength(ctx: Context): Strength =
        Strength.entries.firstOrNull { it.name == p(ctx).getString(KEY_STRENGTH, null) } ?: Strength.STRONG

    fun setStrength(ctx: Context, s: Strength) { p(ctx).edit().putString(KEY_STRENGTH, s.name).apply() }

    fun style(ctx: Context): Int = p(ctx).getInt(KEY_STYLE, DEFAULT_STYLE).let { if (it in STYLES) it else DEFAULT_STYLE }

    fun setStyle(ctx: Context, style: Int) { p(ctx).edit().putInt(KEY_STYLE, if (style in STYLES) style else DEFAULT_STYLE).apply() }

    /**
     * The repeat byte for a WHOOP 4.0 asked for [buzzes] buzzes. The strap plays the pattern once and then
     * repeats it this many times (users counted "Single" = 2 buzzes, "Double" = 3), the same convention the
     * 5/MG's overallLoop byte was measured to follow. So one buzz is 0 repeats.
     */
    fun repeatsFor(buzzes: Int): Int = (buzzes - 1).coerceIn(0, 254)
}
