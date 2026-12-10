package com.ispmanager.app.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import com.ispmanager.app.data.tr
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ispmanager.app.data.CommentCodec
import com.ispmanager.app.data.PayKind
import com.ispmanager.app.data.Subscriber
import com.ispmanager.app.data.payStatus
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/** Calling code added to local numbers that start with 0. Set from the settings. */
object Dialing {
    @Volatile var code: String = ""
}

internal fun whatsappNumber(phone: String): String {
    val digits = normalizeDigits(phone).filter { it.isDigit() }
    return when {
        digits.startsWith("00") -> digits.drop(2)
        digits.startsWith("0") && Dialing.code.isNotBlank() -> Dialing.code + digits.drop(1)
        else -> digits
    }
}

private fun money(v: Double): String = "$" + String.format(Locale.US, "%,.0f", v)

@Composable
fun PaymentsScreen(vm: AppViewModel, onOpenSub: (String) -> Unit) {
    val subs by vm.subscribers.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val today = LocalDate.now()

    val active = subs.filter { !it.disabled }
    fun fee(s: Subscriber) = s.info.net ?: 0.0
    fun paidIn(s: Subscriber, d: LocalDate) = s.info.isPaid(d.year, d.monthValue) == true

    val expected = active.sumOf { fee(it) }
    val collected = active.filter { paidIn(it, today) }.sumOf { fee(it) }
    val paidCount = active.count { paidIn(it, today) }
    val unpaid = active.filter { payStatus(it.info).kind == PayKind.UNPAID }
    val soon = active.count { payStatus(it.info).kind == PayKind.SOON }
    val noFee = active.count { it.info.fee == null }
    val progress = if (expected > 0) (collected / expected).toFloat().coerceIn(0f, 1f) else 0f

    val months = (5 downTo 0).map { today.minusMonths(it.toLong()) }
    val totals = months.map { d -> active.filter { paidIn(it, d) }.sumOf { fee(it) } }
    val top = totals.maxOrNull()?.takeIf { it > 0 } ?: 1.0

    fun remind(s: Subscriber) {
        val number = whatsappNumber(s.info.phone)
        if (number.isEmpty()) {
            vm.message.value = tr("%s has no phone number.", s.label)
            return
        }
        val owed = com.ispmanager.app.data.unpaidMonths(s.info, today)
        val loc = if (com.ispmanager.app.data.I18n.current == com.ispmanager.app.data.Lang.AR) Locale("ar") else Locale.ENGLISH
        val monthNames = owed.joinToString("، ".takeIf { loc.language == "ar" } ?: ", ") { (y, m) ->
            java.time.Month.of(m).getDisplayName(TextStyle.FULL, loc) + if (y != today.year) " $y" else ""
        }
        val total = s.info.net?.let { it * owed.size.coerceAtLeast(1) }
        val template = vm.reminder.value
        val text = if (template.isBlank()) {
            val sum = total?.let { " (" + tr("total %s", money(it)) + ")" }.orEmpty()
            tr("Hello %s, this is a friendly reminder that your internet subscription is unpaid for: %s%s. Thank you.", s.label, monthNames, sum)
        } else {
            template.replace("{name}", s.label).replace("{amount}", total?.let { money(it) }.orEmpty())
                .replace("{total}", total?.let { money(it) }.orEmpty())
                .replace("{months}", monthNames).replace("{count}", owed.size.toString())
                .replace("{day}", s.info.day?.toString().orEmpty())
        }
        val uri = Uri.parse("https://wa.me/$number?text=" + Uri.encode(text))
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (e: ActivityNotFoundException) {
            vm.message.value = tr("No app can open WhatsApp links.")
        }
    }

    Column(Modifier.fillMaxSize()) {
        Bar("Billing")
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val cutoff = vm.cutoffList()
            var confirmCut by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
            if (cutoff.isNotEmpty()) {
                SectionCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("To cut off soon", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = Ui.Bad)
                            Text(tr("Late by %s days or more", vm.cutoffDays.value), color = Ui.Muted, fontSize = 12.sp)
                        }
                        Pill(cutoff.size.toString(), Ui.Bad, Ui.BadBg)
                    }
                    cutoff.take(6).forEach { (s, late) ->
                        Row(Modifier.fillMaxWidth().clickable { onOpenSub(s.id) }, verticalAlignment = Alignment.CenterVertically) {
                            Text(s.label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1)
                            Text(tr("%s days late", late), color = Ui.Warn, fontSize = 12.sp)
                        }
                    }
                    if (cutoff.size > 6) Text(tr("and %s more", cutoff.size - 6), color = Ui.Muted, fontSize = 12.sp)
                    OutlinedButton(onClick = { confirmCut = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(tr("Disable these %s accounts", cutoff.size), color = Ui.Bad)
                    }
                }
            }
            if (confirmCut) {
                ConfirmDialog(
                    title = tr("Disable %s accounts?", cutoff.size),
                    text = tr("They are switched off and disconnected. You can undo this right after, or enable them one by one."),
                    confirm = tr("Disable"), danger = true,
                    onConfirm = { vm.bulkDisable(cutoff.map { it.first }, true) {} },
                    onDismiss = { confirmCut = false }
                )
            }

            SectionCard {
                Text(
                    tr("Collected in %s", tr(today.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH))),
                    color = Ui.Muted,
                    fontSize = 13.sp
                )
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(money(collected), fontSize = 32.sp, fontWeight = FontWeight.Bold)
                    Text(tr("of %s expected", money(expected)), color = Ui.Muted, fontSize = 13.sp, modifier = Modifier.padding(bottom = 6.dp))
                }
                Box(Modifier.fillMaxWidth().height(8.dp).background(Ui.Track, RoundedCornerShape(4.dp))) {
                    Box(Modifier.fillMaxWidth(progress).height(8.dp).background(Ui.Primary, RoundedCornerShape(4.dp)))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Stat("Paid", paidCount.toString(), Ui.Good)
                    Stat("Unpaid", unpaid.size.toString(), Ui.Bad)
                    Stat("Due soon", soon.toString(), Ui.Warn)
                    Stat("Remaining", money(expected - collected), Ui.Off)
                }
                if (noFee > 0) {
                    Text(
                        tr("%s subscribers have no monthly fee set, so they count as $0.", noFee),
                        color = Ui.Warn,
                        fontSize = 12.sp
                    )
                }
            }

            SectionCard("Last 6 months") {
                Row(
                    Modifier.fillMaxWidth().height(130.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    months.forEachIndexed { i, d ->
                        val current = i == months.lastIndex
                        Column(
                            Modifier.weight(1f),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Bottom
                        ) {
                            Text(money(totals[i]), fontSize = 10.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height((80 * (totals[i] / top)).coerceAtLeast(2.0).dp)
                                    .background(
                                        if (current) Ui.Primary else Ui.TrackBar,
                                        RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp)
                                    )
                            )
                            Text(
                                tr(d.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)),
                                color = Ui.Muted,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(top = 3.dp)
                            )
                        }
                    }
                }
                Text(
                    "Past months use each subscriber's current monthly fee.",
                    color = Ui.Muted,
                    fontSize = 11.sp
                )
            }

            val sectorsList by vm.sectors.collectAsStateWithLifecycle()
            OutlinedButton(
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    shareMonthlyReport(
                        context,
                        ReportData(
                            title = tr(today.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)) + " " + today.year,
                            total = subs.size,
                            online = subs.count { it.online },
                            paid = paidCount,
                            unpaid = unpaid.size,
                            collected = collected,
                            expected = expected,
                            sectors = sectorsList.map { sc -> sectorTitle(sc.num, sc.name) to subs.count { it.info.sector == sc.num } },
                            months = months.mapIndexed { i, d -> tr(d.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)) to totals[i] }
                        )
                    )
                }
            ) { Text("Share monthly report (image)") }

            Text("Unpaid · send a reminder", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            if (unpaid.isEmpty()) {
                Text("Nobody is late this month.", color = Ui.Muted)
            }
            unpaid.sortedBy { it.info.day ?: 99 }.forEach { s ->
                Surface(
                    color = Ui.Card,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, Ui.Line, RoundedCornerShape(14.dp))
                        .clickable { onOpenSub(s.id) }
                ) {
                    Row(Modifier.padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(s.label, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                            Text(
                                listOf(
                                    s.info.day?.let { tr("pays on day %s", it) }.orEmpty(),
                                    s.info.net?.let { money(it) }.orEmpty()
                                ).filter { it.isNotBlank() }.joinToString(" · "),
                                color = Ui.Warn,
                                fontSize = 12.sp
                            )
                        }
                        OutlinedButton(onClick = { remind(s) }) { Text("WhatsApp", fontSize = 13.sp) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Stat(label: String, value: String, color: Color) {
    Column {
        Text(label, color = Ui.Muted, fontSize = 12.sp)
        Text(value, color = color, fontWeight = FontWeight.Bold, fontSize = 17.sp)
    }
}
