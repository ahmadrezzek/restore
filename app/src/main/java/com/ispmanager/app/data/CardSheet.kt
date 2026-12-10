package com.ispmanager.app.data

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import java.io.File

/** What one card shows and how big it is. Sizes are in millimetres. */
data class SheetSpec(
    val widthMm: Float = 85f,
    val heightMm: Float = 50f,
    /** The least space kept free around the cards. */
    val marginMm: Float = 5f,
    val gapMm: Float = 2f,
    /** True: the block of cards is centred on the page. False: it starts at the margin. */
    val centered: Boolean = true,
    /** 0 = plain frame, 1 = coloured header, 2 = compact, 3 = own picture, 10..19 = ready-made luxury designs. */
    val design: Int = 10,
    val showPrice: Boolean = true,
    val showValidity: Boolean = true,
    val showProfile: Boolean = false,
    val accent: Int = Color.rgb(11, 94, 215),
    /** The picture used when design is 3, and where the values go on it. */
    val template: Bitmap? = null,
    val fields: List<FieldPos> = FieldPos.defaults()
)

/** What goes on one card. */
data class CardFace(val network: String, val user: String, val password: String, val validity: String, val price: String, val profile: String, val phone: String = "")

/** Lays cards out on A4 pages and draws them. Used both for the preview picture and for the PDF, so they match. */
object CardSheet {
    const val A4_W_MM = 210f
    const val A4_H_MM = 297f
    private const val PT = 72f / 25.4f

    fun columns(s: SheetSpec): Int = ((A4_W_MM - 2 * s.marginMm + s.gapMm) / (s.widthMm + s.gapMm)).toInt().coerceAtLeast(0)
    fun rows(s: SheetSpec): Int = ((A4_H_MM - 2 * s.marginMm + s.gapMm) / (s.heightMm + s.gapMm)).toInt().coerceAtLeast(0)
    fun perPage(s: SheetSpec): Int = columns(s) * rows(s)
    fun pages(count: Int, s: SheetSpec): Int = if (perPage(s) == 0) 0 else (count + perPage(s) - 1) / perPage(s)

    /** Validity text such as "1d" or "12h", in the language chosen in the app. */
    fun validityText(v: String): String {
        val n = v.dropLast(1).toIntOrNull() ?: return v
        val day = v.endsWith("d")
        if (I18n.current == Lang.AR) {
            return if (day) when { n == 1 -> "يوم"; n == 2 -> "يومان"; n in 3..10 -> "$n أيام"; else -> "$n يوماً" }
            else when { n == 1 -> "ساعة"; n == 2 -> "ساعتان"; n in 3..10 -> "$n ساعات"; else -> "$n ساعة" }
        }
        return if (day) (if (n == 1) "1 day" else "$n days") else (if (n == 1) "1 hour" else "$n hours")
    }

    /** Draws one page. [scale] is how many canvas units one point is (1 for the PDF). */
    fun drawPage(c: Canvas, faces: List<CardFace>, page: Int, s: SheetSpec, scale: Float) {
        c.drawColor(Color.WHITE)
        val per = perPage(s)
        if (per == 0) return
        val cols = columns(s)
        val rws = rows(s)
        val offX = if (s.centered) (A4_W_MM - (cols * s.widthMm + (cols - 1) * s.gapMm)) / 2 else s.marginMm
        val offY = if (s.centered) (A4_H_MM - (rws * s.heightMm + (rws - 1) * s.gapMm)) / 2 else s.marginMm
        for (i in 0 until per) {
            val idx = page * per + i
            if (idx >= faces.size) break
            val col = i % cols
            val row = i / cols
            val x = (offX + col * (s.widthMm + s.gapMm)) * PT * scale
            val y = (offY + row * (s.heightMm + s.gapMm)) * PT * scale
            drawCard(c, faces[idx], RectF(x, y, x + s.widthMm * PT * scale, y + s.heightMm * PT * scale), s)
        }
    }

    private fun fit(p: Paint, text: String, maxW: Float, size: Float) {
        p.textSize = size
        val w = p.measureText(text)
        if (w > maxW && w > 0) p.textSize = size * maxW / w
    }

