package com.ispmanager.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** One value printed on a template card. x and y are the centre as a share of the card (0..1); size is a share of the card height. */
data class FieldPos(val key: String, val x: Float, val y: Float, val size: Float, val white: Boolean, val show: Boolean) {
    companion object {
        val KEYS = listOf("user", "pass", "valid", "price", "network", "phone")
        fun defaults() = listOf(
            FieldPos("user", 0.5f, 0.42f, 0.14f, false, true),
            FieldPos("pass", 0.5f, 0.62f, 0.14f, false, true),
            FieldPos("valid", 0.3f, 0.85f, 0.08f, false, true),
            FieldPos("price", 0.75f, 0.85f, 0.08f, false, true),
            FieldPos("network", 0.5f, 0.1f, 0.09f, false, true),
            FieldPos("phone", 0.5f, 0.94f, 0.06f, false, true)
        )
    }
}

/** The card picture the owner picked from the phone, and where the values go on it. Stored on the phone only. */
class CardTemplate(private val context: Context) {
    private val file get() = File(context.filesDir, "card-template.jpg")
    private val prefs get() = context.getSharedPreferences("card_template", Context.MODE_PRIVATE)

    fun hasImage() = file.exists()

    fun bitmap(): Bitmap? = if (file.exists()) BitmapFactory.decodeFile(file.path) else null

    /** Copies the picked picture, shrunk to a size that is sharp on paper but small in a PDF. */
    fun saveFrom(uri: Uri) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 1400) sample *= 2
        val bmp = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: throw IllegalStateException("Cannot read that picture")
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
    }

    fun remove() { file.delete() }

    /** The design the owner chose, kept on the phone so it is set once, before the cards are made. */
    fun spec(): SheetSpec = SheetSpec(
        widthMm = prefs.getFloat("w", 85f), heightMm = prefs.getFloat("h", 50f), design = prefs.getInt("design", 10),
        showPrice = prefs.getBoolean("price", true), showValidity = prefs.getBoolean("valid", true), showProfile = prefs.getBoolean("profile", false),
        template = bitmap(), fields = fields()
    )

    fun saveSpec(s: SheetSpec) {
        prefs.edit().putFloat("w", s.widthMm).putFloat("h", s.heightMm).putInt("design", s.design)
            .putBoolean("price", s.showPrice).putBoolean("valid", s.showValidity).putBoolean("profile", s.showProfile).apply()
    }

    fun unit(): String = prefs.getString("unit", "") ?: ""
    fun saveUnit(u: String) { prefs.edit().putString("unit", u).apply() }

    fun fields(): List<FieldPos> {
        val raw = prefs.getString("fields", null) ?: return FieldPos.defaults()
        return try {
            val arr = JSONArray(raw)
            val saved = (0 until arr.length()).map { arr.getJSONObject(it) }.associate {
                it.getString("k") to FieldPos(it.getString("k"), it.getDouble("x").toFloat(), it.getDouble("y").toFloat(), it.getDouble("s").toFloat(), it.getBoolean("w"), it.getBoolean("v"))
            }
            FieldPos.defaults().map { saved[it.key] ?: it }
        } catch (e: Exception) {
            FieldPos.defaults()
        }
    }

    fun saveFields(list: List<FieldPos>) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("k", it.key).put("x", it.x.toDouble()).put("y", it.y.toDouble()).put("s", it.size.toDouble()).put("w", it.white).put("v", it.show)) }
        prefs.edit().putString("fields", arr.toString()).apply()
    }
}
