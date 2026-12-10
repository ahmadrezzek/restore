package com.ispmanager.app.data

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface

/** Ten ready-made card designs. Each has its own layout, not only its own colours. */
object CardDesigns {
    val NAMES = listOf("Black and gold", "Emerald stripe", "Ticket", "Wi-Fi waves", "Diagonal split", "Minimal white", "Neon", "Wave", "Dots plate", "Boarding pass")

    fun draw(i: Int, c: Canvas, f: CardFace, r: RectF, s: SheetSpec) {
        c.save()
        val radius = r.height() * 0.06f
        c.clipPath(Path().apply { addRoundRect(r, radius, radius, Path.Direction.CW) })
        when (i) {
            0 -> CardSheet.drawLuxury(c, f, r, CardSheet.LUX[0], s)
            1 -> CardSheet.drawLuxury(c, f, r, CardSheet.LUX[1], s)
            2 -> ticket(c, f, r, s)
            3 -> waves(c, f, r, s)
            4 -> diagonal(c, f, r, s)
            5 -> minimal(c, f, r, s)
            6 -> neon(c, f, r, s)
            7 -> wave(c, f, r, s)
            8 -> dots(c, f, r, s)
            else -> boarding(c, f, r, s)
        }
        c.restore()
    }

    // ---- helpers ----------------------------------------------------------------