    private fun drawCard(c: Canvas, f: CardFace, r: RectF, s: SheetSpec) {
        val h = r.height()
        val w = r.width()
        val pad = h * 0.07f
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; color = Color.rgb(120, 120, 120); strokeWidth = maxOf(1f, h * 0.006f)
            pathEffect = DashPathEffect(floatArrayOf(h * 0.04f, h * 0.03f), 0f)
        }
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textAlign = Paint.Align.CENTER }
        val soft = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(90, 90, 90); textAlign = Paint.Align.CENTER }
        val mono = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD); textAlign = Paint.Align.CENTER }
        val cx = r.centerX()
        val inner = w - 2 * pad
        val same = f.password.isBlank() || f.password == f.user
        val codeLine = if (same) f.user else null

        fun footer(baseline: Float) {
            val parts = mutableListOf<String>()
            if (s.showValidity && f.validity.isNotBlank()) parts += tr("Valid for") + " " + validityText(f.validity)
            if (s.showPrice && f.price.isNotBlank()) parts += f.price
            if (s.showProfile && f.profile.isNotBlank()) parts += f.profile
            if (f.phone.isNotBlank()) parts += f.phone
            if (parts.isNotEmpty()) { fit(soft, parts.joinToString("   ·   "), inner, h * 0.085f); c.drawText(parts.joinToString("   ·   "), cx, baseline, soft) }
        }

        if (s.design in 10..19) { CardDesigns.draw(s.design - 10, c, f, r, s); c.drawRect(r, line); return }
        if (s.design == 3 && s.template != null) {
            c.drawBitmap(s.template, null, r, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
            for (fp in s.fields) {
                if (!fp.show) continue
                val text = when (fp.key) {
                    "user" -> f.user
                    "pass" -> f.password.ifBlank { f.user }
                    "network" -> f.network
                    "phone" -> f.phone
                    "valid" -> if (f.validity.isBlank()) "" else validityText(f.validity)
                    else -> f.price
                }
                if (text.isEmpty()) continue
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = if (fp.white) Color.WHITE else Color.BLACK; textAlign = Paint.Align.CENTER
                    typeface = if (fp.key == "user" || fp.key == "pass") Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) else Typeface.DEFAULT_BOLD
                }
                fit(p, text, w * 0.9f, h * fp.size)
                c.drawText(text, r.left + fp.x * w, r.top + fp.y * h + p.textSize * 0.35f, p)
            }
            c.drawRect(r, line)
            return
        }
        when (s.design) {
            2 -> {
                c.drawRect(r, line)
                fit(ink, f.network, inner, h * 0.12f); ink.typeface = Typeface.DEFAULT_BOLD
                c.drawText(f.network, cx, r.top + pad + h * 0.12f, ink)
                if (codeLine != null) {
                    fit(mono, codeLine, inner, h * 0.26f); c.drawText(codeLine, cx, r.centerY() + h * 0.12f, mono)
                } else {
                    val u = tr("User") + " " + f.user; val p = tr("Password") + " " + f.password
                    fit(mono, u, inner, h * 0.17f); c.drawText(u, cx, r.centerY() + h * 0.02f, mono)
                    fit(mono, p, inner, h * 0.17f); c.drawText(p, cx, r.centerY() + h * 0.22f, mono)
                }
                footer(r.bottom - pad)
            }
            else -> {
                val header = s.design == 1
                val top = if (header) r.top + h * 0.24f else r.top
                if (header) {
                    val band = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = s.accent }
                    c.drawRect(RectF(r.left, r.top, r.right, top), band)
                    val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
                    fit(white, f.network, inner, h * 0.13f); c.drawText(f.network, cx, r.top + h * 0.155f, white)
                } else {
                    ink.typeface = Typeface.DEFAULT_BOLD
                    fit(ink, f.network, inner, h * 0.13f); c.drawText(f.network, cx, r.top + pad + h * 0.12f, ink)
                }
                val area = r.bottom - top - h * 0.16f
                val mid = top + area / 2
                if (codeLine != null) {
                    soft.textSize = h * 0.08f; c.drawText(tr("Code"), cx, mid - h * 0.08f, soft)
                    fit(mono, codeLine, inner, h * 0.22f); c.drawText(codeLine, cx, mid + h * 0.12f, mono)
                } else {
                    soft.textSize = h * 0.075f
                    c.drawText(tr("User"), cx, mid - h * 0.15f, soft)
                    fit(mono, f.user, inner, h * 0.16f); c.drawText(f.user, cx, mid + h * 0.0f, mono)
                    soft.textSize = h * 0.075f
                    c.drawText(tr("Password"), cx, mid + h * 0.1f, soft)
                    fit(mono, f.password, inner, h * 0.16f); c.drawText(f.password, cx, mid + h * 0.25f, mono)
                }
                footer(r.bottom - pad)
                c.drawRect(r, line)
            }
        }
    }

    /** One card as a picture, for placing the values on a template. */
    fun previewCard(face: CardFace, s: SheetSpec, widthPx: Int): Bitmap {
        val hPx = (widthPx * s.heightMm / s.widthMm).toInt().coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(widthPx, hPx, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.WHITE)
        drawCard(c, face, RectF(0f, 0f, widthPx.toFloat(), hPx.toFloat()), s)
        return bmp
    }

    /** One page as a picture for the on-screen preview. */
    fun previewPage(faces: List<CardFace>, page: Int, s: SheetSpec, pxPerPt: Float = 1.5f): Bitmap {
        val bmp = Bitmap.createBitmap((A4_W_MM * PT * pxPerPt).toInt(), (A4_H_MM * PT * pxPerPt).toInt(), Bitmap.Config.ARGB_8888)
        drawPage(Canvas(bmp), faces, page, s, pxPerPt)
        return bmp
    }

    /** Writes every page into a PDF file. */
    fun writePdf(file: File, faces: List<CardFace>, s: SheetSpec) {
        val doc = PdfDocument()
        try {
            val n = pages(faces.size, s).coerceAtLeast(1)
            for (p in 0 until n) {
                val page = doc.startPage(PdfDocument.PageInfo.Builder((A4_W_MM * PT).toInt(), (A4_H_MM * PT).toInt(), p + 1).create())
                drawPage(page.canvas, faces, p, s, 1f)
                doc.finishPage(page)
            }
            file.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
    }

    class Lux(val name: String, val c1: Int, val c2: Int, val accent: Int, val text: Int, val layout: Int)

    val LUX = listOf(
        Lux("Black and gold", 0xFF0B0B0F.toInt(), 0xFF2A2412.toInt(), 0xFFD4AF37.toInt(), 0xFFF5E6B3.toInt(), 0),
        Lux("Emerald stripe", 0xFF052E27.toInt(), 0xFF0B5D4B.toInt(), 0xFFE6C86E.toInt(), 0xFFF2F2E8.toInt(), 1)
    )

    internal fun drawLuxury(c: Canvas, f: CardFace, r: RectF, t: Lux, s: SheetSpec) {
        val h = r.height()
        val w = r.width()
        val radius = h * 0.07f
        c.save()
        val clip = android.graphics.Path().apply { addRoundRect(r, radius, radius, android.graphics.Path.Direction.CW) }
        c.clipPath(clip)
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = android.graphics.LinearGradient(r.left, r.top, r.right, r.bottom, t.c1, t.c2, android.graphics.Shader.TileMode.CLAMP) }
        c.drawRect(r, bg)
        val gold = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = t.accent; style = Paint.Style.STROKE; strokeWidth = maxOf(1f, h * 0.008f) }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = t.accent; style = Paint.Style.FILL }
        var left = r.left; var right = r.right
        var top = r.top; val bottom = r.bottom
        when (t.layout) {
            1 -> {
                val stripe = w * 0.17f
                c.drawRect(RectF(r.left, r.top, r.left + stripe, r.bottom), fill)
                val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = t.c1; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
                fit(ink, f.network, h * 0.8f, h * 0.12f)
                c.save(); c.rotate(-90f, r.left + stripe / 2, r.centerY())
                c.drawText(f.network, r.left + stripe / 2, r.centerY() + ink.textSize * 0.35f - (if (f.phone.isBlank()) 0f else h * 0.04f), ink)
                if (f.phone.isNotBlank()) {
                    val ph = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = t.c1; textAlign = Paint.Align.CENTER }
                    fit(ph, f.phone, h * 0.8f, h * 0.075f)
                    c.drawText(f.phone, r.left + stripe / 2, r.centerY() + ink.textSize * 0.35f + h * 0.08f, ph)
                }
                c.restore()
                left = r.left + stripe
            }
            2 -> {
                val tri = android.graphics.Path().apply { moveTo(r.right, r.top); lineTo(r.right - w * 0.28f, r.top); lineTo(r.right, r.top + h * 0.5f); close() }
                c.drawPath(tri, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = t.accent; alpha = 60 })
                val tri2 = android.graphics.Path().apply { moveTo(r.left, r.bottom); lineTo(r.left + w * 0.22f, r.bottom); lineTo(r.left, r.bottom - h * 0.4f); close() }
                c.drawPath(tri2, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = t.accent; alpha = 60 })
            }
        }
        val inset = h * 0.05f
        c.drawRoundRect(RectF(left + inset, r.top + inset, right - inset, r.bottom - inset), radius * 0.6f, radius * 0.6f, gold)
        val inset2 = h * 0.075f
        gold.strokeWidth = maxOf(0.6f, h * 0.003f)
        c.drawRoundRect(RectF(left + inset2, r.top + inset2, right - inset2, r.bottom - inset2), radius * 0.4f, radius * 0.4f, gold)
        // little diamonds on the corners of the frame
        val dm = h * 0.022f
        fun diamond(x: Float, y: Float) {
            val d = android.graphics.Path().apply { moveTo(x, y - dm); lineTo(x + dm, y); lineTo(x, y + dm); lineTo(x - dm, y); close() }
            c.drawPath(d, fill)
        }
        diamond(left + inset, r.top + inset); diamond(right - inset, r.top + inset)
        diamond(left + inset, r.bottom - inset); diamond(right - inset, r.bottom - inset)

        val cx = (left + right) / 2
        val inner = (right - left) - 2 * h * 0.16f
        val title = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = t.accent; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = t.text; textAlign = Paint.Align.CENTER }
        val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = t.accent; textAlign = Paint.Align.CENTER; textSize = h * 0.065f }
        val mono = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = t.text; textAlign = Paint.Align.CENTER; typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) }
        var y = r.top + h * 0.2f
        if (t.layout != 1) {
            fit(title, f.network, inner, h * 0.12f); c.drawText(f.network, cx, y, title)
            val ly = y + h * 0.05f
            c.drawLine(cx - inner * 0.3f, ly, cx - dm * 2, ly, gold); c.drawLine(cx + dm * 2, ly, cx + inner * 0.3f, ly, gold); diamond(cx, ly)
            y = ly + h * 0.04f
            if (f.phone.isNotBlank()) { fit(label, f.phone, inner, h * 0.065f); c.drawText(f.phone, cx, ly + h * 0.085f, label); y += h * 0.06f }
        } else y = r.top + h * 0.17f
        val same = f.password.isBlank() || f.password == f.user
        if (same) {
            c.drawText(tr("Code"), cx, y + h * 0.1f, label)
            fit(mono, f.user, inner, h * 0.2f); c.drawText(f.user, cx, y + h * 0.3f, mono)
        } else {
            c.drawText(tr("User"), cx, y + h * 0.06f, label)
            fit(mono, f.user, inner, h * 0.15f); c.drawText(f.user, cx, y + h * 0.2f, mono)
            c.drawText(tr("Password"), cx, y + h * 0.31f, label)
            fit(mono, f.password, inner, h * 0.15f); c.drawText(f.password, cx, y + h * 0.45f, mono)
        }
        val parts = mutableListOf<String>()
        if (s.showValidity && f.validity.isNotBlank()) parts += tr("Valid for") + " " + validityText(f.validity)
        if (s.showPrice && f.price.isNotBlank()) parts += f.price
        if (s.showProfile && f.profile.isNotBlank()) parts += f.profile
        if (parts.isNotEmpty()) {
            val line = parts.joinToString("   ◆   ")
            fit(text, line, inner, h * 0.075f); c.drawText(line, cx, r.bottom - h * 0.115f, text)
        }
        c.restore()
    }
}
