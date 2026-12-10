package com.ispmanager.app.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.core.content.FileProvider
import com.ispmanager.app.data.CommentCodec
import com.ispmanager.app.data.Subscriber
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

private fun shareCacheFile(context: Context, fileName: String, mime: String, title: String, write: (File) -> Unit) {
    val dir = File(context.cacheDir, "shared").apply { mkdirs() }
    val file = File(dir, fileName)
    write(file)
    val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = mime
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, title))
}

fun shareText(context: Context, fileName: String, mime: String, text: String, title: String) =
    shareCacheFile(context, fileName, mime, title) { it.writeText(text) }

fun shareHotspotPages(context: Context, pages: Map<String, String>, title: String) =
    shareCacheFile(context, "hotspot-pages.zip", "application/zip", title) { file ->
        java.util.zip.ZipOutputStream(file.outputStream()).use { zip ->
            for ((name, html) in pages) {
                zip.putNextEntry(java.util.zip.ZipEntry(name))
                zip.write(html.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
    }

/** Opens the share sheet with a PDF of printable cards. */
fun shareCardsPdf(context: Context, faces: List<com.ispmanager.app.data.CardFace>, spec: com.ispmanager.app.data.SheetSpec) {
    shareCacheFile(context, "cards.pdf", "application/pdf", "Share cards") { com.ispmanager.app.data.CardSheet.writePdf(it, faces, spec) }
}

/** Opens the share sheet with the receipt picture (WhatsApp, Bluetooth, etc.). */
fun shareReceiptImage(context: Context, r: Receipt, bmp: Bitmap) {
    shareCacheFile(context, "receipt-${r.number}.png", "image/png", "Share receipt") {
        it.outputStream().use { out -> bmp.compress(Bitmap.CompressFormat.PNG, 100, out) }
    }
}

/** Numbers for the monthly report picture. */
data class ReportData(
    val title: String,
    val total: Int,
    val online: Int,
    val paid: Int,
    val unpaid: Int,
    val collected: Double,
    val expected: Double,
    val sectors: List<Pair<String, Int>>,
    val months: List<Pair<String, Double>>
)

/** Draws the monthly summary as a PNG and opens the share sheet. */
fun shareMonthlyReport(context: Context, d: ReportData) {
    val w = 1000
    val rowsH = 52 * d.sectors.take(8).size
    val h = 720 + rowsH
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    c.drawColor(0xFFFFFFFF.toInt())
    val rtl = com.ispmanager.app.data.I18n.current == com.ispmanager.app.data.Lang.AR

    fun paint(size: Float, color: Int, bold: Boolean = false) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size
        this.color = color
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        textAlign = if (rtl) Paint.Align.RIGHT else Paint.Align.LEFT
    }
    val x0 = if (rtl) w - 50f else 50f
    fun text(t: String, y: Float, p: Paint) = c.drawText(t, x0, y, p)

    c.drawRect(0f, 0f, w.toFloat(), 130f, Paint().apply { color = 0xFF0B5FFF.toInt() })
    text(com.ispmanager.app.data.tr("Monthly report"), 60f, paint(30f, 0xFFDCE6FF.toInt()))
    text(d.title, 108f, paint(46f, 0xFFFFFFFF.toInt(), true))

    fun money(v: Double) = "$" + String.format(Locale.US, "%,.0f", v)
    val stats = listOf(
        com.ispmanager.app.data.tr("Subscribers") to d.total.toString(),
        com.ispmanager.app.data.tr("Online now") to d.online.toString(),
        com.ispmanager.app.data.tr("Paid") to d.paid.toString(),
        com.ispmanager.app.data.tr("Unpaid") to d.unpaid.toString(),
        com.ispmanager.app.data.tr("Collected") to money(d.collected),
        com.ispmanager.app.data.tr("Expected") to money(d.expected)
    )
    var y = 210f
    stats.forEachIndexed { i, (k, v) ->
        val col = i % 2
        val row = i / 2
        val bx = 50f + col * 470f
        val by = 180f + row * 130f
        c.drawRoundRect(bx, by, bx + 440f, by + 110f, 20f, 20f, Paint().apply { color = 0xFFF4F6F8.toInt() })
        val tx = if (rtl) bx + 420f else bx + 20f
        c.drawText(k, tx, by + 40f, paint(26f, 0xFF5B6B7F.toInt()))
        c.drawText(v, tx, by + 90f, paint(44f, 0xFF0F1B2D.toInt(), true))
    }
    y = 600f

    // Bars for the last months.
    val top = d.months.maxOfOrNull { it.second }?.coerceAtLeast(1.0) ?: 1.0
    val slot = 900f / d.months.size.coerceAtLeast(1)
    d.months.forEachIndexed { i, (label, v) ->
        val bh = (120 * (v / top)).toFloat().coerceAtLeast(3f)
        val x = 50f + i * slot + slot * 0.2f
        c.drawRect(x, y + 130f - bh, x + slot * 0.6f, y + 130f, Paint().apply { color = if (i == d.months.lastIndex) 0xFF0B5FFF.toInt() else 0xFFC9D6F2.toInt() })
        val p = paint(20f, 0xFF5B6B7F.toInt()).apply { textAlign = Paint.Align.CENTER }
        c.drawText(label, x + slot * 0.3f, y + 160f, p)
    }
    y += 230f
    if (d.sectors.isNotEmpty()) {
        text(com.ispmanager.app.data.tr("Subscribers per sector"), y, paint(28f, 0xFF0F1B2D.toInt(), true))
        y += 50f
        val right = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 28f; color = 0xFF0F1B2D.toInt(); typeface = Typeface.DEFAULT_BOLD; textAlign = if (rtl) Paint.Align.LEFT else Paint.Align.RIGHT }
        val rx = if (rtl) 50f else w - 50f
        d.sectors.take(8).forEach { (name, n) ->
            text(name, y, paint(28f, 0xFF5B6B7F.toInt()))
            c.drawText(n.toString(), rx, y, right)
            y += 52f
        }
    }
    shareCacheFile(context, "report-${d.title.replace(' ', '-')}.png", "image/png", com.ispmanager.app.data.tr("Share report")) {
        it.outputStream().use { out -> bmp.compress(Bitmap.CompressFormat.PNG, 100, out) }
    }
}
