package com.ispmanager.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.ui.unit.Dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.ispmanager.app.data.Lang
import com.ispmanager.app.data.translate
import com.ispmanager.app.data.tr
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object Ui {
    /** Set from the theme setting before the screens are composed. */
    @Volatile var dark = false

    val Primary get() = if (dark) Color(0xFF49D6EF) else Color(0xFF006C80)
    val Good get() = if (dark) Color(0xFF5FD393) else Color(0xFF0E6B3F)
    val GoodBg get() = if (dark) Color(0xFF123324) else Color(0xFFE2F4EA)
    val Bad get() = if (dark) Color(0xFFFF8D86) else Color(0xFFA3201A)
    val BadBg get() = if (dark) Color(0xFF3A1B1A) else Color(0xFFFCE8E6)
    val Warn get() = if (dark) Color(0xFFFFB454) else Color(0xFF8A4B00)
    val WarnBg get() = if (dark) Color(0xFF3A2A10) else Color(0xFFFFEFD6)
    val Off get() = if (dark) Color(0xFFB4C0CF) else Color(0xFF4A5668)
    val OffBg get() = if (dark) Color(0xFF243142) else Color(0xFFE8ECF1)
    val Muted get() = if (dark) Color(0xFF9AA9BB) else Color(0xFF5B6B7F)
    val Page get() = if (dark) Color(0xFF0B1524) else Color(0xFFF4F6F8)
    val Card get() = if (dark) Color(0xFF132235) else Color.White
    val Line get() = if (dark) Color(0xFF2A4058) else Color(0xFFE3E8EF)
    val Track get() = if (dark) Color(0xFF20364C) else Color(0xFFEEF1F5)
    val TrackBar get() = if (dark) Color(0xFF286D80) else Color(0xFFC9D6F2)
    val BadLine get() = if (dark) Color(0xFF7A3A37) else Color(0xFFF3B7B2)
    val WarnLine get() = if (dark) Color(0xFF8A6A2E) else Color(0xFFF0B866)
    val Orange get() = if (dark) Color(0xFFFFA24D) else Color(0xFFB45309)
    val Text get() = if (dark) Color(0xFFE8EEF5) else Color(0xFF0F1B2D)
}

private val IspShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

private val IspTypography = Typography(
    headlineLarge = TextStyle(fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.5).sp, lineHeight = 34.sp),
    headlineMedium = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold, lineHeight = 28.sp),
    headlineSmall = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.Bold, lineHeight = 24.sp),
    titleLarge = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.Bold, lineHeight = 24.sp),
    titleMedium = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, lineHeight = 22.sp),
    titleSmall = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, lineHeight = 20.sp),
    bodyLarge = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Normal, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Normal, lineHeight = 22.sp),
    bodySmall = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Normal, lineHeight = 18.sp),
    labelLarge = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium, lineHeight = 20.sp),
    labelMedium = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.3.sp, lineHeight = 16.sp),
    labelSmall = TextStyle(fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp, lineHeight = 14.sp)
)

