package com.ispmanager.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Small local history of what the monitor saw (outages, recoveries, port problems). */
class EventLog(context: Context) {
    private val prefs = context.getSharedPreferences("event_log_v2", Context.MODE_PRIVATE)

    @Synchronized
    fun all(): List<AlertEvent> {
        val text = prefs.getString("events", null) ?: return emptyList()
        return try {
            val arr = JSONArray(text)
            (0 until arr.length()).map {
                val o = arr.getJSONObject(it)
                val a = o.optJSONArray("a") ?: JSONArray()
                AlertEvent(o.getLong("t"), o.optString("k"), (0 until a.length()).map { i -> a.optString(i) })
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    @Synchronized
    fun add(events: List<AlertEvent>) {
        if (events.isEmpty()) return
        val merged = (events + all()).take(200)
        val arr = JSONArray()
        merged.forEach {
            arr.put(JSONObject().put("t", it.time).put("k", it.kind).put("a", JSONArray(it.args)))
        }
        prefs.edit().putString("events", arr.toString()).apply()
    }

    @Synchronized
    fun clear() {
        prefs.edit().remove("events").apply()
    }
}
