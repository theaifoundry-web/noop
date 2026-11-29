package com.noop.nutrition

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fork: several photos per coach message, and only the newest photo message keeps its photos in the history. */
class CoachPhotosTest {
    private fun img() = JSONObject().put("type", "image").put("source", JSONObject().put("type", "base64").put("data", "xx"))
    private fun text(t: String) = JSONObject().put("type", "text").put("text", t)
    private fun user(vararg blocks: JSONObject) = JSONObject().put("role", "user").put("content", JSONArray().apply { blocks.forEach { put(it) } })
    private fun assistant(t: String) = JSONObject().put("role", "assistant").put("content", JSONArray().put(text(t)))
    private fun images(turn: JSONObject): Int {
        val c = turn.getJSONArray("content")
        return (0 until c.length()).count { c.getJSONObject(it).optString("type") == "image" }
    }

    @Test fun olderPhotoMessagesKeepOnlyANote() {
        val h = JSONArray()
            .put(user(img(), img(), text("lunch")))
            .put(assistant("Logged lunch."))
            .put(user(text("how did I sleep?")))
            .put(assistant("Fine."))
            .put(user(img(), img(), img(), text("dinner")))
        NutritionCoach.stripOlderPhotos(h)
        assertEquals(0, images(h.getJSONObject(0)))
        val c0 = h.getJSONObject(0).getJSONArray("content")
        assertEquals("lunch", c0.getJSONObject(0).getString("text"))
        assertTrue(c0.getJSONObject(c0.length() - 1).getString("text").startsWith("(2 photos sent here earlier"))
        assertEquals(3, images(h.getJSONObject(4)))
        assertEquals(1, h.getJSONObject(2).getJSONArray("content").length())
        // Running it again changes nothing.
        val before = h.toString()
        NutritionCoach.stripOlderPhotos(h)
        assertEquals(before, h.toString())
    }

    @Test fun limitIsSeveralPhotos() {
        assertTrue(NutritionCoach.MAX_PHOTOS in 2..10)
    }
}