    private fun txt(c: Canvas, text: String, x: Float, y: Float, size: Float, color: Int, maxW: Float, bold: Boolean = false, mono: Boolean = false, align: Paint.Align = Paint.Align.CENTER) {
        if (text.isBlank()) return
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color; textAlign = align; textSize = size
            typeface = if (mono) Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) else if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        val w = p.measureText(text)
        if (w > maxW && w > 0) p.textSize = size * maxW / w
        c.drawText(text, x, y, p)
    }

    private fun ident(c: Canvas, f: CardFace, x: Float, y: Float, maxW: Float, h: Float, nameColor: Int, phoneColor: Int, align: Paint.Align, size: Float = 0.11f) {
        txt(c, f.network, x, y, h * size, nameColor, maxW, bold = true, align = align)
        if (f.phone.isNotBlank()) txt(c, f.phone, x, y + h * 0.085f, h * 0.065f, phoneColor, maxW, align = align)
    }

    /** User and password, or one code when both are the same. [yMid] is the middle of the block. */
    private fun creds(c: Canvas, f: CardFace, x: Float, yMid: Float, maxW: Float, h: Float, value: Int, label: Int, align: Paint.Align) {
        if (f.password.isBlank() || f.password == f.user) {
            txt(c, tr("Code"), x, yMid - h * 0.09f, h * 0.07f, label, maxW, align = align)
            txt(c, f.user, x, yMid + h * 0.1f, h * 0.2f, value, maxW, mono = true, align = align)
        } else {
            txt(c, tr("User"), x, yMid - h * 0.17f, h * 0.065f, label, maxW, align = align)
            txt(c, f.user, x, yMid - h * 0.04f, h * 0.14f, value, maxW, mono = true, align = align)
            txt(c, tr("Password"), x, yMid + h * 0.07f, h * 0.065f, label, maxW, align = align)
            txt(c, f.password, x, yMid + h * 0.2f, h * 0.14f, value, maxW, mono = true, align = align)
        }
    }

    private fun parts(f: CardFace, s: SheetSpec): List<String> {
        val l = mutableListOf<String>()
        if (s.showValidity && f.validity.isNotBlank()) l += tr("Valid for") + " " + CardSheet.validityText(f.validity)
        if (s.showPrice && f.price.isNotBlank()) l += f.price
        if (s.showProfile && f.profile.isNotBlank()) l += f.profile
        return l
    }

    private fun footer(c: Canvas, f: CardFace, s: SheetSpec, x: Float, y: Float, maxW: Float, h: Float, color: Int, align: Paint.Align) {
        val p = parts(f, s)
        if (p.isNotEmpty()) txt(c, p.joinToString("   ·   "), x, y, h * 0.075f, color, maxW, align = align)
    }

    private fun fill(c: Canvas, r: RectF, color: Int) = c.drawRect(r, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })

    private fun grad(c: Canvas, r: RectF, a: Int, b: Int) =
        c.drawRect(r, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = LinearGradient(r.left, r.top, r.right, r.bottom, a, b, Shader.TileMode.CLAMP) })

    private fun stroke(color: Int, w: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; style = Paint.Style.STROKE; strokeWidth = w }

    // ---- 2: ticket ---------------------------------------------------------------

    private fun ticket(c: Canvas, f: CardFace, r: RectF, s: SheetSpec) {
        val h = r.height(); val w = r.width()
        val red = 0xFF9E1B32.toInt()
        fill(c, r, 0xFFFFF6E5.toInt())
        val lineX = r.left + w * 0.3f
        fill(c, RectF(r.left, r.top, lineX, r.bottom), red)
        // stub: validity and price
        val white = Color.WHITE
        val stubW = lineX - r.left
        val p = parts(f, s)
        if (p.isNotEmpty()) {
            txt(c, tr("Valid for"), r.left + stubW / 2, r.top + h * 0.28f, h * 0.07f, 0xFFF3C6CE.toInt(), stubW * 0.85f)
            f.validity.takeIf { s.showValidity && it.isNotBlank() }?.let { txt(c, CardSheet.validityText(it), r.left + stubW / 2, r.top + h * 0.42f, h * 0.12f, white, stubW * 0.85f, bold = true) }
            if (s.showPrice && f.price.isNotBlank()) txt(c, f.price, r.left + stubW / 2, r.top + h * 0.72f, h * 0.15f, white, stubW * 0.85f, bold = true)
        }
        val dash = stroke(0xFFB88A8F.toInt(), maxOf(1f, h * 0.008f)).apply { pathEffect = DashPathEffect(floatArrayOf(h * 0.04f, h * 0.03f), 0f) }
        c.drawLine(lineX, r.top, lineX, r.bottom, dash)
        // notches
        val cut = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        c.drawCircle(lineX, r.top, h * 0.06f, cut); c.drawCircle(lineX, r.bottom, h * 0.06f, cut)
        val cx = lineX + (r.right - lineX) / 2
        val mw = (r.right - lineX) * 0.86f
        ident(c, f, cx, r.top + h * 0.2f, mw, h, red, 0xFF6B4F52.toInt(), Paint.Align.CENTER)
        creds(c, f, cx, r.top + h * 0.62f, mw, h, 0xFF2B1B1D.toInt(), red, Paint.Align.CENTER)
        c.drawRect(r, stroke(red, maxOf(1f, h * 0.012f)))
    }

    // ---- 3: wi-fi waves ----------------------------------------------------------

    private fun waves(c: Canvas, f: CardFace, r: RectF, s: SheetSpec) {
        val h = r.height(); val w = r.width()
        grad(c, r, 0xFF0B2A6F.toInt(), 0xFF1E64F0.toInt())
        val ox = r.right - w * 0.18f; val oy = r.bottom - h * 0.12f
        for (i in 1..4) {
            val rad = h * 0.2f * i
            c.drawArc(RectF(ox - rad, oy - rad, ox + rad, oy + rad), 225f, 90f, false, stroke(Color.WHITE, h * 0.035f).apply { alpha = 90 - i * 12; strokeCap = Paint.Cap.ROUND })
        }
        c.drawCircle(ox, oy, h * 0.04f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; alpha = 160 })
        val x = r.left + w * 0.07f; val mw = w * 0.6f
        ident(c, f, x, r.top + h * 0.2f, mw, h, Color.WHITE, 0xFFBFD3FF.toInt(), Paint.Align.LEFT)
        creds(c, f, x, r.top + h * 0.55f, mw, h, Color.WHITE, 0xFF9FC0FF.toInt(), Paint.Align.LEFT)
        footer(c, f, s, x, r.bottom - h * 0.08f, w * 0.62f, h, 0xFFD6E4FF.toInt(), Paint.Align.LEFT)
    }

    // ---- 4: diagonal split -------------------------------------------------------

    private fun diagonal(c: Canvas, f: CardFace, r: RectF, s: SheetSpec) {
        val h = r.height(); val w = r.width()
        fill(c, r, 0xFFFFFFFF.toInt())
        val teal = 0xFF0F766E.toInt()
        c.drawPath(Path().apply { moveTo(r.left, r.top); lineTo(r.left + w * 0.4f, r.top); lineTo(r.left + w * 0.28f, r.bottom); lineTo(r.left, r.bottom); close() }, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = teal })
        c.drawPath(Path().apply { moveTo(r.left + w * 0.4f, r.top); lineTo(r.left + w * 0.44f, r.top); lineTo(r.left + w * 0.32f, r.bottom); lineTo(r.left + w * 0.28f, r.bottom); close() }, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF59E0B.toInt() })
        val lw = w * 0.24f
        txt(c, f.network, r.left + w * 0.13f, r.top + h * 0.45f, h * 0.12f, Color.WHITE, lw, bold = true)
        if (f.phone.isNotBlank()) txt(c, f.phone, r.left + w * 0.13f, r.top + h * 0.56f, h * 0.07f, 0xFFCDEDEA.toInt(), lw)
        val x = r.left + w * 0.7f; val mw = w * 0.4f
        creds(c, f, x, r.top + h * 0.45f, mw, h, 0xFF0B1F1D.toInt(), teal, Paint.Align.CENTER)
        footer(c, f, s, x, r.bottom - h * 0.09f, w * 0.45f, h, 0xFF4B5563.toInt(), Paint.Align.CENTER)
        c.drawRect(r, stroke(0xFFE5E7EB.toInt(), maxOf(1f, h * 0.01f)))
    }

    // ---- 5: minimal white --------------------------------------------------------

    private fun minimal(c: Canvas, f: CardFace, r: RectF, s: SheetSpec) {
        val h = r.height(); val w = r.width()
        fill(c, r, Color.WHITE)
        fill(c, RectF(r.left, r.top, r.right, r.top + h * 0.045f), 0xFF2563EB.toInt())
        val x = r.left + w * 0.07f
        txt(c, f.network, x, r.top + h * 0.19f, h * 0.1f, 0xFF111827.toInt(), w * 0.55f, bold = true, align = Paint.Align.LEFT)
        txt(c, f.phone, r.right - w * 0.07f, r.top + h * 0.19f, h * 0.07f, 0xFF6B7280.toInt(), w * 0.35f, align = Paint.Align.RIGHT)
        creds(c, f, x, r.top + h * 0.56f, w * 0.86f, h, 0xFF111827.toInt(), 0xFF9CA3AF.toInt(), Paint.Align.LEFT)
        c.drawLine(x, r.bottom - h * 0.17f, r.right - w * 0.07f, r.bottom - h * 0.17f, stroke(0xFFE5E7EB.toInt(), maxOf(1f, h * 0.008f)))
        footer(c, f, s, x, r.bottom - h * 0.07f, w * 0.86f, h, 0xFF6B7280.toInt(), Paint.Align.LEFT)
        c.drawRect(r, stroke(0xFFD1D5DB.toInt(), maxOf(1f, h * 0.008f)))
    }

    // ---- 6: neon -----------------------------------------------------------------

    private fun neon(c: Canvas, f: CardFace, r: RectF, s: SheetSpec) {
        val h = r.height(); val w = r.width()
        fill(c, r, 0xFF070B14.toInt())
        val cyan = 0xFF22D3EE.toInt(); val pink = 0xFFF472B6.toInt()
        val box = RectF(r.left + h * 0.06f, r.top + h * 0.06f, r.right - h * 0.06f, r.bottom - h * 0.06f)
        val rad = h * 0.07f
        c.drawRoundRect(box, rad, rad, stroke(cyan, h * 0.035f).apply { alpha = 40 })
        c.drawRoundRect(box, rad, rad, stroke(cyan, h * 0.02f).apply { alpha = 100 })
        c.drawRoundRect(box, rad, rad, stroke(cyan, h * 0.008f))
        c.drawLine(box.left + w * 0.08f, box.top + h * 0.3f, box.right - w * 0.08f, box.top + h * 0.3f, stroke(pink, h * 0.006f).apply { alpha = 160 })
        val cx = r.centerX(); val mw = w * 0.8f
        ident(c, f, cx, r.top + h * 0.2f, mw, h, cyan, 0xFF7DD3E8.toInt(), Paint.Align.CENTER, 0.1f)
        creds(c, f, cx, r.top + h * 0.6f, mw, h, Color.WHITE, pink, Paint.Align.CENTER)
        footer(c, f, s, cx, r.bottom - h * 0.12f, mw, h, cyan, Paint.Align.CENTER)
    }

    // ---- 7: wave -----------------------------------------------------------------

    private fun wave(c: Canvas, f: CardFace, r: RectF, s: SheetSpec) {
        val h = r.height(); val w = r.width()
        fill(c, r, Color.WHITE)
        fun layer(top: Float, color: Int, alpha: Int) {
            val p = Path().apply {
                moveTo(r.left, r.top + h * top)
                cubicTo(r.left + w * 0.3f, r.top + h * (top - 0.2f), r.left + w * 0.6f, r.top + h * (top + 0.2f), r.right, r.top + h * (top - 0.05f))
                lineTo(r.right, r.bottom); lineTo(r.left, r.bottom); close()
            }
            c.drawPath(p, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; this.alpha = alpha })
        }
        layer(0.68f, 0xFF0EA5E9.toInt(), 90)
        layer(0.76f, 0xFF0369A1.toInt(), 255)
        val x = r.left + w * 0.07f
        ident(c, f, x, r.top + h * 0.2f, w * 0.7f, h, 0xFF0C4A6E.toInt(), 0xFF64748B.toInt(), Paint.Align.LEFT)
        creds(c, f, x, r.top + h * 0.5f, w * 0.8f, h, 0xFF0F172A.toInt(), 0xFF0284C7.toInt(), Paint.Align.LEFT)
        footer(c, f, s, x, r.bottom - h * 0.07f, w * 0.86f, h, Color.WHITE, Paint.Align.LEFT)
    }

    // ---- 8: dots plate -----------------------------------------------------------

    private fun dots(c: Canvas, f: CardFace, r: RectF, s: SheetSpec) {
        val h = r.height(); val w = r.width()
        grad(c, r, 0xFF7C3AED.toInt(), 0xFF3B1D8F.toInt())
        val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; alpha = 40 }
        var y = r.top + h * 0.05f
        var row = 0
        while (y < r.bottom) {
            var x = r.left + (if (row % 2 == 0) h * 0.04f else h * 0.08f)
            while (x < r.right) { c.drawCircle(x, y, h * 0.012f, dot); x += h * 0.08f }
            y += h * 0.08f; row++
        }
        val cx = r.centerX()
        ident(c, f, cx, r.top + h * 0.15f, w * 0.85f, h, Color.WHITE, 0xFFD9CCFF.toInt(), Paint.Align.CENTER, 0.1f)
        val plate = RectF(r.left + w * 0.1f, r.top + h * 0.34f, r.right - w * 0.1f, r.top + h * 0.8f)
        c.drawRoundRect(plate, h * 0.05f, h * 0.05f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
        creds(c, f, cx, plate.centerY() - h * 0.01f, plate.width() * 0.88f, h, 0xFF1E1B4B.toInt(), 0xFF7C3AED.toInt(), Paint.Align.CENTER)
        footer(c, f, s, cx, r.bottom - h * 0.07f, w * 0.85f, h, Color.WHITE, Paint.Align.CENTER)
    }

    // ---- 9: boarding pass --------------------------------------------------------

    private fun boarding(c: Canvas, f: CardFace, r: RectF, s: SheetSpec) {
        val h = r.height(); val w = r.width()
        val navy = 0xFF0B1F3A.toInt(); val orange = 0xFFF97316.toInt()
        fill(c, r, Color.WHITE)
        fill(c, RectF(r.left, r.top, r.right, r.top + h * 0.24f), navy)
        fill(c, RectF(r.left, r.top + h * 0.24f, r.right, r.top + h * 0.265f), orange)
        txt(c, f.network, r.left + w * 0.05f, r.top + h * 0.16f, h * 0.11f, Color.WHITE, w * 0.55f, bold = true, align = Paint.Align.LEFT)
        txt(c, f.phone, r.right - w * 0.05f, r.top + h * 0.16f, h * 0.075f, 0xFFB6C5DC.toInt(), w * 0.35f, align = Paint.Align.RIGHT)
        val lineX = r.left + w * 0.72f
        val dash = stroke(0xFF94A3B8.toInt(), maxOf(1f, h * 0.008f)).apply { pathEffect = DashPathEffect(floatArrayOf(h * 0.04f, h * 0.03f), 0f) }
        c.drawLine(lineX, r.top + h * 0.3f, lineX, r.bottom - h * 0.05f, dash)
        creds(c, f, r.left + w * 0.36f, r.top + h * 0.6f, w * 0.62f, h, navy, orange, Paint.Align.CENTER)
        val sx = lineX + (r.right - lineX) / 2; val sw = (r.right - lineX) * 0.85f
        if (s.showValidity && f.validity.isNotBlank()) {
            txt(c, tr("Valid for"), sx, r.top + h * 0.42f, h * 0.065f, 0xFF64748B.toInt(), sw)
            txt(c, CardSheet.validityText(f.validity), sx, r.top + h * 0.55f, h * 0.1f, navy, sw, bold = true)
        }
        if (s.showPrice && f.price.isNotBlank()) txt(c, f.price, sx, r.top + h * 0.78f, h * 0.13f, orange, sw, bold = true)
        if (s.showProfile && f.profile.isNotBlank()) txt(c, f.profile, r.left + w * 0.36f, r.bottom - h * 0.07f, h * 0.07f, 0xFF64748B.toInt(), w * 0.62f)
        c.drawRect(r, stroke(0xFFCBD5E1.toInt(), maxOf(1f, h * 0.008f)))
    }
}
