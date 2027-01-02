package id.arunika.citra.ui

import android.content.res.Configuration
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import id.arunika.citra.core.SECOND
import id.arunika.citra.core.count
import id.arunika.citra.core.frameTicks
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Waktu yang tepat, dalam zona waktu HP. */
fun moment(time: Long): String =
    DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.US).withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(time))

fun ago(time: Long, now: Long = System.currentTimeMillis()): String = ((now - time) / 60_000).let { m ->
    when {
        m < 1 -> "Edited just now"
        m < 60 -> "Edited ${count(m.toInt(), "minute")} ago"
        m < 60 * 24 -> "Edited ${count((m / 60).toInt(), "hour")} ago"
        else -> "Edited ${count((m / 60 / 24).toInt(), "day")} ago"
    }
}

/** Menit:detik.frame, misalnya 00:03.12 */
fun timecode(t: Long, fps: Int): String {
    val total = t / SECOND
    return String.format(Locale.ROOT, "%02d:%02d.%02d", total / 60, total % 60, t % SECOND / frameTicks(fps))
}

fun clock(t: Long): String = (t / SECOND).let { String.format(Locale.ROOT, "%02d:%02d", it / 60, it % 60) }

fun shortSeconds(t: Long): String = String.format(Locale.US, "%.1f", t.toDouble() / SECOND).removeSuffix(".0") + " s"

fun megabytes(bytes: Long): String = String.format(Locale.US, if (bytes < 10_000_000) "%.1f MB" else "%.0f MB", bytes / 1e6)

@Composable
fun IconAction(icon: ImageVector, label: String, modifier: Modifier = Modifier, enabled: Boolean = true, tint: Color = Citra.Bright, onClick: () -> Unit) {
    IconButton(onClick, modifier.size(44.dp), enabled) {
        Icon(icon, label, Modifier.size(24.dp), tint = if (enabled) tint else Citra.Control)
    }
}

/** Alat di bilah bawah: ikon dan nama selalu tampil bersama. */
@Composable
fun Tool(icon: ImageVector, label: String, tint: Color = Citra.Bright, onClick: () -> Unit) {
    Column(
        Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onClick)
            .defaultMinSize(minWidth = 62.dp).padding(horizontal = 6.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(icon, null, Modifier.size(24.dp), tint = tint)
        Text(label, style = MaterialTheme.typography.labelMedium, color = tint, maxLines = 1)
    }
}

/** Ujung baris memudar selama masih ada isi yang bisa digeser ke sana. */
private fun Modifier.sideways(scroll: ScrollState) = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
    drawContent()
    val w = 36.dp.toPx()
    fun fade(x: Float, colors: List<Color>) = drawRect(Brush.horizontalGradient(colors, x, x + w), Offset(x, 0f), Size(w, size.height), blendMode = BlendMode.DstIn)
    if (scroll.canScrollForward) fade(size.width - w, listOf(Color.Black, Color.Transparent))
    if (scroll.canScrollBackward) fade(0f, listOf(Color.Transparent, Color.Black))
}.horizontalScroll(scroll)

@Composable
fun ToolRow(content: @Composable RowScope.() -> Unit) = Row(
    Modifier.fillMaxWidth().sideways(rememberScrollState()).padding(horizontal = 6.dp),
    verticalAlignment = Alignment.CenterVertically, content = content,
)