@Composable
fun IspTheme(dark: Boolean, content: @Composable () -> Unit) {
    Ui.dark = dark
    MaterialTheme(
        colorScheme = if (dark) darkColorScheme(
            primary = Ui.Primary, background = Ui.Page, surface = Ui.Card,
            onSurface = Ui.Text, onBackground = Ui.Text, onSurfaceVariant = Ui.Muted,
            surfaceVariant = Ui.Track, outline = Ui.Line, outlineVariant = Ui.Line,
            surfaceContainer = Ui.Card, surfaceContainerHigh = Ui.Card, onPrimary = Color(0xFF0B1524),
            secondaryContainer = Color(0xFF164050), onSecondaryContainer = Ui.Text,
            primaryContainer = Color(0xFF144254), onPrimaryContainer = Color(0xFFC1F5FF),
            tertiaryContainer = Ui.GoodBg, onTertiaryContainer = Ui.Good,
            errorContainer = Ui.BadBg, onErrorContainer = Ui.Bad
        ) else lightColorScheme(
            primary = Ui.Primary, background = Ui.Page, surface = Color.White,
            onSurface = Ui.Text, onBackground = Ui.Text, surfaceContainer = Color.White,
            surfaceContainerHigh = Color.White, onSurfaceVariant = Ui.Muted,
            outline = Ui.Line, outlineVariant = Ui.Line,
            primaryContainer = Color(0xFFE6EEFF), onPrimaryContainer = Color(0xFF0038CC),
            tertiaryContainer = Ui.GoodBg, onTertiaryContainer = Ui.Good,
            errorContainer = Ui.BadBg, onErrorContainer = Ui.Bad
        ),
        shapes = IspShapes,
        typography = IspTypography,
        content = content
    )
}

/** Page header: optional back arrow, big bold title, optional subtitle and actions. */
@Composable
fun Bar(
    title: String,
    onBack: (() -> Unit)? = null,
    subtitle: String? = null,
    actions: @Composable RowScope.() -> Unit = {}
) {
    Row(
        Modifier.fillMaxWidth().background(Ui.Page)
            .padding(start = if (onBack != null) 4.dp else 20.dp, end = 12.dp, top = 10.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack, modifier = Modifier.size(44.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Ui.Text)
            }
        }
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, color = Ui.Text)
            if (subtitle != null) Text(subtitle, fontSize = 12.sp, color = Ui.Muted)
        }
        actions()
    }
}

/** Round avatar with the initials of a name; the ring shows the state. */
@Composable
fun Avatar(name: String, ring: Color, size: Dp = 42.dp) {
    val initials = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(2)
        .joinToString("") { it.first().uppercase() }.ifEmpty { "?" }
    Box(
        Modifier.size(size).border(2.dp, ring, CircleShape).padding(3.dp).background(Ui.OffBg, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        androidx.compose.material3.Text(initials, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = Ui.Text)
    }
}

/** Row of pill tabs used inside a section (for example Sectors | Ports | Alerts). */
@Composable
fun SegmentTabs(labels: List<String>, selected: Int, badges: Map<Int, Int> = emptyMap(), onSelect: (Int) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
            .background(Ui.Track, RoundedCornerShape(16.dp)).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        labels.forEachIndexed { i, label ->
            val on = i == selected
            Box(
                Modifier.weight(1f)
                    .background(
                        if (on) Ui.Card else Color.Transparent,
                        RoundedCornerShape(13.dp)
                    )
                    .clickable { onSelect(i) }
                    .padding(vertical = 10.dp, horizontal = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(
                        label,
                        fontSize = 13.sp,
                        fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                        color = if (on) Ui.Primary else Ui.Muted
                    )
                    val n = badges[i] ?: 0
                    if (n > 0) Pill(n.toString(), Color.White, Ui.Bad)
                }
            }
        }
    }
}

/** Small grey label above a group of settings. */
@Composable
fun GroupLabel(text: String) {
    Text(text.uppercase(), color = Ui.Muted, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 4.dp, top = 8.dp))
}

