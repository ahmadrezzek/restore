package com.ispmanager.app.data

import java.util.Locale

enum class Lang(val code: String) {
    EN("en"), AR("ar");

    companion object {
        fun from(code: String?) = entries.firstOrNull { it.code == code } ?: EN
    }
}

/** The language the app is showing right now (also read by the background service). */
object I18n {
    @Volatile
    var current: Lang = Lang.EN
}

/**
 * Translates an English UI text. The English text is the key; texts with values use
 * plain %s placeholders, so the Arabic version must keep the values in the same order.
 */
fun translate(lang: Lang, en: String, vararg args: Any?): String {
    val base = if (lang == Lang.AR) ArabicStrings.map[en] ?: en else en
    if (args.isEmpty()) return base
    return try {
        String.format(Locale.US, base, *args)
    } catch (e: Exception) {
        base
    }
}

fun tr(en: String, vararg args: Any?): String = translate(I18n.current, en, *args)

class AppPrefs(context: android.content.Context) {
    private val prefs = context.getSharedPreferences("app_prefs", android.content.Context.MODE_PRIVATE)

    var language: Lang
        get() = Lang.from(prefs.getString("lang", "en"))
        set(v) = prefs.edit().putString("lang", v.code).apply()

    /** Name of the WAN interface chosen by the user. Empty means "detect it from the default route". */
    var wanPort: String
        get() = prefs.getString("wan", "") ?: ""
        set(v) = prefs.edit().putString("wan", v).apply()

    /** 0 = follow the phone, 1 = light, 2 = dark. */
    var theme: Int
        get() = prefs.getInt("theme", 2)
        set(v) = prefs.edit().putInt("theme", v).apply()

    /** Text size: 0 = small, 1 = normal, 2 = large. */
    var fontSize: Int
        get() = prefs.getInt("font", 1)
        set(v) = prefs.edit().putInt("font", v).apply()

    var lockEnabled: Boolean
        get() = prefs.getBoolean("lock", false)
        set(v) = prefs.edit().putBoolean("lock", v).apply()

    var autoBackup: Boolean
        get() = prefs.getBoolean("auto_backup", false)
        set(v) = prefs.edit().putBoolean("auto_backup", v).apply()

    /** Sales report notifications at the end of each day and month. */
    var salesReports: Boolean
        get() = prefs.getBoolean("sales_reports", true)
        set(v) = prefs.edit().putBoolean("sales_reports", v).apply()

    var lastDailyReport: String
        get() = prefs.getString("last_daily_report", "") ?: ""
        set(v) = prefs.edit().putString("last_daily_report", v).apply()

    var lastMonthlyReport: String
        get() = prefs.getString("last_monthly_report", "") ?: ""
        set(v) = prefs.edit().putString("last_monthly_report", v).apply()

    var lastBackup: Long
        get() = prefs.getLong("last_backup", 0L)
        set(v) = prefs.edit().putLong("last_backup", v).apply()

    /** Days after the payment day before a subscriber appears in the "to cut off" list. */
    var cutoffDays: Int
        get() = prefs.getInt("cutoff", 5)
        set(v) = prefs.edit().putInt("cutoff", v).apply()

    /** Reminder text with {name}, {amount} and {day}. Empty means the built-in text. */
    var reminder: String
        get() = prefs.getString("reminder", "") ?: ""
        set(v) = prefs.edit().putString("reminder", v).apply()

    /** Name and phone of the network owner, printed on every receipt. */
    var networkName: String
        get() = prefs.getString("net_name", "") ?: ""
        set(v) = prefs.edit().putString("net_name", v).apply()

    var networkPhone: String
        get() = prefs.getString("net_phone", "") ?: ""
        set(v) = prefs.edit().putString("net_phone", v).apply()

    /** Bluetooth address of the receipt printer chosen last time. */
    var printerAddress: String
        get() = prefs.getString("printer", "") ?: ""
        set(v) = prefs.edit().putString("printer", v).apply()

    /** Calling code of the owner's country, added to local numbers for WhatsApp. */
    var countryCode: String
        get() = prefs.getString("country", "963") ?: "963"
        set(v) = prefs.edit().putString("country", v).apply()
}
