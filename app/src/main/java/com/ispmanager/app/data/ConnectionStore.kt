package com.ispmanager.app.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONArray
import org.json.JSONObject

/** Saved routers, stored encrypted on the phone (passwords included). */
class ConnectionStore(context: Context) {
    private val prefs: SharedPreferences = EncryptedSharedPreferences.create(
        context,
        "router_prefs",
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )

    fun loadAll(): List<RouterConn> {
        val text = prefs.getString("routers", null) ?: return emptyList()
        return try {
            val arr = JSONArray(text)
            (0 until arr.length()).map {
                val o = arr.getJSONObject(it)
                RouterConn(
                    id = o.getString("id"),
                    name = o.optString("name"),
                    host = o.optString("host"),
                    port = o.optInt("port", 8443),
                    username = o.optString("username"),
                    password = o.optString("password"),
                    useHttps = o.optBoolean("https", true),
                    certFingerprint = o.optString("fp").ifBlank { null }
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun saveAll(list: List<RouterConn>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(
                JSONObject()
                    .put("id", it.id)
                    .put("name", it.name)
                    .put("host", it.host)
                    .put("port", it.port)
                    .put("username", it.username)
                    .put("password", it.password)
                    .put("https", it.useHttps)
                    .put("fp", it.certFingerprint ?: "")
            )
        }
        prefs.edit().putString("routers", arr.toString()).apply()
    }

    fun loadActiveId(): String? = prefs.getString("active", null)

    fun saveActiveId(id: String?) {
        prefs.edit().putString("active", id).apply()
    }
}