/** Satu dari beberapa pilihan, atau sakelar. Yang aktif terisi putih. Untuk pindah halaman pakai [PageTab], untuk tindakan pakai [Act]. */
@Composable
fun Choice(label: String, selected: Boolean, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true, look: SpanStyle = SpanStyle(), onClick: () -> Unit) {
    val content = if (selected) Citra.OnColor else if (enabled) Citra.Bright else Citra.Dim.copy(alpha = 0.5f)
    Row(
        modifier.clip(RoundedCornerShape(6.dp)).background(if (selected) Citra.Bright else Citra.Control)
            .clickable(enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .semantics { this.selected = selected }
            .defaultMinSize(minHeight = 38.dp).padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(18.dp), tint = content)
        Text(label, style = MaterialTheme.typography.labelLarge.merge(look), color = content, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Tindakan yang langsung jalan saat diketuk: garis tepi tanpa isi, jadi tidak terlihat seperti pilihan yang belum aktif. */
@Composable
fun Act(label: String, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val content = if (enabled) Citra.Bright else Citra.Dim.copy(alpha = 0.5f)
    Row(
        modifier.clip(RoundedCornerShape(19.dp)).border(1.dp, if (enabled) Citra.Dim else Citra.Control, RoundedCornerShape(19.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .defaultMinSize(minHeight = 38.dp).padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(18.dp), tint = content)
        Text(label, style = MaterialTheme.typography.labelLarge, color = content, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Halaman di dalam panel: tulisan dengan garis bawah, tanpa kotak. */
@Composable
fun PageTab(label: String, selected: Boolean, icon: ImageVector? = null, onClick: () -> Unit) {
    val content = if (selected) Citra.Bright else Citra.Dim
    Row(
        Modifier.clickable(role = Role.Tab, onClick = onClick).semantics { this.selected = selected }
            .drawBehind { if (selected) 3.dp.toPx().let { h -> drawRoundRect(Citra.Sun, Offset(8.dp.toPx(), size.height - h), Size(size.width - 16.dp.toPx(), h), CornerRadius(h / 2)) } }
            .defaultMinSize(minHeight = 38.dp).padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(14.dp), tint = content)
        Text(label, style = MaterialTheme.typography.labelLarge, color = content, maxLines = 1)
    }
}

@Composable
fun ChoiceRow(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) = Row(
    modifier.fillMaxWidth().sideways(rememberScrollState()).padding(horizontal = 16.dp),
    horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically, content = content,
)

/**
 * Satu angka yang bisa digeser atau diketik. [onDone] dipanggil saat jari lepas,
 * supaya satu geseran menjadi satu langkah undo.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NumberRow(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    unit: String = "",
    decimals: Int = 0,
    typeRange: ClosedFloatingPointRange<Float> = range,
    trailing: (@Composable () -> Unit)? = null,
    onChange: (Float) -> Unit,
    onDone: () -> Unit,
    enabled: Boolean = true,
) {
    var typing by rememberSaveable { mutableStateOf(false) }
    // Slider yang hilang saat masih ditahan tidak mengirim tanda selesai, jadi gesturnya ditutup di sini.
    var held by remember { mutableStateOf(false) }
    val done by rememberUpdatedState(onDone)
    DisposableEffect(Unit) { onDispose { if (held) done() } }
    fun format(v: Float) = String.format(Locale.US, "%.${decimals}f", v)
    val shown = format(value).let { if (it.trimStart('-').all { c -> c in "0." }) it.trimStart('-') else it }
    val slider = remember(range) { SliderState(value.coerceIn(range), trackRange = range) }
    slider.value = value.coerceIn(range)
    Row(Modifier.fillMaxWidth().height(44.dp).padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(84.dp), style = MaterialTheme.typography.labelLarge, color = Citra.Bright, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Slider(
            slider, { held = true; onChange(it) }, Modifier.weight(1f).semantics { contentDescription = label }, enabled, onValueChangeFinished = { held = false; onDone() },
            thumb = { Box(Modifier.size(20.dp).background(if (enabled) Citra.Bright else Citra.Dim, CircleShape)) },
            track = { state ->
                val colors = SliderDefaults.colors(activeTrackColor = Citra.Sun, inactiveTrackColor = Citra.Control)
                // Rentang yang punya nilai minus diisi dari nol di tengah, jadi terlihat ke arah mana nilainya bergeser.
                val zero = Modifier.drawBehind { val w = 2.dp.toPx(); val h = 15.dp.toPx(); drawRect(Citra.Dim, Offset((size.width - w) / 2, (size.height - h) / 2), Size(w, h)) }
                if (range.start < 0) SliderDefaults.CenteredTrack(state, zero.height(5.dp), enabled, colors, drawStopIndicator = null, thumbTrackGapSize = 0.dp)
                else SliderDefaults.Track(state, Modifier.height(5.dp), enabled, colors, drawStopIndicator = null, thumbTrackGapSize = 0.dp)
            },
        )
        Text(
            "$shown$unit",
            Modifier.padding(start = 8.dp).widthIn(min = 58.dp).clip(RoundedCornerShape(6.dp))
                .clickable(enabled, onClickLabel = "Enter $label") { typing = true }.padding(horizontal = 6.dp, vertical = 9.dp),
            style = MaterialTheme.typography.bodyMedium, color = if (enabled) Citra.Bright else Citra.Dim, textAlign = TextAlign.End, maxLines = 1,
        )
        trailing?.invoke()
    }
    if (typing) AskDialog(
        "Enter $label", shown, "Apply", KeyboardType.Decimal,
        hint = "${format(typeRange.start)} to ${format(typeRange.endInclusive)}$unit",
        valid = { it.replace(',', '.').toFloatOrNull()?.let { v -> v in typeRange } == true },
        onDismiss = { typing = false },
    ) { onChange(it.replace(',', '.').toFloat()); onDone(); typing = false }
}

@Composable
fun AskDialog(
    title: String, initial: String, action: String, keyboard: KeyboardType = KeyboardType.Text, hint: String? = null,
    singleLine: Boolean = true, valid: (String) -> Boolean = { it.isNotBlank() }, onDismiss: () -> Unit, onDone: (String) -> Unit,
) {
    var value by rememberSaveable { mutableStateOf(initial) }
    val options = KeyboardOptions(keyboardType = keyboard, imeAction = if (singleLine) ImeAction.Done else ImeAction.Default)
    val actions = KeyboardActions(onDone = { if (valid(value)) onDone(value) })
    // Saat HP rebah, keyboard hanya menyisakan sedikit tempat. Semuanya dijadikan satu baris supaya kolomnya tetap terlihat.
    if (LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE) return Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.padding(horizontal = 24.dp).fillMaxWidth(), RoundedCornerShape(12.dp), Citra.Raised) {
            Row(Modifier.padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value, { value = it }, Modifier.weight(1f), label = { Text(if (hint == null) title else "$title, $hint") }, singleLine = singleLine,
                    maxLines = if (singleLine) 1 else 2, keyboardOptions = options, keyboardActions = actions,
                )
                TextButton(onDismiss) { Text("Cancel") }
                TextButton({ onDone(value) }, enabled = valid(value)) { Text(action) }
            }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = Citra.Raised,
        // Lebar bawaan sistem membuat kolom ketik di dalam dialog diukur ulang terus-menerus (terlihat di Robolectric).
        modifier = Modifier.padding(horizontal = 24.dp), properties = DialogProperties(usePlatformDefaultWidth = false),
        title = { Text(title, style = MaterialTheme.typography.titleLarge) },
        text = {
            OutlinedTextField(
                value, { value = it }, Modifier.fillMaxWidth(), singleLine = singleLine, supportingText = hint?.let { { Text(it) } },
                keyboardOptions = options, keyboardActions = actions,
            )
        },
        confirmButton = { TextButton({ onDone(value) }, enabled = valid(value)) { Text(action) } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

val SWATCHES = listOf(
    0xFFFFFFFF, 0xFF1C1C1C, 0xFFF7D070, 0xFFF2AE72, 0xFFEB6F6F, 0xFFE58AC0, 0xFF9C86E0, 0xFF5B8DEF, 0xFF57C4C4, 0xFF6CBF6A, 0xFF8A8A8A,
)

@Composable
fun Swatches(selected: Long?, allowNone: Boolean = false, onPick: (Long?) -> Unit) = ChoiceRow {
    if (allowNone) Choice("None", selected == null) { onPick(null) }
    for (c in SWATCHES) Box(
        Modifier.size(38.dp).clip(CircleShape).clickable(role = Role.RadioButton) { onPick(c) }
            .semantics { contentDescription = "Color ${String.format("#%06X", c and 0xFFFFFF)}"; this.selected = c == selected }
            .border(2.dp, if (c == selected) Citra.Bright else Color.Transparent, CircleShape).padding(5.dp)
            .background(Color(c), CircleShape).border(1.dp, Citra.Dim.copy(alpha = 0.5f), CircleShape),
    )
}

@Composable
fun Note(text: String, color: Color = Citra.Dim) =
    Text(text, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), style = MaterialTheme.typography.bodyMedium, color = color)

@Composable
fun Gap(h: Int) = Spacer(Modifier.height(h.dp))
