package com.ispmanager.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.ispmanager.app.MainActivity
import com.ispmanager.app.R
import com.ispmanager.app.data.AlertEvent
import com.ispmanager.app.data.AppPrefs
import com.ispmanager.app.data.I18n
import com.ispmanager.app.data.NOTIFY_KINDS
import com.ispmanager.app.data.eventDetail
import com.ispmanager.app.data.eventTitle
import com.ispmanager.app.data.tr
import com.ispmanager.app.data.ConnectionStore
import com.ispmanager.app.data.EventLog
import com.ispmanager.app.data.Monitor
import com.ispmanager.app.data.MonitorPrefs
import com.ispmanager.app.data.RouterApi
import com.ispmanager.app.data.Snapshot
import com.ispmanager.app.data.UsageStore
import com.ispmanager.app.data.WidgetState
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Foreground service that asks the router for the current state every minute or so,
 * writes changes to the local event log and shows a notification for the important ones.
 * The router keeps pinging on its own (Netwatch), so nothing is lost while the app is closed.
 */
class MonitorService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        I18n.current = AppPrefs(this).language
        createChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val note = ongoing(tr("Starting..."))
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(ONGOING_ID, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(ONGOING_ID, note)
        }
        if (job == null) job = scope.launch { loop() }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun loop() {
        val log = EventLog(this)
        val prefs = MonitorPrefs(this)
        var prev: Snapshot? = null
        var prevConnId: String? = null
        var failures = 0
        var unreachableSent = false
        val usage = UsageStore(this)
        var prevCounters: Map<String, Pair<Long, Long>>? = null
        var lastSectorRead = 0L

        while (scope.isActive) {
            val conn = try {
                val store = ConnectionStore(this)
                store.loadAll().firstOrNull { it.id == store.loadActiveId() }
            } catch (e: Exception) {
                null // the encrypted store can fail to open on some phones; try again next round
            }
            if (conn == null) {
                updateOngoing(tr("No router configured"))
            } else {
                if (conn.id != prevConnId) {
                    prev = null
                    prevCounters = null
                    prevConnId = conn.id
                }
                try {
                    val api = RouterApi(conn)
                    val snap = Monitor.poll(api)
                    val events = Monitor.diff(prev, snap)
                    log.add(events)
                    events.filter { it.kind in NOTIFY_KINDS }.forEach { notifyEvent(it) }
                    prev = snap
                    val total = snap.subs.size
                    WidgetState(this).save(snap.activeNames.distinct().size, total, snap.sectors.count { it.isDown })
                    StatusWidget.refresh(this)
                    prevCounters = sampleUsage(api, usage, prevCounters)
                    maybeBackup(api)
                    maybeSalesReports(api)
                    if (System.currentTimeMillis() - lastSectorRead > 120_000L && !readingSectors) {
                        lastSectorRead = System.currentTimeMillis()
                        readingSectors = true
                        val sectors = snap.sectors.filter { it.isUp }
                        scope.launch {
                            try { readSectors(sectors) } finally { readingSectors = false }
                        }
                    }
                    if (unreachableSent) {
                        log.add(listOf(AlertEvent(System.currentTimeMillis(), "router_up", listOf(conn.host))))
                    }
                    failures = 0
                    unreachableSent = false
                    val down = snap.sectors.count { it.isDown }
                    updateOngoing(
                        if (down > 0) tr("%s sector(s) down", down) else tr("All good · %s sectors up", snap.sectors.size)
                    )
                } catch (e: Exception) {
                    failures++
                    updateOngoing(tr("Cannot reach the router"))
                    if (failures >= 3 && !unreachableSent) {
                        unreachableSent = true
                        val ev = AlertEvent(System.currentTimeMillis(), "router_down", listOf(e.message.orEmpty().take(120)))
                        log.add(listOf(ev))
                        notifyEvent(ev)
                    }
                }
            }
            delay(prefs.intervalSec.coerceAtLeast(15) * 1000L)
        }
    }

    @Volatile private var readingSectors = false

    /** Reads every sector radio that has a saved SSH login, so the saved report stays fresh without the app open. */
    private suspend fun readSectors(sectors: List<com.ispmanager.app.data.Sector>) {
        val secrets = com.ispmanager.app.data.SectorSecrets(this)
        val store = com.ispmanager.app.data.SectorReportStore(this)
        for (sec in sectors) {
            val creds = secrets.get(sec.host) ?: continue
            try {
                store.save(sec.host, com.ispmanager.app.data.SectorSsh.fetch(sec.host, sec.brand, creds, secrets))
            } catch (e: Exception) {
                // The radio may be unreachable from this network; try again next round.
            }
        }
    }

    /** Adds the bytes each subscriber moved since the previous check to today's usage. */
    private suspend fun sampleUsage(
        api: RouterApi, usage: UsageStore, before: Map<String, Pair<Long, Long>>?
    ): Map<String, Pair<Long, Long>>? {
        return try {
            val now = api.pppCounters()
            if (before != null) {
                val deltas = mutableMapOf<String, Pair<Long, Long>>()
                for ((u, c) in now) {
                    val p = before[u]
                    // A counter that went down means a new session started: count it from zero.
                    val d = if (p == null || c.first < p.first) c.first else c.first - p.first
                    val up = if (p == null || c.second < p.second) c.second else c.second - p.second
                    if (d > 0 || up > 0) deltas[u] = d to up
                }
                usage.add(deltas)
            }
            now
        } catch (e: Exception) {
            before
        }
    }

    /**
     * At the end of each day and each month, a notification with the sales of that day or month: hotspot cards and
     * broadband payments apart. A report missed because the phone was off is sent at the next check.
     */
    private suspend fun maybeSalesReports(api: RouterApi) {
        val prefs = AppPrefs(this)
        if (!prefs.salesReports) return
        val now = LocalDateTime.now()
        val today = now.toLocalDate()
        val late = now.toLocalTime() >= java.time.LocalTime.of(23, 55)
        val dayTarget = if (late) today else today.minusDays(1)
        val monthTarget = if (late && today.plusDays(1).month != today.month) java.time.YearMonth.from(today) else java.time.YearMonth.from(today).minusMonths(1)
        // The first run only marks the current position, so nothing old is reported.
        if (prefs.lastDailyReport.isEmpty()) { prefs.lastDailyReport = dayTarget.toString(); prefs.lastMonthlyReport = monthTarget.toString(); return }
        val dayDue = prefs.lastDailyReport < dayTarget.toString()
        val monthDue = prefs.lastMonthlyReport < monthTarget.toString()
        if (!dayDue && !monthDue) return

        val store = com.ispmanager.app.data.SalesStore(this)
        try { store.recordCards(api.listCards()) } catch (e: Exception) { /* no hotspot on this router */ }
        val unit = com.ispmanager.app.data.CardTemplate(this).unit()
        if (dayDue) {
            sendReport(tr("Sales of %s", dayTarget.toString()), salesLine(store.all().filter { it.date == dayTarget.toString() }, unit), 7001)
            prefs.lastDailyReport = dayTarget.toString()
        }
        if (monthDue) {
            sendReport(tr("Sales of month %s", monthTarget.toString()), salesLine(store.all().filter { it.date.startsWith(monthTarget.toString()) }, unit), 7002)
            prefs.lastMonthlyReport = monthTarget.toString()
        }
    }

    private fun salesLine(list: List<com.ispmanager.app.data.SaleEntry>, unit: String): String {
        val hs = list.filter { it.kind == com.ispmanager.app.data.SaleEntry.HOTSPOT }
        val bb = list.filter { it.kind != com.ispmanager.app.data.SaleEntry.HOTSPOT }
        fun f(d: Double) = com.ispmanager.app.data.CommentCodec.fmtFee(d)
        return tr("Hotspot: %s cards, %s", hs.size, f(hs.sumOf { it.amount }) + if (unit.isBlank()) "" else " $unit") + "\n" +
            tr("Broadband: %s payments, $%s", bb.size, f(bb.sumOf { it.amount }))
    }

    private fun sendReport(title: String, text: String, id: Int) {
        val n = NotificationCompat.Builder(this, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(title)
            .setContentText(text.replace("\n", " · "))
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(contentIntent())
            .build()
        try { getSystemService(NotificationManager::class.java).notify(id, n) } catch (ex: SecurityException) { /* notifications denied */ }
    }

    /** Once a day, when the user turned it on: save a backup on the router and keep the last 7. */
    private suspend fun maybeBackup(api: RouterApi) {
        val prefs = AppPrefs(this)
        if (!prefs.autoBackup) return
        if (System.currentTimeMillis() - prefs.lastBackup < 23 * 3600_000L) return
        try {
            api.createBackup("isp-auto-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm")))
            prefs.lastBackup = System.currentTimeMillis()
            val autos = api.listBackupFiles().filter { it.name.startsWith("isp-auto-") }
                .sortedByDescending { it.name }
            // Each backup is two files (.backup and .rsc), so 14 files = 7 days.
            autos.drop(14).forEach { try { api.deleteFile(it.id) } catch (e: Exception) { /* keep going */ } }
        } catch (e: Exception) {
            // Try again at the next check.
        }
    }

    private fun contentIntent(): PendingIntent = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun ongoing(text: String): Notification =
        NotificationCompat.Builder(this, CHANNEL_MONITOR)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle("ISP Manager")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(contentIntent())
            .build()

    private fun updateOngoing(text: String) {
        getSystemService(NotificationManager::class.java).notify(ONGOING_ID, ongoing(text))
    }

    private fun notifyEvent(e: AlertEvent) {
        val n = NotificationCompat.Builder(this, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(eventTitle(e))
            .setContentText(eventDetail(e))
            .setStyle(NotificationCompat.BigTextStyle().bigText(eventDetail(e)))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(contentIntent())
            .build()
        try {
            getSystemService(NotificationManager::class.java)
                .notify((System.currentTimeMillis() % 100000).toInt() + 10, n)
        } catch (ex: SecurityException) {
            // Notification permission was denied; the event is still in the log.
        }
    }

    companion object {
        const val CHANNEL_ALERTS = "alerts"
        const val CHANNEL_MONITOR = "monitor"
        private const val ONGOING_ID = 1

        fun createChannels(context: Context) {
            if (Build.VERSION.SDK_INT < 26) return
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ALERTS, tr("Network alerts"), NotificationManager.IMPORTANCE_HIGH)
            )
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_MONITOR, tr("Monitoring status"), NotificationManager.IMPORTANCE_LOW)
            )
        }

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, MonitorService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, MonitorService::class.java))
        }
    }
}
