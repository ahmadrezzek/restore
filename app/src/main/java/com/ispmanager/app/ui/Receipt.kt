package com.ispmanager.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import com.ispmanager.app.data.CommentCodec
import com.ispmanager.app.data.I18n
import com.ispmanager.app.data.Lang
import com.ispmanager.app.data.Subscriber
import com.ispmanager.app.data.tr

/** One payment receipt: the months paid in one go and the details printed on them. */
data class Receipt(
    val networkName: String,
    val networkPhone: String,
    val number: String,
    val subscriber: String,
    val account: String,
    val plan: String,
    val amount: String,
    val months: String
)

/** Builds the receipt for [months] (year, month), oldest first. The amount is the monthly price times the months. */
fun buildReceipt(s: Subscriber, months: List<Pair<Int, Int>>, networkName: String, networkPhone: String): Receipt {
    val sorted = months.sortedWith(compareBy({ it.first }, { it.second }))
    val last = sorted.last()
    val total = s.info.net?.let { it * sorted.size }
    return Receipt(
        networkName = networkName,
        networkPhone = networkPhone,
        number = s.username + "-" + last.first + last.second.toString().padStart(2, '0'),
        subscriber = s.label,
        account = s.username,
        plan = s.profile,
        amount = total?.let { CommentCodec.fmtFee(it) + "$" } ?: "-",
        months = sorted.joinToString(", ") { "${it.second}/${it.first}" }
    )
}

/** The same receipt as plain text, for WhatsApp. */
fun receiptText(r: Receipt): String = buildString {
    appendLine(tr("Payment receipt"))
    if (r.networkName.isNotBlank()) appendLine(r.networkName)
    if (r.networkPhone.isNotBlank()) appendLine(r.networkPhone)
    appendLine()
    appendLine(tr("Subscriber") + ": " + r.subscriber)
    appendLine(tr("Account") + ": " + r.account)
    appendLine(tr("Amount") + ": " + r.amount)
    appendLine(tr("For month") + ": " + r.months)
    appendLine(tr("Status") + ": " + tr("Paid receipt"))
    appendLine()
    append(tr("Thank you for your business"))
}

/** Draws the receipt 384 dots wide (58 mm paper), black on white. Letters are drawn by the system, so Arabic is shaped correctly. */
fun drawReceipt(r: Receipt): Bitmap {
    val w = 384
    val pad = 10f
    val rtl = I18n.current == Lang.AR
    val ink = 0xFF000000.toInt()

    fun p(size: Float, bold: Boolean = false, align: Paint.Align = Paint.Align.LEFT) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size; color = ink; textAlign = align
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }
    val center = w / 2f
    val rightX = w - pad
    val ops = mutableListOf<(Canvas, Float) -> Unit>()
    var y = 14f

    fun centered(text: String, size: Float, bold: Boolean = false) {
        if (text.isBlank()) return
        val paint = p(size, bold, Paint.Align.CENTER)
        y += size * 1.05f
        val at = y
        ops += { c, _ -> c.drawText(text, center, at, paint) }
        y += size * 0.3f
    }
    fun rule() {
        y += 8f
        val at = y
        val paint = Paint().apply { color = ink; strokeWidth = 2f; pathEffect = android.graphics.DashPathEffect(floatArrayOf(8f, 6f), 0f) }
        ops += { c, _ -> c.drawLine(pad, at, w - pad, at, paint) }
        y += 8f
    }
    fun row(label: String, value: String) {
        val size = 25f
        val lp = p(size, false, if (rtl) Paint.Align.RIGHT else Paint.Align.LEFT)
        val vp = p(size, true, if (rtl) Paint.Align.LEFT else Paint.Align.RIGHT)
        val room = w - pad * 2
        val tooLong = lp.measureText(label) + vp.measureText(value) + 16f > room
        y += size * 1.25f
        val at = y
        val lx = if (rtl) rightX else pad
        val vx = if (rtl) pad else rightX
        ops += { c, _ -> c.drawText(label, lx, at, lp) }
        if (!tooLong) {
            ops += { c, _ -> c.drawText(value, vx, at, vp) }
        } else {
            y += size * 1.2f
            val at2 = y
            ops += { c, _ -> c.drawText(value, vx, at2, vp) }
        }
        y += 4f
    }

    centered(r.networkName, 32f, true)
    centered(r.networkPhone, 24f)
    rule()
    centered(tr("Payment receipt"), 30f, true)
    centered(tr("Receipt no.") + ": " + r.number, 21f)
    rule()
    row(tr("Subscriber"), r.subscriber)
    row(tr("Account"), r.account)
    row(tr("Plan"), r.plan)
    rule()
    centered(tr("Amount"), 22f)
    centered(r.amount, 58f, true)
    row(tr("For month"), r.months)
    y += 12f
    // stamp
    run {
        val text = tr("Paid receipt")
        val paint = p(30f, true, Paint.Align.CENTER)
        val tw = paint.measureText(text)
        val top = y
        val box = Paint().apply { color = ink; style = Paint.Style.STROKE; strokeWidth = 3f }
        ops += { c, _ ->
            c.save(); c.rotate(-4f, center, top + 22f)
            c.drawRect(center - tw / 2 - 16f, top, center + tw / 2 + 16f, top + 46f, box)
            c.drawText(text, center, top + 35f, paint)
            c.restore()
        }
        y += 52f
    }
    rule()
    centered(tr("Thank you for your business"), 22f)
    y += 18f

    val bmp = Bitmap.createBitmap(w, y.toInt() + 1, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    canvas.drawColor(0xFFFFFFFF.toInt())
    ops.forEach { it(canvas, y) }
    return bmp
}
