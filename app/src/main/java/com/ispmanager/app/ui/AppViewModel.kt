package com.ispmanager.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ispmanager.app.data.AlertEvent
import com.ispmanager.app.data.AppPrefs
import com.ispmanager.app.data.CommentCodec
import com.ispmanager.app.data.ConnectionStore
import com.ispmanager.app.data.Csv
import com.ispmanager.app.data.DishWatch
import com.ispmanager.app.data.EventLog
import com.ispmanager.app.data.I18n
import com.ispmanager.app.data.ImportRow
import com.ispmanager.app.data.Lang
import com.ispmanager.app.data.PayInfo
import com.ispmanager.app.data.PingResult
import com.ispmanager.app.data.Port
import com.ispmanager.app.data.Profile
import com.ispmanager.app.data.ResourceInfo
import com.ispmanager.app.data.RouterApi
import com.ispmanager.app.data.RouterConn
import com.ispmanager.app.data.RouterFile
import com.ispmanager.app.data.Sector
import com.ispmanager.app.data.SectorCodec
import com.ispmanager.app.data.Subscriber
import com.ispmanager.app.data.tr
import com.ispmanager.app.data.ActivityEntry
import com.ispmanager.app.data.ActivityLog
import com.ispmanager.app.data.QualitySample
import com.ispmanager.app.data.QualityStore
import com.ispmanager.app.data.SecurityInfo
import com.ispmanager.app.data.UsageStore
import com.ispmanager.app.data.WidgetState
import com.ispmanager.app.data.PayKind
import com.ispmanager.app.data.rosSeconds
import com.ispmanager.app.data.durationAr
import com.ispmanager.app.data.secondsSince
import com.ispmanager.app.data.disconnectHint
import com.ispmanager.app.data.mbps
import com.ispmanager.app.data.payStatus
import com.ispmanager.app.service.StatusWidget
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Values typed in the add / edit subscriber form. */
data class SubForm(
    val name: String,
    val phone: String,
    val username: String,
    val password: String,
    val profile: String,
    val sector: String,
    val dishIp: String,
    val day: String,
    val fee: String,
    val paid: Boolean,
    val enabled: Boolean,
    val dishMac: String = "",
    val discount: String = ""
) {
    fun toInfo(existing: PayInfo?): PayInfo {
        val today = LocalDate.now()
        var info = PayInfo(
            name = name.trim(),
            phone = phone.trim(),
            day = day.trim().toIntOrNull()?.coerceIn(1, 28),
            fee = fee.trim().toDoubleOrNull(),
            sector = sector.trim().toIntOrNull(),
            dishIp = dishIp.trim(),
            months = existing?.months ?: emptyMap(),
            until = existing?.until,
            dishMac = CommentCodec.normalizeMac(dishMac),
            discount = discount.trim().toDoubleOrNull()?.takeIf { it > 0 }
        )
        if (existing == null) info = info.withMonth(today.year, today.monthValue, paid)
        return info
    }
}

/** What a subscriber looked like before an action, so the action can be undone. */
data class SubSnap(val id: String, val username: String, val disabled: Boolean, val profile: String, val comment: String, val online: Boolean)

data class UndoAction(val label: String, val snaps: List<SubSnap>)

/** One subscriber in the "top users right now" card. Speeds are bits per second. */
data class TopUser(val id: String, val label: String, val down: Long, val up: Long)

