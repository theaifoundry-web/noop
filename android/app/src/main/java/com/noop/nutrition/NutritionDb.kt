package com.noop.nutrition

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * The nutrition + water entry store: its own small SQLite file, deliberately separate from the main Room
 * database so the strap/analytics schema (and its migrations, and the iOS parity contract) never change.
 *
 * All access goes through [NutritionStore], which runs it on the IO dispatcher.
 */
internal class NutritionDb private constructor(ctx: Context) :
    SQLiteOpenHelper(ctx.applicationContext, DB_NAME, null, VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE food (
                id TEXT PRIMARY KEY NOT NULL,
                ts INTEGER NOT NULL,
                day TEXT NOT NULL,
                meal TEXT NOT NULL,
                name TEXT NOT NULL,
                portion TEXT NOT NULL DEFAULT '',
                kcal REAL NOT NULL DEFAULT 0,
                protein REAL NOT NULL DEFAULT 0,
                carbs REAL NOT NULL DEFAULT 0,
                fat REAL NOT NULL DEFAULT 0,
                fiber REAL NOT NULL DEFAULT 0,
                confidence TEXT NOT NULL DEFAULT '',
                source TEXT NOT NULL DEFAULT '',
                notes TEXT NOT NULL DEFAULT '',
                updated INTEGER NOT NULL DEFAULT 0
            )""",
        )
        db.execSQL("CREATE INDEX idx_food_day ON food(day, ts)")
        db.execSQL(
            """CREATE TABLE water (
                id TEXT PRIMARY KEY NOT NULL,
                ts INTEGER NOT NULL,
                day TEXT NOT NULL,
                ml INTEGER NOT NULL
            )""",
        )
        db.execSQL("CREATE INDEX idx_water_day ON water(day, ts)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // v1 is the only version so far. Future versions add ALTERs here — never drop user data.
    }

    // --- food ---

    fun upsertFood(e: FoodEntry) {
        val cv = ContentValues().apply {
            put("id", e.id); put("ts", e.ts); put("day", e.day); put("meal", e.meal.name)
            put("name", e.name); put("portion", e.portion); put("kcal", e.kcal); put("protein", e.proteinG)
            put("carbs", e.carbsG); put("fat", e.fatG); put("fiber", e.fiberG); put("confidence", e.confidence)
            put("source", e.source); put("notes", e.notes); put("updated", e.updatedTs)
        }
        writableDatabase.insertWithOnConflict("food", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun deleteFood(id: String): Int = writableDatabase.delete("food", "id = ?", arrayOf(id))

    fun food(id: String): FoodEntry? =
        readableDatabase.query("food", null, "id = ?", arrayOf(id), null, null, null).use { c ->
            if (c.moveToFirst()) c.toFood() else null
        }

    fun foodBetween(fromDay: String, toDay: String): List<FoodEntry> =
        readableDatabase.query("food", null, "day >= ? AND day <= ?", arrayOf(fromDay, toDay), null, null, "ts ASC")
            .use { c -> buildList { while (c.moveToNext()) add(c.toFood()) } }

    // --- water ---

    fun insertWater(e: WaterEntry) {
        val cv = ContentValues().apply { put("id", e.id); put("ts", e.ts); put("day", e.day); put("ml", e.ml) }
        writableDatabase.insertWithOnConflict("water", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun water(id: String): WaterEntry? =
        readableDatabase.query("water", null, "id = ?", arrayOf(id), null, null, null).use { c ->
            if (c.moveToFirst()) c.toWater() else null
        }

    fun deleteWater(id: String): Int = writableDatabase.delete("water", "id = ?", arrayOf(id))

    fun waterBetween(fromDay: String, toDay: String): List<WaterEntry> =
        readableDatabase.query("water", null, "day >= ? AND day <= ?", arrayOf(fromDay, toDay), null, null, "ts ASC")
            .use { c -> buildList { while (c.moveToNext()) add(c.toWater()) } }

    private fun Cursor.str(col: String): String = getString(getColumnIndexOrThrow(col)) ?: ""
    private fun Cursor.dbl(col: String): Double = getDouble(getColumnIndexOrThrow(col))
    private fun Cursor.lng(col: String): Long = getLong(getColumnIndexOrThrow(col))

    private fun Cursor.toFood() = FoodEntry(
        id = str("id"), ts = lng("ts"), day = str("day"), meal = Meal.fromName(str("meal")),
        name = str("name"), portion = str("portion"), kcal = dbl("kcal"), proteinG = dbl("protein"),
        carbsG = dbl("carbs"), fatG = dbl("fat"), fiberG = dbl("fiber"), confidence = str("confidence"),
        source = str("source"), notes = str("notes"), updatedTs = lng("updated"),
    )

    private fun Cursor.toWater() = WaterEntry(id = str("id"), ts = lng("ts"), day = str("day"), ml = lng("ml").toInt())

    companion object {
        const val DB_NAME = "noop_nutrition.db"
        private const val VERSION = 1

        @Volatile private var instance: NutritionDb? = null

        fun get(ctx: Context): NutritionDb =
            instance ?: synchronized(this) { instance ?: NutritionDb(ctx).also { instance = it } }
    }
}