/** Asks before a risky action. */
@Composable
fun ConfirmDialog(title: String, text: String, confirm: String, danger: Boolean = false, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = { onDismiss(); onConfirm() }) { Text(confirm, color = if (danger) Ui.Bad else Ui.Primary) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/** Bars for the last days of usage: download (blue) with upload (orange) side by side. */
@Composable
fun UsageBars(days: List<Triple<java.time.LocalDate, Long, Long>>, modifier: Modifier = Modifier) {
    val top = days.maxOfOrNull { maxOf(it.second, it.third) }?.coerceAtLeast(1L) ?: 1L
    Canvas(modifier) {
        val n = days.size.coerceAtLeast(1)
        val slot = size.width / n
        val bar = slot * 0.34f
        days.forEachIndexed { i, d ->
            val x = i * slot + slot * 0.12f
            val h1 = (size.height - 4f) * (d.second.toFloat() / top)
            val h2 = (size.height - 4f) * (d.third.toFloat() / top)
            drawRect(Ui.Primary, Offset(x, size.height - h1.coerceAtLeast(2f)), androidx.compose.ui.geometry.Size(bar, h1.coerceAtLeast(2f)))
            drawRect(Ui.Orange, Offset(x + bar + 2f, size.height - h2.coerceAtLeast(2f)), androidx.compose.ui.geometry.Size(bar, h2.coerceAtLeast(2f)))
        }
    }
}

fun formatBytes(b: Long): String = when {
    b >= 1_000_000_000_000L -> String.format(java.util.Locale.US, "%.2f TB", b / 1e12)
    b >= 1_000_000_000L -> String.format(java.util.Locale.US, "%.1f GB", b / 1e9)
    b >= 1_000_000L -> String.format(java.util.Locale.US, "%.0f MB", b / 1e6)
    b >= 1_000L -> String.format(java.util.Locale.US, "%.0f KB", b / 1e3)
    else -> "$b B"
}

@Composable
fun Pill(text: String, fg: Color, bg: Color) {
    Surface(color = bg, shape = RoundedCornerShape(50)) {
        Text(
            text,
            color = fg,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

@Composable
fun StatusDot(text: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(color, CircleShape))
        Text(
            text,
            color = color,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 5.dp)
        )
    }
}

@Composable
fun SectionCard(title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        color = Ui.Card,
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth(),
        shadowElevation = if (Ui.dark) 0.dp else 1.dp,
        border = if (Ui.dark) androidx.compose.foundation.BorderStroke(1.dp, Ui.Line) else null
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (title != null) Text(title, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = Ui.Text)
            content()
        }
    }
}

@Composable
fun KeyValue(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = Ui.Muted, fontSize = 14.sp)
        Text(value.ifBlank { "-" }, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
    }
}

/** A read-only field that opens a list of choices. */
@Composable
fun <T> PickerField(
    label: String,
    value: String,
    options: List<T>,
    optionLabel: (T) -> String,
    onPick: (T) -> Unit
) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedTextField(
            value = value,
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            trailingIcon = { Icon(Icons.Filled.ArrowDropDown, contentDescription = null) },
            modifier = Modifier.fillMaxWidth()
        )
        Box(Modifier.matchParentSize().clickable { open = true })
    }
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(label) },
            text = {
                Column {
                    options.forEachIndexed { index, option ->
                        if (index > 0) HorizontalDivider()
                        Text(
                            optionLabel(option),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onPick(option); open = false }
                                .padding(vertical = 14.dp)
                        )
                    }
                    if (options.isEmpty()) Text("Nothing to choose from yet.", color = Ui.Muted)
                }
            },
            confirmButton = { TextButton(onClick = { open = false }) { Text("Cancel") } }
        )
    }
}

/** A small dialog with one tappable line per option. */
@Composable
fun <T> ChoiceDialog(
    title: String,
    options: List<T>,
    optionLabel: (T) -> String,
    onPick: (T) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                options.forEachIndexed { index, option ->
                    if (index > 0) HorizontalDivider()
                    Text(
                        optionLabel(option),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onPick(option); onDismiss() }
                            .padding(vertical = 14.dp)
                    )
                }
                if (options.isEmpty()) Text("Nothing to choose from yet.", color = Ui.Muted)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/** Two lines (download in blue, upload in orange) drawn from the last samples. */