/** What the person chose in the card form. */
data class CardSpec(
    val profile: String,
    val count: Int,
    val prefix: String,
    /** Price in USD as text, empty when none. */
    val price: String = "",
    val nameLen: Int,
    /** 0 = digits, 1 = letters, 2 = letters and digits. */
    val nameMode: Int,
    /** 0 = same as the code, 1 = a separate password, 2 = none. */
    val passMode: Int,
    val passLen: Int,
    val passMode2: Int,
    val validityValue: Int,
    /** "h" or "d". */
    val validityUnit: String,
    val limitHours: Int?,
    val limitMb: Int?
) {
    private fun chars(mode: Int) = when (mode) { 0 -> "0123456789"; 1 -> "abcdefghjkmnpqrstuvwxyz"; else -> "23456789abcdefghjkmnpqrstuvwxyz" }
    fun nameChars() = chars(nameMode)
    fun passChars() = chars(passMode2)
    fun validity() = "$validityValue$validityUnit"
    fun limitUptime() = limitHours?.let { "${it}h" }.orEmpty()
    fun limitBytes() = limitMb?.let { (it.toLong() * 1048576L).toString() }.orEmpty()
}

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val store = ConnectionStore(app)
    private val appPrefs = AppPrefs(app)
    private val eventLog = EventLog(app)
    private val salesStore = com.ispmanager.app.data.SalesStore(app)
    val sales = MutableStateFlow(salesStore.all())
    private val activityLog = ActivityLog(app)
    private val usageStore = UsageStore(app)
    private val qualityStore = QualityStore(app)
    private val sectorSecrets = com.ispmanager.app.data.SectorSecrets(app)
    private val sectorStore = com.ispmanager.app.data.SectorReportStore(app)
    val sectorReports = MutableStateFlow(sectorStore.all())
    /** Host of the sector being read over SSH, or null. */
    val sectorBusy = MutableStateFlow<String?>(null)
    private val widget = WidgetState(app)
    private val application = app

    val language = MutableStateFlow(appPrefs.language)
    val theme = MutableStateFlow(appPrefs.theme)
    val fontSize = MutableStateFlow(appPrefs.fontSize)
    val lockEnabled = MutableStateFlow(appPrefs.lockEnabled)
    val autoBackup = MutableStateFlow(appPrefs.autoBackup)
    val cutoffDays = MutableStateFlow(appPrefs.cutoffDays)
    val reminder = MutableStateFlow(appPrefs.reminder)
    val networkName = MutableStateFlow(appPrefs.networkName)
    val networkPhone = MutableStateFlow(appPrefs.networkPhone)
    val countryCode = MutableStateFlow(appPrefs.countryCode.also { Dialing.code = it })
    val undo = MutableStateFlow<UndoAction?>(null)
    val activity = MutableStateFlow<List<ActivityEntry>>(activityLog.all())
    val security = MutableStateFlow<SecurityInfo?>(null)
    val connections = MutableStateFlow(store.loadAll())
    val activeId = MutableStateFlow(store.loadActiveId())
    val subscribers = MutableStateFlow<List<Subscriber>>(emptyList())
    val profiles = MutableStateFlow<List<Profile>>(emptyList())
    val sectors = MutableStateFlow<List<Sector>>(emptyList())
    val dishes = MutableStateFlow<List<DishWatch>>(emptyList())
    val freeQueues = MutableStateFlow<List<com.ispmanager.app.data.FreeQueue>>(emptyList())
    val ports = MutableStateFlow<List<Port>>(emptyList())
    val portHistory = MutableStateFlow<Map<String, List<Pair<Long, Long>>>>(emptyMap())
    val portError = MutableStateFlow<String?>(null)
    val resource = MutableStateFlow<ResourceInfo?>(null)
    val backups = MutableStateFlow<List<RouterFile>>(emptyList())
    val events = MutableStateFlow<List<AlertEvent>>(emptyList())
    val loading = MutableStateFlow(false)
    val message = MutableStateFlow<String?>(null)

    /** WAN interface in use, and its last samples as (download, upload) bits per second. */
    val wanName = MutableStateFlow<String?>(null)
    val wanHistory = MutableStateFlow<List<Pair<Long, Long>>>(emptyList())
    val topUsers = MutableStateFlow<List<TopUser>>(emptyList())
    val dashError = MutableStateFlow<String?>(null)

    /** Live traffic of the subscriber page, as (download, upload) bits per second. */
    val subTraffic = MutableStateFlow<List<Pair<Long, Long>>>(emptyList())

    private var apiCache: Pair<RouterConn, RouterApi>? = null
    private var portTick = 0
    private var dashTick = 0

    init {
        I18n.current = appPrefs.language
        events.value = eventLog.all()
        if (activeConn() != null) refresh()
    }

    // ---- language ------------------------------------------------------------

    fun setLanguage(l: Lang) {
        I18n.current = l
        appPrefs.language = l
        language.value = l
    }

    fun setTheme(v: Int) { appPrefs.theme = v; theme.value = v }
    fun setFontSize(v: Int) { appPrefs.fontSize = v; fontSize.value = v }
    fun setLock(v: Boolean) { appPrefs.lockEnabled = v; lockEnabled.value = v }
    val salesReports = MutableStateFlow(appPrefs.salesReports)
    fun setSalesReports(v: Boolean) { appPrefs.salesReports = v; salesReports.value = v }
    fun setAutoBackup(v: Boolean) { appPrefs.autoBackup = v; autoBackup.value = v }
    fun setCutoffDays(v: Int) { appPrefs.cutoffDays = v; cutoffDays.value = v }
    fun setReminder(v: String) { appPrefs.reminder = v; reminder.value = v }
    fun setNetwork(name: String, phone: String) {
        appPrefs.networkName = name; networkName.value = name
        appPrefs.networkPhone = phone; networkPhone.value = phone
    }
    /** Calling code added to local numbers that start with 0. Digits only, no + or 00. Empty leaves numbers as typed. */
    fun setCountryCode(v: String) {
        val clean = normalizeDigits(v).filter { it.isDigit() }.take(4)
        appPrefs.countryCode = clean; countryCode.value = clean; Dialing.code = clean
    }
    fun printerAddress(): String = appPrefs.printerAddress
    fun setPrinterAddress(v: String) { appPrefs.printerAddress = v }

    // ---- activity log and undo ------------------------------------------------

    fun logAct(text: String) {
        activityLog.add(text)
        activity.value = activityLog.all()
    }

    fun clearActivity() {
        activityLog.clear()
        activity.value = emptyList()
    }

    private fun snap(list: List<Subscriber>) =
        list.map { SubSnap(it.id, it.username, it.disabled, it.profile, it.rawComment, it.online) }

    private fun offerUndo(label: String, before: List<Subscriber>) {
        undo.value = UndoAction(label, snap(before))
    }

    fun dismissUndo() { undo.value = null }

    /** Puts the subscribers back as they were before the last action. */
    fun undoLast() {
        val u = undo.value ?: return
        undo.value = null
        exec(tr("Undone")) { a ->
            for (s in u.snaps) {
                try {
                    a.patchSecret(s.id, mapOf("disabled" to s.disabled.toString(), "profile" to s.profile, "comment" to s.comment))
                    if (s.online) a.kick(s.username)
                } catch (e: Exception) { /* skip this one */ }
            }
            logAct(tr("Undone: %s", u.label))
            load(a)
        }
    }

    // ---- grace period, overdue list --------------------------------------------

    fun extend(s: Subscriber, days: Int?) = exec(
        if (days == null) tr("Extension removed") else tr("Extended by %s days", days)
    ) { a ->
        offerUndo(tr("Extension for %s", s.label), listOf(s))
        val info = s.info.copy(until = days?.let { LocalDate.now().plusDays(it.toLong()) })
        a.patchSecret(s.id, mapOf("comment" to CommentCodec.encode(info)))
        logAct(if (days == null) tr("%s: extension removed", s.label) else tr("%s: extended by %s days", s.label, days))
        load(a)
    }

    /** Subscribers who are late by more than the chosen days, with how many days late they are. */
    fun cutoffList(): List<Pair<Subscriber, Int>> {
        val today = LocalDate.now()
        val grace = cutoffDays.value
        return subscribers.value.filter { !it.disabled && payStatus(it.info).kind == PayKind.UNPAID }.mapNotNull { s ->
            val late = s.info.day?.let { today.dayOfMonth - it } ?: return@mapNotNull null
            if (late >= grace) s to late else null
        }.sortedByDescending { it.second }
    }

    // ---- usage, quality, security -----------------------------------------------

    fun usageDays(user: String, days: Int = 14) = usageStore.userDays(user, days)
    fun monthUsage() = usageStore.monthTotals()
    fun hasUsage() = usageStore.hasData()
    fun quality(key: String) = qualityStore.get(key)

    fun runQuality(key: String, address: String, onDone: (String) -> Unit) {
        val a = api() ?: return onDone(tr("No router selected."))
        viewModelScope.launch {
            try {
                val r = a.ping(address, 10)
                qualityStore.add(key, QualitySample(System.currentTimeMillis(), r.avgMs, r.lossPercent))
                onDone("")
            } catch (e: Exception) {
                onDone(e.message ?: tr("Ping failed"))
            }
        }
    }

    // ---- complaint report -----------------------------------------------------------

    /** progress 0..1 while measuring; text is set when the report is ready. */
    data class ReportState(val running: Boolean, val progress: Float, val text: String = "", val error: String = "")

    val report = MutableStateFlow<ReportState?>(null)
    private var reportJob: kotlinx.coroutines.Job? = null

    fun clearReport() {
        reportJob?.cancel()
        report.value = null
    }

    /** Measures the subscriber's line for [seconds] and builds an Arabic message for him. */
    fun runReport(s: Subscriber, seconds: Int = 300) {
        val a = api() ?: return
        reportJob?.cancel()
        report.value = ReportState(true, 0f)
        reportJob = viewModelScope.launch {
            try {
                val downs = mutableListOf<Long>()
                val ups = mutableListOf<Long>()
                var ping: PingResult? = null
                if (s.online) {
                    val name = "<pppoe-${s.username}>"
                    val start = System.currentTimeMillis()
                    while (true) {
                        val el = (System.currentTimeMillis() - start) / 1000
                        if (el >= seconds) break
                        try {
                            a.trafficNow(listOf(name))[name]?.let { downs += it.second; ups += it.first }
                        } catch (e: Exception) { /* skip one sample */ }
                        report.value = ReportState(true, (el.toFloat() / seconds).coerceIn(0f, 1f))
                        kotlinx.coroutines.delay(2000)
                    }
                    ping = try { a.ping(s.address, 10) } catch (e: Exception) { null }
                }
                val prof = profiles.value.firstOrNull { it.name == s.profile }
                // Bytes carried by the PPPoE interface since this session connected (reset on reconnect).
                val session = if (s.online) try { a.pppCounters()[s.username] } catch (e: Exception) { null } else null
                val dish = dishes.value.firstOrNull { it.user == s.username }
                val sector = sectors.value.firstOrNull { it.num == s.info.sector }
                report.value = ReportState(false, 1f, buildReportAr(s, prof, downs, ups, ping, session, dish, sector, seconds))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                report.value = ReportState(false, 0f, error = e.message ?: tr("Request failed"))
            }
        }
    }

    private fun buildReportAr(
        s: Subscriber, prof: Profile?, downs: List<Long>, ups: List<Long>, ping: PingResult?,
        session: Pair<Long, Long>?, dish: DishWatch?, sector: Sector?, seconds: Int
    ): String {
        val sb = StringBuilder()
        sb.append("مرحباً ").append(s.label).append("،\n")
        sb.append("هذا تقرير عن اشتراكك في الإنترنت:\n\n")
        sb.append("• الحساب: ").append(s.username).append("\n")
        val rate = prof?.rateLimit.orEmpty()
        sb.append("• الباقة: ").append(s.profile)
        if (rate.isNotBlank()) sb.append(" (").append(rate).append(")")
        sb.append("\n")
        if (s.online) {
            val up = rosSeconds(s.uptime)
            sb.append("• الحالة: متصل")
            if (up > 0) sb.append(" منذ ").append(durationAr(up))
            sb.append("\n")
        } else {
            val off = secondsSince(s.lastLoggedOut)
            sb.append("• الحالة: غير متصل")
            if (off != null) sb.append(" منذ ").append(durationAr(off))
            sb.append("\n")
            disconnectHint(s.lastReason)?.let { sb.append("• سبب آخر انقطاع: ").append(it.second).append("\n") }
        }
        if (downs.isNotEmpty()) {
            sb.append("\nقياس السرعة الفعلية لمدة ").append(durationAr(seconds.toLong())).append(":\n")
            sb.append("• متوسط التحميل: ").append(mbps(downs.average().toLong())).append(" ميغابت/ث\n")
            sb.append("• أعلى تحميل: ").append(mbps(downs.max())).append(" ميغابت/ث\n")
            sb.append("• متوسط الرفع: ").append(mbps(ups.average().toLong())).append(" ميغابت/ث\n")
            sb.append("• أعلى رفع: ").append(mbps(ups.max())).append(" ميغابت/ث\n")
        }
        if (ping != null) {
            sb.append("\nجودة الخط:\n")
            if (ping.avgMs == null) sb.append("• لا يوجد رد على الاختبار\n")
            else {
                sb.append("• زمن الاستجابة: ").append(String.format(java.util.Locale.US, "%.1f", ping.avgMs)).append(" ms\n")
                sb.append("• فقد الحزم: ").append(ping.lossPercent).append("%\n")
            }
        }
        if (session != null) {
            val up = rosSeconds(s.uptime)
            sb.append("\nالاستهلاك منذ اتصال الحساب")
            if (up > 0) sb.append(" (منذ ").append(durationAr(up)).append(")")
            sb.append(":\n• تحميل: ").append(formatBytes(session.first)).append("\n• رفع: ").append(formatBytes(session.second)).append("\n")
        }
        val findings = mutableListOf<String>()
        if (sector != null && sector.isDown) findings += "السكتر الذي تتصل به متوقف حالياً وسنعالج العطل."
        if (dish != null && dish.isDown) findings += "جهاز الاستقبال (الصحن) لا يستجيب، تأكد من وصل الكهرباء والكبل."
        if (ping != null && ping.lossPercent >= 5) findings += "هناك فقد في الحزم قد يسبب بطئاً أو تقطعاً."
        if (downs.isNotEmpty() && prof != null) {
            val limit = prof.rateLimit.substringAfter("/", "").substringBefore(" ")
            val cap = parseRateBps(limit)
            if (cap > 0 && downs.max() >= cap * 0.85) findings += "استهلاكك وصل إلى حد باقتك، السرعة طبيعية ضمن الباقة."
        }
        if (findings.isEmpty() && s.online) findings += "لا توجد مشكلة ظاهرة من جهتنا، يرجى إعادة تشغيل الراوتر لديك وتجربة جهاز آخر."
        if (findings.isNotEmpty()) {
            sb.append("\nالملاحظات:\n")
            findings.forEach { sb.append("• ").append(it).append("\n") }
        }
        return sb.toString().trim()
    }

    /** "8M" -> 8_000_000; "512k" -> 512_000. Returns 0 when it cannot be read. */
    private fun parseRateBps(t: String): Long {
        val m = Regex("^(\\d+(?:\\.\\d+)?)([kKmMgG]?)$").find(t.trim()) ?: return 0
        val n = m.groupValues[1].toDouble()
        return (n * when (m.groupValues[2].lowercase()) { "k" -> 1e3; "m" -> 1e6; "g" -> 1e9; else -> 1.0 }).toLong()
    }

    // ---- open speed ----------------------------------------------------------------

    fun freeAll() = freeQueues.value.firstOrNull { it.name == "free-all" }
    fun freeOf(user: String) = freeQueues.value.firstOrNull { it.name == "free-u-$user" }

    fun saveFree(name: String, target: String, time: String, active: Boolean, msg: String) = exec(msg) { a ->
        val ex = freeQueues.value.firstOrNull { it.name == name }
        a.saveFreeQueue(ex?.id, name, target, time, !active)
        freeQueues.value = a.listFreeQueues()
    }

    fun removeFree(q: com.ispmanager.app.data.FreeQueue) = exec(tr("Removed")) { a ->
        a.deleteQueue(q.id)
        freeQueues.value = a.listFreeQueues()
    }

    // ---- sector radios over SSH ------------------------------------------------------

    fun sshCreds(host: String) = sectorSecrets.get(host)

    fun saveSshCreds(host: String, c: com.ispmanager.app.data.SshCreds) {
        sectorSecrets.put(host, c)
        sectorBusy.value = sectorBusy.value // nudge collectors
        message.value = tr("Login saved")
    }

    fun clearSsh(host: String) {
        sectorSecrets.remove(host)
        sectorStore.remove(host)
        sectorReports.value = sectorStore.all()
    }

    fun fetchSectorReport(sec: Sector, quiet: Boolean = false) {
        val creds = sectorSecrets.get(sec.host) ?: return
        if (sectorBusy.value != null) return
        sectorBusy.value = sec.host
        viewModelScope.launch {
            try {
                val r = com.ispmanager.app.data.SectorSsh.fetch(sec.host, sec.brand, creds, sectorSecrets)
                sectorStore.save(sec.host, r)
                sectorReports.value = sectorStore.all()
                if (!quiet) message.value = tr("Sector report updated")
            } catch (e: Exception) {
                if (!quiet) message.value = e.message ?: tr("Cannot read the sector")
            } finally {
                sectorBusy.value = null
            }
        }
    }

    fun updateSectorRadio(
        sector: Sector, identity: String, ssid: String, password: String, frequency: String, width: String
    ) {
        val creds = sectorSecrets.get(sector.host) ?: return
        if (sectorBusy.value != null || !sector.brand.equals("mikrotik", true) && !sector.brand.equals("ubiquiti", true)) return
        sectorBusy.value = sector.host
        viewModelScope.launch {
            try {
                val ssh = com.ispmanager.app.data.SectorSsh
                if (sector.brand.equals("ubiquiti", true)) {
                    val saved = ssh.saveAirOsSector(sector.host, creds, sectorSecrets, identity, ssid, password, frequency, width)
                    message.value = if (saved) tr("Settings saved for the next reboot")
                    else tr("Reboot the sector before saving again")
                    return@launch
                }
                ssh.updateLegacyMikroTik(sector.host, creds, sectorSecrets, identity, ssid, password, frequency, width)
                message.value = tr("Sector acknowledged the update")
                val report = ssh.fetch(sector.host, sector.brand, creds, sectorSecrets)
                sectorStore.save(sector.host, report)
                sectorReports.value = sectorStore.all()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                message.value = tr("The sector update could not be verified. Read its settings before retrying.")
            } finally {
                sectorBusy.value = null
            }
        }
    }

    fun changeSectorLoginPassword(sector: Sector, password: String) {
        val creds = sectorSecrets.get(sector.host) ?: return
        if (sectorBusy.value != null || !sector.brand.equals("mikrotik", true) && !sector.brand.equals("ubiquiti", true)) return
        sectorBusy.value = sector.host
        viewModelScope.launch {
            try {
                val updated = if (sector.brand.equals("ubiquiti", true)) {
                    com.ispmanager.app.data.DishSsh.changePassword(sector.host, creds, password, sectorSecrets)
                    creds.copy(password = password)
                } else {
                    com.ispmanager.app.data.SectorSsh.changeMikroTikLogin(sector.host, creds, sectorSecrets, password)
                }
                sectorSecrets.put(sector.host, updated)
                message.value = tr("New SSH password verified and saved")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                message.value = tr("Could not verify the new SSH password. Check the device before retrying.")
            } finally {
                sectorBusy.value = null
            }
        }
    }

    // ---- receiver dishes: selection and bulk changes over SSH ---------------------------

    /** One line of progress for a radio. state: 0 waiting, 1 working, 2 done, 3 failed. */
    data class DishRun(val state: Int, val message: String = "", val ssid: String = "", val firmware: String = "", val station: Boolean = true, val platform: String = "", val radioMode: String = "", val firmwareImageHash: String = "")

    val dishSel = MutableStateFlow<Set<String>>(emptySet())
    val dishRuns = MutableStateFlow<Map<String, DishRun>>(emptyMap())
    val dishBusy = MutableStateFlow(false)
    /** Login used for the dishes in this session. Kept in memory only, never saved. */
    private var dishCreds: com.ispmanager.app.data.SshCreds? = null
    /** Radios whose login password was already changed in this session: key -> the password they have now. */
    private val dishChanged = mutableMapOf<String, String>()
    private val dishLimit = kotlinx.coroutines.sync.Semaphore(4)

    fun setDishSelection(users: Set<String>) { dishSel.value = users }

    fun clearDishSession() {
        dishCreds = null
        dishChanged.clear()
        dishRuns.value = emptyMap()
    }

    private fun setRun(key: String, r: DishRun) { dishRuns.value = dishRuns.value + (key to r) }

    private fun friendly(e: Throwable): String {
        val m = e.message.orEmpty()
        return when {
            m.contains("Auth", true) -> tr("Wrong username or password.")
            m.contains("timeout", true) || m.contains("refused", true) || m.contains("UnknownHost", true) ||
                m.contains("unreachable", true) || m.contains("No route", true) -> tr("Cannot reach the radio.")
            m.isBlank() -> e.javaClass.simpleName
            else -> tr(m)
        }
    }

    /** Runs [work] on each key, four at a time. Keys are dish usernames, or "sector:N" for a sector radio. */
    private fun dishJob(
        keys: List<String>,
        target: (String) -> Triple<String, com.ispmanager.app.data.SshCreds, com.ispmanager.app.data.SectorSecrets?>?,
        work: suspend (String, com.ispmanager.app.data.SshCreds, com.ispmanager.app.data.SectorSecrets?) -> DishRun
    ) {
        if (dishBusy.value) return
        dishBusy.value = true
        keys.forEach { setRun(it, DishRun(0)) }
        viewModelScope.launch {
            try {
                kotlinx.coroutines.coroutineScope {
                    keys.map { k ->
                        async {
                            dishLimit.acquire()
                            try {
                                setRun(k, DishRun(1))
                                val t = target(k)
                                val r = if (t == null) DishRun(3, tr("No address or login for this radio."))
                                else try { work(t.first, t.second, t.third) } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                                catch (e: Exception) { DishRun(3, friendly(e)) }
                                setRun(k, r)
                            } finally { dishLimit.release() }
                        }
                    }.forEach { it.await() }
                }
            } finally {
                dishBusy.value = false
            }
        }
    }

    private fun dishTarget(key: String): Triple<String, com.ispmanager.app.data.SshCreds, com.ispmanager.app.data.SectorSecrets?>? {
        val c = dishCreds ?: return null
        if (key.startsWith("sector:")) {
            val sec = sectors.value.firstOrNull { it.num.toString() == key.removePrefix("sector:") } ?: return null
            val sc = sectorSecrets.get(sec.host) ?: return null
            return Triple(sec.host, sc, sectorSecrets)
        }
        val host = subscribers.value.firstOrNull { it.username == key }?.info?.dishIp?.takeIf { it.isNotBlank() } ?: return null
        val own = dishChanged[key]
        return Triple(host, if (own != null) c.copy(password = own) else c, null)
    }

    /** Checks the login on every selected dish before anything is changed. */
    fun verifyDishes(users: List<String>, user: String, password: String) {
        if (dishBusy.value) return
        dishCreds = com.ispmanager.app.data.SshCreds(user.trim(), password, 22)
        dishChanged.clear()
        dishJob(users, { dishTarget(it) }) { host, c, sec ->
            val p = com.ispmanager.app.data.DishSsh.probe(host, c, sec)
            DishRun(2, "", p.ssid, p.firmware, p.isStation, p.platform, p.mode)
        }
    }

    fun updateDishFirmware(
        users: List<String>, image: android.net.Uri, platform: String, fromVersion: String, expectedVersion: String,
        approvedHash: String? = null
    ) {
        if (dishBusy.value || users.isEmpty() || dishCreds == null) return
        val targets = users.distinct().associateWith { dishTarget(it) }
        val hosts = targets.values.mapNotNull { it?.first }
        if (hosts.size != targets.size || hosts.distinct().size != hosts.size) {
            message.value = tr("Every selected radio needs a distinct address and login.")
            return
        }
        dishBusy.value = true
        viewModelScope.launch {
            val app = getApplication<Application>()
            var file: java.io.File? = null
            try {
                val stagedImage = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val staged = java.io.File.createTempFile("airOS-", ".bin", app.cacheDir)
                    file = staged
                    val digest = java.security.MessageDigest.getInstance("SHA-256")
                    val stream = app.contentResolver.openInputStream(image) ?: error(tr("Could not open the firmware file."))
                    stream.use { input ->
                        staged.outputStream().use { output ->
                            val buffer = ByteArray(64 * 1024)
                            var bytes = 0L
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                bytes += read
                                check(bytes <= 64L * 1024 * 1024) { tr("Firmware file is too large.") }
                                digest.update(buffer, 0, read)
                                output.write(buffer, 0, read)
                            }
                        }
                    }
                    val header = ByteArray(260)
                    java.io.DataInputStream(staged.inputStream()).use { it.readFully(header) }
                    check(header.size == 260 && String(header, 0, 4, Charsets.US_ASCII) == "OPEN") {
                        tr("This is not a supported legacy airOS firmware image.")
                    }
                    val imageVersion = String(header, 4, 256, Charsets.US_ASCII).substringBefore('\u0000').trim()
                    check(imageVersion == expectedVersion && imageVersion.substringBefore('.') == fromVersion.substringBefore('.')) {
                        tr("The image version or hardware family does not match.")
                    }
                    staged to digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
                }
                check(approvedHash == null || stagedImage.second == approvedHash) {
                    tr("The selected file differs from the one tested on the first radio.")
                }
                for ((user, target) in targets) {
                    val (host, creds) = checkNotNull(target)
                    setRun(user, DishRun(1, tr("Updating firmware and checking the radio…")))
                    try {
                        val result = com.ispmanager.app.data.DishSsh.updateFirmware(
                            host, creds, sectorSecrets, stagedImage.first, stagedImage.second, platform, fromVersion, expectedVersion
                        )
                        setRun(user, DishRun(2, tr("Firmware verified"), result.ssid, result.firmware, true, result.platform, result.mode, stagedImage.second))
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        setRun(user, DishRun(3, friendly(e)))
                        message.value = tr("Firmware update stopped at %s", user)
                        break
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                message.value = friendly(e)
            } finally {
                file?.delete()
                dishBusy.value = false
            }
        }
    }

    /** Read only: shows what the radio keeps for its users, to find out why a change was not applied. */
    fun inspectDishes(users: List<String>) {
        dishJob(users, { dishTarget(it) }) { host, c, sec ->
            DishRun(2, com.ispmanager.app.data.DishSsh.inspect(host, c, sec))
        }
    }

    fun changeDishPassword(users: List<String>, newPassword: String) {
        dishCreds ?: return
        dishJob(users, { dishTarget(it) }) { host, c, sec ->
            com.ispmanager.app.data.DishSsh.changePassword(host, c, newPassword, sec)
            logAct(tr("Dish password changed on %s", host))
            DishRun(2, tr("Password changed"))
        }
        // Each radio that took the new password is remembered with it; the others keep the old one.
        viewModelScope.launch {
            while (dishBusy.value) kotlinx.coroutines.delay(500)
            users.forEach { if (dishRuns.value[it]?.state == 2 && dishRuns.value[it]?.message == tr("Password changed")) dishChanged[it] = newPassword }
        }
    }

    fun stageDishWireless(keys: List<String>, ssid: String, key: String) {
        dishJob(keys, { dishTarget(it) }) { host, c, sec ->
            com.ispmanager.app.data.DishSsh.stageWireless(host, c, ssid, key, sec)
            DishRun(2, tr("Applied, not saved. Reverts by itself in 15 minutes."))
        }
    }

    fun confirmDishWireless(keys: List<String>, ssid: String) {
        dishJob(keys, { dishTarget(it) }) { host, c, sec ->
            com.ispmanager.app.data.DishSsh.confirmWireless(host, c, ssid, sec)
            logAct(tr("Wireless settings saved on %s", host))
            DishRun(2, tr("Saved"))
        }
    }

    fun loadSecurity() = exec { a -> security.value = a.securityInfo() }

    // ---- plumbing --------------------------------------------------------------

    fun activeConn(): RouterConn? = connections.value.firstOrNull { it.id == activeId.value }

    private fun api(): RouterApi? {
        val c = activeConn() ?: return null
        apiCache?.let { if (it.first == c) return it.second }
        return RouterApi(c).also { apiCache = c to it }
    }

    private fun exec(ok: String? = null, onDone: (() -> Unit)? = null, block: suspend (RouterApi) -> Unit) {
        val a = api()
        if (a == null) {
            message.value = tr("Add a router in the router settings first.")
            return
        }
        viewModelScope.launch {
            loading.value = true
            try {
                block(a)
                ok?.let { message.value = it }
                onDone?.invoke()
            } catch (e: Exception) {
                message.value = e.message ?: tr("Request failed")
            } finally {
                loading.value = false
            }
        }
    }

    private suspend fun load(a: RouterApi) {
        val secrets = a.listSecrets()
        val active = a.listActive().associateBy { it.optString("name") }
        val profs = a.listProfiles()
        profiles.value = profs
        val prices = profs.mapNotNull { pr -> pr.price?.let { pr.name to it } }.toMap()
        // Netwatch is optional: a missing permission must not break the client list.
        try {
            val (sec, dish) = a.watchLists()
            sectors.value = sec.sortedBy { it.num }
            dishes.value = dish
        } catch (e: Exception) {
            // keep the previous values
        }
        try { freeQueues.value = a.listFreeQueues() } catch (e: Exception) { /* queue access is optional */ }
        events.value = eventLog.all()
        subscribers.value = secrets.map { o ->
            val name = o.optString("name")
            val act = active[name]
            Subscriber(
                id = o.optString(".id"),
                username = name,
                profile = o.optString("profile"),
                disabled = o.optString("disabled") == "true",
                rawComment = o.optString("comment"),
                info = CommentCodec.parse(o.optString("comment")).let { i ->
                    // The price belongs to the package: it wins over any fee typed in the comment.
                    prices[o.optString("profile")]?.let { pr -> i.copy(fee = pr) } ?: i
                },
                online = act != null,
                address = act?.optString("address").orEmpty(),
                uptime = act?.optString("uptime").orEmpty(),
                lastLoggedOut = o.optString("last-logged-out"),
                lastReason = o.optString("last-disconnect-reason")
            )
        }.sortedBy { it.label.lowercase() }
        widget.save(subscribers.value.count { it.online }, subscribers.value.size, sectors.value.count { it.isDown })
        StatusWidget.refresh(application)
    }

    fun refresh() = exec { a -> load(a) }

    /** Refresh without the loading bar, used by the dashboard timer. */
    fun refreshQuiet() {
        val a = api() ?: return
        viewModelScope.launch {
            try { load(a) } catch (e: Exception) { /* the next tick tries again */ }
        }
    }

    // ---- subscribers -------------------------------------------------------

    fun addSubscriber(f: SubForm, onDone: () -> Unit) = exec(tr("Subscriber added"), onDone) { a ->
        logAct(tr("%s: added", f.name.ifBlank { f.username }))
        a.addSecret(
            f.username.trim(), f.password, f.profile,
            CommentCodec.encode(f.toInfo(null)), !f.enabled
        )
        syncDish(a, f.username.trim(), null, f.dishIp.trim())
        load(a)
    }

    fun updateSubscriber(s: Subscriber, f: SubForm, onDone: () -> Unit) = exec(tr("Saved"), onDone) { a ->
        val fields = mutableMapOf(
            "name" to f.username.trim(),
            "profile" to f.profile,
            "comment" to CommentCodec.encode(f.toInfo(s.info)),
            "disabled" to (!f.enabled).toString()
        )
        if (f.password.isNotBlank()) fields["password"] = f.password
        a.patchSecret(s.id, fields)
        val changed = f.profile != s.profile || !f.enabled ||
            f.username.trim() != s.username || f.password.isNotBlank()
        if (s.online && changed) a.kick(s.username)
        syncDish(a, f.username.trim(), s.username, f.dishIp.trim())
        load(a)
    }

    // ---- hotspot: status, bypass list, DHCP guard -----------------------------------------------
    val hotspotInfo = MutableStateFlow<com.ispmanager.app.data.HotspotInfo?>(null)
    val bindings = MutableStateFlow<List<com.ispmanager.app.data.Binding>>(emptyList())
    val dhcpGuards = MutableStateFlow<List<com.ispmanager.app.data.DhcpGuard>>(emptyList())
    val rogueNow = MutableStateFlow<List<com.ispmanager.app.data.RogueDhcp>>(emptyList())
    val bridgeNames = MutableStateFlow<List<String>>(emptyList())

    fun loadHotspot() = exec { a ->
        hotspotInfo.value = a.hotspotInfo()
        monitorInstalled.value = try { a.monitorInstalled() } catch (e: Exception) { null }
    }

    // ---- hotspot: page templates (login/status/logout skins) -----------------------------
    private val hotspotTemplateStore = com.ispmanager.app.data.HotspotTemplateStore(app)
    val hotspotPushInProgress = MutableStateFlow(false)

    fun loadHotspotTemplate(): com.ispmanager.app.data.HotspotTemplateData {
        val account = com.ispmanager.app.data.Session(getApplication()).licensedAccountId()
        return account?.let(hotspotTemplateStore::load) ?: com.ispmanager.app.data.HotspotTemplateData()
    }

    fun saveHotspotTemplateLocally(data: com.ispmanager.app.data.HotspotTemplateData): Boolean {
        val account = com.ispmanager.app.data.Session(getApplication()).licensedAccountId() ?: return false
        hotspotTemplateStore.save(account, data)
        return true
    }

    /**
     * Saves [data] locally, builds the three pages for its chosen skin, and pushes them to the
     * active router's configured hotspot HTML directory. SSH/SFTP fallback reuses the REST login,
     * since hotspot pages live on the same device the active connection already authenticates to.
     */
    fun pushHotspotTemplate(data: com.ispmanager.app.data.HotspotTemplateData, onDone: (Result<String?>) -> Unit) {
        if (hotspotPushInProgress.value) return
        if (!saveHotspotTemplateLocally(data)) {
            onDone(Result.failure(IllegalStateException(tr("Sign in to save hotspot templates."))))
            return
        }
        val skin = com.ispmanager.app.data.HOTSPOT_SKINS.firstOrNull { it.id == data.skinId }
            ?: com.ispmanager.app.data.HOTSPOT_SKINS.first()
        val pages = com.ispmanager.app.data.buildHotspotPages(skin, data)
        runHotspotPageChange(onDone) { api, conn, directory, creds ->
            com.ispmanager.app.data.HotspotPush.pushHotspotPages(api, conn, directory, pages, creds, sectorSecrets)
        }
    }

    fun restoreHotspotPages(id: String, onDone: (Result<String?>) -> Unit) {
        runHotspotPageChange(onDone) { api, conn, directory, creds ->
            com.ispmanager.app.data.HotspotPush.restoreHotspotPages(api, conn, directory, id, creds, sectorSecrets)
        }
    }

    private fun runHotspotPageChange(
        onDone: (Result<String?>) -> Unit,
        change: suspend (RouterApi, RouterConn, String, com.ispmanager.app.data.SshCreds) -> String?
    ) {
        if (hotspotPushInProgress.value) return
        val conn = activeConn()
        val a = api()
        if (conn == null || a == null) {
            onDone(Result.failure(IllegalStateException(tr("Add a router in the router settings first."))))
            return
        }
        hotspotPushInProgress.value = true
        viewModelScope.launch {
            try {
                val backupId = change(a, conn, a.hotspotHtmlDirectory(),
                    com.ispmanager.app.data.SshCreds(conn.username, conn.password, 22))
                onDone(Result.success(backupId))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                onDone(Result.failure(e))
            } finally {
                hotspotPushInProgress.value = false
            }
        }
    }

    val monitorInstalled = MutableStateFlow<Boolean?>(null)
    val hotspotTest = MutableStateFlow<List<String>?>(null)
    val cards = MutableStateFlow<List<com.ispmanager.app.data.HotspotCard>>(emptyList())
    val cardProgress = MutableStateFlow<Pair<Int, Int>?>(null)

    fun saveHsProfile(existingId: String?, name: String, rate: String, shared: String, onDone: () -> Unit = {}) =
        exec(tr("Saved"), onDone) { a ->
            logAct(tr("Hotspot package saved: %s", name))
            a.saveHotspotProfile(existingId, name.trim(), rate.trim(), shared.trim())
            hotspotInfo.value = a.hotspotInfo()
        }

    fun deleteHsProfile(p: com.ispmanager.app.data.HotspotProfile) = exec(tr("Removed")) { a ->
        logAct(tr("Hotspot package removed: %s", p.name))
        a.deleteHotspotProfile(p.id)
        hotspotInfo.value = a.hotspotInfo()
    }

    fun setLoginScript(p: com.ispmanager.app.data.HotspotProfile, on: Boolean) =
        exec(if (on) tr("Card script installed on %s", p.name) else tr("Card script removed from %s", p.name)) { a ->
            logAct(if (on) tr("Card script installed on %s", p.name) else tr("Card script removed from %s", p.name))
            if (on) a.installLoginScript(p) else a.removeLoginScript(p)
            hotspotInfo.value = a.hotspotInfo()
        }

    /** One step: the first-login script on every package that lacks it, and the monitor that ends expired cards. */
    fun activateValidity() = exec(tr("Validity activated")) { a ->
        logAct(tr("Validity activated"))
        a.listHotspotProfiles().filter { !it.hasOurScript }.forEach { a.installLoginScript(it) }
        a.installMonitor()
        monitorInstalled.value = a.monitorInstalled()
        hotspotInfo.value = a.hotspotInfo()
    }

    fun setExpiryMonitor(on: Boolean) = exec(if (on) tr("Expiry monitor installed") else tr("Expiry monitor removed")) { a ->
        logAct(if (on) tr("Expiry monitor installed") else tr("Expiry monitor removed"))
        if (on) a.installMonitor() else a.removeMonitor()
        monitorInstalled.value = a.monitorInstalled()
    }

    fun runHotspotTest() {
        hotspotTest.value = null
        exec { a -> hotspotTest.value = a.runSelfTest() }
    }

    /** Writes every card that has been used into the sales ledger (once per card). */
    private val cardStore = com.ispmanager.app.data.CardTemplate(app)

    /** The currency text of the last card price typed, for the sales figures. */
    fun hotspotUnit(): String = cardStore.unit()

    private fun recordCardSales(list: List<com.ispmanager.app.data.HotspotCard>) {
        sales.value = salesStore.recordCards(list)
    }

    /** Broadband: the sale is the day the month is marked paid. Marking it unpaid again takes it back out. */
    private fun recordPayment(s: Subscriber, year: Int, month: Int, paid: Boolean) {
        val id = "bb:" + s.username + ":" + year + "-" + month
        sales.value = if (paid) salesStore.addNew(listOf(com.ispmanager.app.data.SaleEntry(id, LocalDate.now().toString(), com.ispmanager.app.data.SaleEntry.BROADBAND, s.info.net ?: 0.0, s.username)))
        else salesStore.remove(id)
    }

    fun loadCards() = exec { a -> cards.value = a.listCards().also { recordCardSales(it) } }

    fun deleteCards(list: List<com.ispmanager.app.data.HotspotCard>) = exec(tr("Removed")) { a ->
        logAct(tr("%s hotspot cards removed", list.size))
        recordCardSales(list)
        list.forEach { a.deleteHotspotUser(it.id) }
        cards.value = a.listCards()
    }

    /** Makes the cards one by one, so a failure in the middle keeps the ones already made. */
    fun generateCards(spec: CardSpec, onDone: () -> Unit) = exec(null, onDone) { a ->
        if (spec.price.isNotBlank()) cardStore.saveUnit(com.ispmanager.app.data.CardCodec.priceUnit(spec.price))
        val taken = a.hotspotUserNames().toMutableSet()
        val batch = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmm"))
        val rnd = java.security.SecureRandom()
        fun pick(len: Int, chars: String) = buildString { repeat(len) { append(chars[rnd.nextInt(chars.length)]) } }
        var made = 0
        try {
            repeat(spec.count) {
                var name: String
                var guard = 0
                do { name = spec.prefix + pick(spec.nameLen, spec.nameChars()); guard++ } while (name in taken && guard < 50)
                if (name in taken) throw IllegalStateException(tr("Not enough different codes with this length. Use a longer code."))
                taken += name
                val pass = when (spec.passMode) { 0 -> name; 1 -> pick(spec.passLen, spec.passChars()); else -> "" }
                a.addCard(name, pass, spec.profile, spec.validity(), batch, spec.price, spec.limitUptime(), spec.limitBytes())
                made++
                cardProgress.value = made to spec.count
            }
        } finally {
            cardProgress.value = null
            if (made > 0) {
                logAct(tr("%s hotspot cards created", made))
                message.value = tr("%s cards created", made)
            }
            cards.value = a.listCards()
        }
    }


    fun loadBindings() = exec { a -> bindings.value = a.listBindings() }

    fun saveBinding(id: String?, address: String, mac: String, comment: String, onDone: () -> Unit = {}) =
        exec(tr("Saved"), onDone) { a ->
            logAct(tr("Hotspot bypass saved: %s", address.ifBlank { mac }))
            a.saveBinding(id, address.trim(), CommentCodec.normalizeMac(mac).takeIf { mac.isNotBlank() }.orEmpty(), "bypassed", comment.trim())
            bindings.value = a.listBindings()
        }

    fun removeBinding(b: com.ispmanager.app.data.Binding) = exec(tr("Removed")) { a ->
        logAct(tr("Hotspot bypass removed: %s", b.address.ifBlank { b.mac }))
        a.deleteBinding(b.id)
        bindings.value = a.listBindings()
    }

    fun loadDhcpGuards() = exec { a ->
        dhcpGuards.value = try { a.listDhcpGuards() } catch (e: Exception) { emptyList() }
        rogueNow.value = a.rogueDhcp()
        bridgeNames.value = a.bridgeNames()
    }

    fun addDhcpGuard(iface: String, extraValid: List<String>) = exec(tr("DHCP guard added on %s", iface)) { a ->
        logAct(tr("DHCP guard added on %s", iface))
        a.addDhcpGuard(iface, extraValid)
        dhcpGuards.value = a.listDhcpGuards()
    }

    fun removeDhcpGuard(g: com.ispmanager.app.data.DhcpGuard) = exec(tr("Removed")) { a ->
        logAct(tr("DHCP guard removed on %s", g.iface))
        a.deleteDhcpGuard(g.id)
        dhcpGuards.value = a.listDhcpGuards()
        rogueNow.value = a.rogueDhcp()
    }

    // ---- discovery: devices the router sees, and radios on the phone's own network ------------
    val routerDevices = MutableStateFlow<List<com.ispmanager.app.data.RouterDevice>>(emptyList())
    val routerDevicesLoaded = MutableStateFlow(false)
    /** The internet-facing port of the router, so devices behind it can be hidden. */
    val routerWan = MutableStateFlow("")
    val lanNetwork = MutableStateFlow("")
    val lanHosts = MutableStateFlow<List<com.ispmanager.app.data.LanHost>>(emptyList())
    val lanScanning = MutableStateFlow(false)
    val lanProgress = MutableStateFlow(0f)
    val lanScanned = MutableStateFlow(false)
    val lanIdentity = MutableStateFlow<Map<String, com.ispmanager.app.data.DishIdentity>>(emptyMap())
    val lanErrors = MutableStateFlow<Map<String, String>>(emptyMap())
    val lanLoginBusy = MutableStateFlow<String?>(null)
    /** Login used for radios found on the phone's network. Kept in memory only. */
    private var lanCreds: com.ispmanager.app.data.SshCreds? = null

    fun loadRouterDevices() = exec { a ->
        routerDevices.value = a.routerDevices()
        routerWan.value = resolveWan(a).orEmpty()
        routerDevicesLoaded.value = true
    }

    /** Saves a dish found by the router or on the network into the subscriber: address and MAC, and starts watching it. */
    fun scanLan() {
        if (lanScanning.value) return
        val net = com.ispmanager.app.data.LanScan.localNetwork(application)
        if (net == null) {
            message.value = tr("The phone is not on a Wi-Fi network.")
            return
        }
        lanNetwork.value = net.first + "/" + net.second
        lanScanning.value = true
        lanProgress.value = 0f
        viewModelScope.launch {
            try {
                val ips = com.ispmanager.app.data.LanScan.hosts(net.first, net.second)
                lanHosts.value = com.ispmanager.app.data.LanScan.scan(ips, com.ispmanager.app.data.LanScan.broadcast(net.first, net.second)) { lanProgress.value = it }
                    .sortedWith(compareByDescending<com.ispmanager.app.data.LanHost> { it.looksLikeRadio }.thenBy { it.ip.split(".").fold(0L) { a, p -> a * 256 + (p.toLongOrNull() ?: 0) } })
                lanScanned.value = true
            } catch (e: Exception) {
                message.value = friendly(e)
            } finally {
                lanScanning.value = false
            }
        }
    }

    /** Logs in to one radio found on the phone's network and reads who it is. The login is reused for the next ones. */
    fun loginLan(ip: String, user: String, password: String) {
        if (lanLoginBusy.value != null) return
        val creds = com.ispmanager.app.data.SshCreds(user.trim(), password, 22)
        lanLoginBusy.value = ip
        viewModelScope.launch {
            try {
                val who = com.ispmanager.app.data.DishSsh.identify(ip, creds)
                lanCreds = creds
                lanIdentity.value = lanIdentity.value + (ip to who)
                lanErrors.value = lanErrors.value - ip
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                lanErrors.value = lanErrors.value + (ip to friendly(e))
            } finally {
                lanLoginBusy.value = null
            }
        }
    }

    /** Same login on every radio found by the scan, one after the other. */
    fun loginLanAll(user: String, password: String) {
        if (lanLoginBusy.value != null) return
        val creds = com.ispmanager.app.data.SshCreds(user.trim(), password, 22)
        val targets = lanHosts.value.filter { it.kind == com.ispmanager.app.data.RadioKind.UBIQUITI }.map { it.ip }
        viewModelScope.launch {
            for (ip in targets) {
                lanLoginBusy.value = ip
                try {
                    lanIdentity.value = lanIdentity.value + (ip to com.ispmanager.app.data.DishSsh.identify(ip, creds))
                    lanErrors.value = lanErrors.value - ip
                    lanCreds = creds
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lanErrors.value = lanErrors.value + (ip to friendly(e))
                }
            }
            lanLoginBusy.value = null
        }
    }

    fun lanLoginSaved(): Pair<String, String>? = lanCreds?.let { it.user to it.password }

    fun clearLanSession() {
        lanCreds = null
        lanIdentity.value = emptyMap()
        lanErrors.value = emptyMap()
    }

    fun reloadSectorReports() { sectorReports.value = sectorStore.all() }

    fun setPaid(s: Subscriber, year: Int, month: Int, paid: Boolean) = exec(tr("Payment updated")) { a ->
        offerUndo(tr("Payment of %s", s.label), listOf(s))
        logAct(if (paid) tr("%s: month %s marked paid", s.label, month) else tr("%s: month %s marked unpaid", s.label, month))
        a.patchSecret(s.id, mapOf("comment" to CommentCodec.encode(s.info.withMonth(year, month, paid))))
        recordPayment(s, year, month, paid)
        load(a)
    }

    fun setDisabled(s: Subscriber, disabled: Boolean) =
        exec(if (disabled) tr("Subscriber disabled") else tr("Subscriber enabled")) { a ->
            offerUndo(tr("Account of %s", s.label), listOf(s))
            logAct(if (disabled) tr("%s: disabled", s.label) else tr("%s: enabled", s.label))
            a.patchSecret(s.id, mapOf("disabled" to disabled.toString()))
            if (disabled && s.online) a.kick(s.username)
            load(a)
        }

    fun changeProfile(s: Subscriber, profile: String) = exec(tr("Speed changed to %s", profile)) { a ->
        offerUndo(tr("Speed of %s", s.label), listOf(s))
        logAct(tr("%s: speed %s -> %s", s.label, s.profile, profile))
        a.patchSecret(s.id, mapOf("profile" to profile))
        if (s.online) a.kick(s.username)
        load(a)
    }

    fun restartConnection(s: Subscriber) = exec(tr("Connection restarted")) { a ->
        a.kick(s.username)
        load(a)
    }

    fun deleteSubscriber(s: Subscriber, onDone: () -> Unit) = exec(tr("Subscriber deleted"), onDone) { a ->
        logAct(tr("%s: deleted", s.label))
        if (s.online) a.kick(s.username)
        a.deleteSecret(s.id)
        syncDish(a, s.username, s.username, "")
        load(a)
    }

    /** Keeps the Netwatch entry of a subscriber's dish in step with the dish IP in the form. */
    private suspend fun syncDish(a: RouterApi, user: String, oldUser: String?, ip: String) {
        try {
            val existing = dishes.value.firstOrNull { it.user == (oldUser ?: user) }
            when {
                ip.isBlank() -> existing?.let { a.deleteDish(it.id) }
                existing == null -> a.addDish(ip, user)
                existing.host != ip || existing.user != user -> a.updateDish(existing.id, ip, user)
            }
        } catch (e: Exception) {
            message.value = tr("Saved, but dish monitoring failed: %s", e.message ?: "")
        }
    }

    /** Creates missing Netwatch entries for subscribers that already have a dish IP. */
    fun syncAllDishes() = exec { a ->
        var added = 0
        var updated = 0
        for (s in subscribers.value) {
            val ip = s.info.dishIp
            if (ip.isBlank()) continue
            val existing = dishes.value.firstOrNull { it.user == s.username }
            if (existing == null) { a.addDish(ip, s.username); added++ }
            else if (existing.host != ip) { a.updateDish(existing.id, ip, s.username); updated++ }
        }
        message.value = tr("Dish monitoring: %s added, %s updated.", added, updated)
        load(a)
    }

    // ---- bulk actions ------------------------------------------------------

    private fun bulk(list: List<Subscriber>, label: String, onDone: () -> Unit, step: suspend (RouterApi, Subscriber) -> Unit) =
        exec(null, onDone) { a ->
            var done = 0
            var failed = 0
            offerUndo(label, list)
            logAct(tr("%s: %s subscribers", label, list.size))
            for (s in list) {
                try { step(a, s); done++ } catch (e: Exception) { failed++ }
            }
            message.value = tr("%s: %s done", label, done) + if (failed > 0) tr(", %s failed", failed) else ""
            load(a)
        }

    fun bulkDisable(list: List<Subscriber>, disabled: Boolean, onDone: () -> Unit) =
        bulk(list, if (disabled) tr("Disabled") else tr("Enabled"), onDone) { a, s ->
            a.patchSecret(s.id, mapOf("disabled" to disabled.toString()))
            if (disabled && s.online) a.kick(s.username)
        }

    fun bulkProfile(list: List<Subscriber>, profile: String, onDone: () -> Unit) =
        bulk(list, tr("Speed set to %s", profile), onDone) { a, s ->
            a.patchSecret(s.id, mapOf("profile" to profile))
            if (s.online) a.kick(s.username)
        }

    fun bulkPaid(list: List<Subscriber>, year: Int, month: Int, paid: Boolean, onDone: () -> Unit) =
        bulk(list, if (paid) tr("Marked paid") else tr("Marked unpaid"), onDone) { a, s ->
            a.patchSecret(s.id, mapOf("comment" to CommentCodec.encode(s.info.withMonth(year, month, paid))))
            recordPayment(s, year, month, paid)
        }

    fun bulkSector(list: List<Subscriber>, sector: Int, onDone: () -> Unit) =
        bulk(list, tr("Moved to Sector %s", sector), onDone) { a, s ->
            a.patchSecret(s.id, mapOf("comment" to CommentCodec.encode(s.info.copy(sector = sector))))
        }

    // ---- CSV import / export -----------------------------------------------

    fun exportCsv(): String = Csv.export(subscribers.value)

    fun importRows(rows: List<ImportRow>, skippedLines: Int, onDone: () -> Unit) = exec(null, onDone) { a ->
        val known = subscribers.value.map { it.username }.toMutableSet()
        val today = LocalDate.now()
        var created = 0
        var duplicate = 0
        var failed = 0
        for (r in rows) {
            if (r.username in known) { duplicate++; continue }
            try {
                var info = PayInfo(r.name, r.phone, r.day, r.fee, r.sector, r.dishIp, dishMac = r.dishMac)
                r.paid?.let { info = info.withMonth(today.year, today.monthValue, it) }
                a.addSecret(r.username, r.password, r.profile, CommentCodec.encode(info), false)
                known += r.username
                if (r.dishIp.isNotBlank()) {
                    try { a.addDish(r.dishIp, r.username) } catch (e: Exception) { /* dish entry can be synced later */ }
                }
                created++
            } catch (e: Exception) {
                failed++
            }
        }
        message.value = tr("Import: %s added, %s already existed, %s failed, %s lines skipped.", created, duplicate, failed, skippedLines)
        load(a)
    }

    // ---- ping from the router: the IP the subscriber is connected with ---------

    fun pingAccount(s: Subscriber, onResult: (PingResult?, String?) -> Unit) {
        val a = api() ?: return onResult(null, tr("No router selected."))
        if (s.address.isBlank()) return onResult(null, tr("The subscriber is offline, so there is no address to ping."))
        viewModelScope.launch {
            try {
                onResult(a.ping(s.address), null)
            } catch (e: Exception) {
                onResult(null, e.message ?: tr("Ping failed"))
            }
        }
    }

    /** Ping of the subscriber's dish IP (still used by the dish card). */
    fun ping(host: String, onResult: (PingResult?, String?) -> Unit) {
        val a = api() ?: return onResult(null, tr("No router selected."))
        viewModelScope.launch {
            try {
                onResult(a.ping(host), null)
            } catch (e: Exception) {
                onResult(null, e.message ?: tr("Ping failed"))
            }
        }
    }

    // ---- profiles ----------------------------------------------------------

    fun saveProfile(p: Profile) = exec(tr("Profile saved")) { a ->
        if (p.id.isBlank()) a.addProfile(p) else a.updateProfile(p)
        load(a)
    }

    fun deleteProfile(p: Profile) = exec(tr("Profile deleted")) { a ->
        a.deleteProfile(p.id)
        load(a)
    }

    // ---- sectors -----------------------------------------------------------

    fun saveSector(
        id: String?, num: Int, host: String, name: String, location: String,
        band: String, brand: String, az: Int?, max: Int, interval: String,
        onDone: () -> Unit
    ) = exec(tr("Sector saved"), onDone) { a ->
        val comment = SectorCodec.encode(num, name, location, band, brand, az, max)
        if (id == null) a.addSector(host, interval, comment)
        else a.updateSector(id, host, interval, comment)
        load(a)
    }

    fun deleteSector(sector: Sector, onDone: () -> Unit) = exec(tr("Sector deleted"), onDone) { a ->
        a.deleteSector(sector.id)
        load(a)
    }

    // ---- dashboard: router health, WAN graph, top users -------------------------

    private suspend fun resolveWan(a: RouterApi): String? {
        val chosen = appPrefs.wanPort
        if (chosen.isNotBlank()) return chosen
        return try { a.defaultRouteInterface() } catch (e: Exception) { null }
            ?: try { a.listPorts().firstOrNull { it.type == "ether" && it.running }?.name } catch (e: Exception) { null }
    }

    fun chosenWan(): String = appPrefs.wanPort

    fun setWanPort(name: String) {
        appPrefs.wanPort = name
        wanName.value = null
        wanHistory.value = emptyList()
    }

    /** First load of the dashboard; after that call [tickDashboard] every couple of seconds. */
    suspend fun loadDashboard() {
        wanHistory.value = emptyList()
        wanName.value = null
        dashTick = 0
        tickDashboard()
    }

    /** One sample every 2 seconds, so 450 samples are 15 minutes. */
    private val WAN_SAMPLES = 450

    suspend fun tickDashboard() {
        val a = api() ?: return
        try {
            if (wanName.value == null) wanName.value = resolveWan(a)
            val wan = wanName.value
            if (wan != null) {
                val t = a.trafficNow(listOf(wan))[wan]
                // On the WAN port, rx is what comes in from the provider (download).
                if (t != null) wanHistory.value = (wanHistory.value + (t.first to t.second)).takeLast(WAN_SAMPLES)
            }
            if (dashTick % 5 == 0) {
                resource.value = a.resources()
                updateTopUsers(a)
            }
            dashError.value = null
        } catch (e: Exception) {
            dashError.value = e.message ?: tr("Request failed")
        }
        dashTick++
    }

    private suspend fun updateTopUsers(a: RouterApi) {
        val online = subscribers.value.filter { it.online }
        if (online.isEmpty()) { topUsers.value = emptyList(); return }
        try {
            val traffic = a.trafficNow(online.map { "<pppoe-${it.username}>" })
            topUsers.value = online.mapNotNull { s ->
                val t = traffic["<pppoe-${s.username}>"] ?: return@mapNotNull null
                // On a PPPoE server interface, tx goes to the subscriber (their download).
                TopUser(s.id, s.label, down = t.second, up = t.first)
            }.sortedByDescending { it.down + it.up }.filter { it.down + it.up > 0 }.take(5)
        } catch (e: Exception) {
            topUsers.value = emptyList()
        }
    }

    // ---- live traffic of one subscriber --------------------------------------

    fun clearSubTraffic() {
        subTraffic.value = emptyList()
    }

    suspend fun tickSubTraffic(username: String) {
        val a = api() ?: return
        val name = "<pppoe-$username>"
        try {
            val t = a.trafficNow(listOf(name))[name] ?: return
            subTraffic.value = (subTraffic.value + (t.second to t.first)).takeLast(40)
        } catch (e: Exception) {
            // The session may have just ended; the next tick shows it.
        }
    }

    // ---- ports and router health ---------------------------------------------

    /** First load of the port list; after that call [tickPorts] every couple of seconds. */
    suspend fun loadPorts() {
        val a = api() ?: return
        try {
            ports.value = a.listPorts()
            portHistory.value = emptyMap()
            resource.value = a.resources()
            portError.value = null
        } catch (e: Exception) {
            portError.value = e.message ?: tr("Cannot read ports")
        }
        tickPorts()
    }

    suspend fun tickPorts() {
        val a = api() ?: return
        val current = ports.value
        if (current.isEmpty()) return
        try {
            val running = current.filter { it.running }.map { it.name }
            val traffic = a.trafficNow(running)
            val ether = a.ethernetStatus(current.filter { it.type == "ether" && it.running }.map { it.name })
            val history = portHistory.value.toMutableMap()
            ports.value = current.map { p ->
                val t = traffic[p.name]
                val e = ether[p.name]
                if (t != null) history[p.name] = ((history[p.name] ?: emptyList()) + (t.first to t.second)).takeLast(40)
                p.copy(
                    rate = e?.first ?: p.rate,
                    fullDuplex = e?.second ?: p.fullDuplex,
                    rxBps = t?.first ?: 0L,
                    txBps = t?.second ?: 0L
                )
            }
            portHistory.value = history
            if (++portTick % 5 == 0) resource.value = a.resources()
            portError.value = null
        } catch (e: Exception) {
            portError.value = e.message ?: tr("Cannot read ports")
        }
    }

    // ---- backup, events ------------------------------------------------------

    fun createBackup() = exec(tr("Backup saved on the router")) { a ->
        val name = "isp-app-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm"))
        a.createBackup(name)
        backups.value = a.listBackupFiles()
    }

    fun loadBackups() = exec { a -> backups.value = a.listBackupFiles() }

    fun refreshEvents() {
        events.value = eventLog.all()
    }

    fun clearEvents() {
        eventLog.clear()
        events.value = emptyList()
    }

    // ---- router connections ------------------------------------------------

    fun testConnection(draft: RouterConn, onResult: (ok: Boolean, text: String, fingerprint: String?) -> Unit) {
        viewModelScope.launch {
            try {
                // Test always starts with no pinned certificate so a changed one can be re-trusted.
                val api = RouterApi(draft.copy(certFingerprint = null))
                val info = api.systemSummary()
                onResult(true, info, api.seenFingerprint)
            } catch (e: Exception) {
                onResult(false, e.message ?: tr("Connection failed"), null)
            }
        }
    }

    private fun clearRouterData() {
        apiCache = null
        subscribers.value = emptyList()
        profiles.value = emptyList()
        sectors.value = emptyList()
        dishes.value = emptyList()
        resource.value = null
        wanName.value = null
        wanHistory.value = emptyList()
        topUsers.value = emptyList()
    }

    fun saveConnection(c: RouterConn) {
        val list = connections.value.toMutableList()
        val index = list.indexOfFirst { it.id == c.id }
        if (index >= 0) list[index] = c else list += c
        connections.value = list
        store.saveAll(list)
        if (activeId.value == null || list.size == 1) {
            setActive(c.id)
        } else if (activeId.value == c.id) {
            apiCache = null
            refresh()
        }
    }

    fun setActive(id: String) {
        activeId.value = id
        store.saveActiveId(id)
        clearRouterData()
        refresh()
    }

    fun deleteConnection(id: String) {
        val list = connections.value.filter { it.id != id }
        connections.value = list
        store.saveAll(list)
        if (activeId.value == id) {
            val next = list.firstOrNull()?.id
            activeId.value = next
            store.saveActiveId(next)
            clearRouterData()
            if (next != null) refresh()
        }
    }
}
