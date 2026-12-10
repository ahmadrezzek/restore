package com.ispmanager.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** One sale: a hotspot card used for the first time, or a broadband month paid. [date] is yyyy-MM-dd. */
data class SaleEntry(val id: String, val date: String, val kind: String, val amount: Double, val ref: String) {
    companion object {
        const val HOTSPOT = "hotspot"
        const val BROADBAND = "broadband"
    }
}

/**
 * The sales ledger. It is kept on the phone so deleting expired cards or changing a subscriber's months does not erase
 * what was sold. An entry has a fixed id, so recording the same sale twice changes nothing.
 */
class SalesStore(context: Context) {
    private val prefs = context.getSharedPreferences("sales_v1", Context.MODE_PRIVATE)

    @Synchronized
    fun all(): List<SaleEntry> {
        val text = prefs.getString("entries", null) ?: return emptyList()
        return try {
            val arr = JSONArray(text)
            (0 until arr.length()).map {
                val o = arr.getJSONObject(it)
                SaleEntry(o.getString("i"), o.getString("d"), o.getString("k"), o.getDouble("a"), o.optString("r"))
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun save(list: List<SaleEntry>) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("i", it.id).put("d", it.date).put("k", it.kind).put("a", it.amount).put("r", it.ref)) }
        prefs.edit().putString("entries", arr.toString()).apply()
    }

    /** Adds entries that are not there yet. An existing id keeps its first date and amount. */
    @Synchronized
    fun addNew(entries: List<SaleEntry>): List<SaleEntry> {
        val current = all()
        val known = current.map { it.id }.toSet()
        val fresh = entries.filter { it.id !in known }.distinctBy { it.id }
        if (fresh.isNotEmpty()) save(current + fresh)
        return current + fresh
    }

    /** Records the cards used for the first time, at the price written on the card. */
    fun recordCards(list: List<HotspotCard>): List<SaleEntry> {
        val entries = list.mapNotNull { c ->
            val first = c.firstTime ?: return@mapNotNull null
            val price = CardCodec.priceNumber(c.price) ?: return@mapNotNull null
            SaleEntry("hs:" + c.name + ":" + c.batch, first.toLocalDate().toString(), SaleEntry.HOTSPOT, price, c.name)
        }
        return addNew(entries)
    }

    @Synchronized
    fun remove(id: String): List<SaleEntry> {
        val left = all().filter { it.id != id }
        save(left)
        return left
    }
}