@Composable
fun Sparkline(down: List<Long>, up: List<Long>, modifier: Modifier = Modifier) {
    val top = maxOf(down.maxOrNull() ?: 0L, up.maxOrNull() ?: 0L, 1_000_000L).toFloat()
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        drawLine(Ui.Line, Offset(0f, h - 1f), Offset(w, h - 1f), strokeWidth = 2f)
        fun draw(values: List<Long>, color: Color) {
            if (values.size < 2) return
            val path = Path()
            values.forEachIndexed { i, v ->
                val x = w * i / (values.size - 1)
                val y = h - 4f - (h - 8f) * (v / top)
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, color, style = Stroke(width = 4f, cap = StrokeCap.Round))
        }
        draw(down, Ui.Primary)
        draw(up, Ui.Orange)
    }
}

fun ago(timeMs: Long, now: Long = System.currentTimeMillis()): String {
    val sec = ((now - timeMs) / 1000).coerceAtLeast(0)
    return when {
        sec < 60 -> tr("just now")
        sec < 3600 -> tr("%s min ago", sec / 60)
        sec < 86400 -> tr("%s h ago", sec / 3600)
        else -> tr("%s d ago", sec / 86400)
    }
}

fun sectorTitle(num: Int, name: String): String =
    tr("Sector %s", num) + if (name.isNotBlank() && name != "-") " · $name" else ""

val LocalLang = compositionLocalOf { Lang.EN }

/** Translating replacement for material3 Text: literal English texts are looked up in the Arabic map. */
@Composable
fun Text(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: androidx.compose.ui.unit.TextUnit = androidx.compose.ui.unit.TextUnit.Unspecified,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    textAlign: TextAlign? = null,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip
) {
    androidx.compose.material3.Text(
        text = translate(LocalLang.current, text),
        modifier = modifier,
        color = color,
        fontSize = fontSize,
        fontWeight = fontWeight,
        fontFamily = fontFamily,
        textAlign = textAlign,
        maxLines = maxLines,
        overflow = overflow
    )
}


/** A square action: the icon says what it does, a short caption sits under it. */
@Composable
fun IconAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    busy: Boolean = false,
    tint: Color = Ui.Primary,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(16.dp)
    val iconBg = tint.copy(alpha = if (Ui.dark) 0.15f else 0.10f)
    Column(
        modifier
            .clip(shape)
            .background(Ui.Card)
            .border(if (Ui.dark) 1.dp else 0.dp, Ui.Line, shape)
            .clickable(enabled = enabled && !busy, onClick = onClick)
            .padding(vertical = 14.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        val c = if (enabled) tint else Ui.Muted.copy(alpha = 0.5f)
        Box(
            Modifier.size(42.dp).background(if (enabled) iconBg else Ui.Track, RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center
        ) {
            if (busy) androidx.compose.material3.CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = c)
            else androidx.compose.material3.Icon(icon, contentDescription = tr(label), tint = c, modifier = Modifier.size(22.dp))
        }
        Text(label, fontSize = 11.sp, maxLines = 1, color = if (enabled) Ui.Text else Ui.Muted.copy(alpha = 0.6f))
    }
}


/** Turns Arabic-Indic and Persian digits (and their separators) into the digits the router and the phone number code expect. */
fun normalizeDigits(s: String): String = buildString(s.length) {
    for (c in s) append(
        when (c) {
            in '\u0660'..'\u0669' -> '0' + (c - '\u0660')
            in '\u06F0'..'\u06F9' -> '0' + (c - '\u06F0')
            '\u066B' -> '.'
            '\u066C', '\u060C' -> ','
            else -> c
        }
    )
}

/** Text direction for numbers, addresses and codes: always left to right, even in the Arabic layout. */
@androidx.compose.runtime.Composable
fun numberStyle(): androidx.compose.ui.text.TextStyle =
    androidx.compose.material3.LocalTextStyle.current.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Ltr)

/** Fields that hold digits, addresses or codes get the fix; plain text fields are left alone. */
fun isNumeric(k: androidx.compose.ui.text.input.KeyboardType): Boolean = k != androidx.compose.ui.text.input.KeyboardType.Text
