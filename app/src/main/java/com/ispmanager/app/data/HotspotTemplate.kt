package com.ispmanager.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** One point-of-sale entry shown on the hotspot pages (e.g. a shop that sells cards). */
data class PosEntry(val name: String, val note: String = "")

/** One admin/maintenance contact number shown on the hotspot pages. */
data class AdminNumber(val label: String, val number: String)

/**
 * The account-wide content used to build the hotspot login/status/logout pages.
 * One record per account (not per router): pushing to any router uses the same
 * chosen skin and the same fields.
 */
data class HotspotTemplateData(
    val networkName: String = "",
    val welcome: String = "",
    val pos: List<PosEntry> = emptyList(),
    val adminNumbers: List<AdminNumber> = emptyList(),
    val skinId: Int = 1
)

/** The three layout families a skin can use; each skin also has its own color palette. */
enum class SkinLayout { CENTERED_CARD, FULL_BLEED_BANNER, SPLIT_PANEL }

/** A skin's color palette. Each value is a `"#RRGGBB"` string. */
data class SkinPalette(val bg: String, val card: String, val accent: String, val text: String, val muted: String)

/** One finished visual skin an account can pick for its hotspot pages. */
data class HotspotSkin(val id: Int, val name: String, val palette: SkinPalette, val layout: SkinLayout)

/** Reads and writes the account's [HotspotTemplateData] as one JSON blob in SharedPreferences. */
class HotspotTemplateStore(private val context: Context) {
    private val prefs get() = context.getSharedPreferences("hotspot_template", Context.MODE_PRIVATE)

    fun load(accountId: Long): HotspotTemplateData {
        val raw = prefs.getString("account:$accountId", null) ?: return HotspotTemplateData()
        return try {
            val obj = JSONObject(raw)
            val posArr = obj.optJSONArray("pos") ?: JSONArray()
            val pos = (0 until posArr.length()).map {
                val o = posArr.getJSONObject(it)
                PosEntry(o.optString("name"), o.optString("note"))
            }
            val adminArr = obj.optJSONArray("adminNumbers") ?: JSONArray()
            val adminNumbers = (0 until adminArr.length()).map {
                val o = adminArr.getJSONObject(it)
                AdminNumber(o.optString("label"), o.optString("number"))
            }
            HotspotTemplateData(
                networkName = obj.optString("networkName"),
                welcome = obj.optString("welcome"),
                pos = pos,
                adminNumbers = adminNumbers,
                skinId = obj.optInt("skinId", 1)
            )
        } catch (e: Exception) {
            HotspotTemplateData()
        }
    }

    fun save(accountId: Long, data: HotspotTemplateData) {
        val posArr = JSONArray()
        data.pos.forEach { posArr.put(JSONObject().put("name", it.name).put("note", it.note)) }
        val adminArr = JSONArray()
        data.adminNumbers.forEach { adminArr.put(JSONObject().put("label", it.label).put("number", it.number)) }
        val obj = JSONObject()
            .put("networkName", data.networkName)
            .put("welcome", data.welcome)
            .put("pos", posArr)
            .put("adminNumbers", adminArr)
            .put("skinId", data.skinId)
        prefs.edit().putString("account:$accountId", obj.toString()).apply()
    }
}
