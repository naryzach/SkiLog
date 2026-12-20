package com.naryzach.skilog.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import com.naryzach.skilog.AppContainer
import com.naryzach.skilog.SkiLogApp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Creates a ViewModel wired to the app's hand-rolled dependency container. */
@Composable
inline fun <reified VM : ViewModel> appViewModel(key: String? = null, crossinline create: (AppContainer) -> VM): VM {
    val container = (LocalContext.current.applicationContext as SkiLogApp).container
    return viewModel(
        key = key,
        factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = create(container) as T
        },
    )
}

@Composable
fun container(): AppContainer = (LocalContext.current.applicationContext as SkiLogApp).container

/** The one card style of the app: a softly tinted surface, no outline. */
@Composable
fun AppCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    shape: Shape = RoundedCornerShape(18.dp),
    color: Color = MaterialTheme.colorScheme.surfaceContainer,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = CardDefaults.cardColors(containerColor = color)
    if (onClick != null) Card(onClick = onClick, modifier = modifier, shape = shape, colors = colors, content = content)
    else Card(modifier = modifier, shape = shape, colors = colors, content = content)
}

object Fmt {
    private val zone get() = ZoneId.systemDefault()
    private val dateFmt get() = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
    private val timeFmt get() = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
    private val fullDateFmt get() = DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL)
    private val dayShort = DateTimeFormatter.ofPattern("MMM d")
    private val monthDay = DateTimeFormatter.ofPattern("MMM")
    private val weekdayYearFmt = DateTimeFormatter.ofPattern("EEE, MMM d, yyyy")

    fun date(millis: Long): String = dateFmt.format(Instant.ofEpochMilli(millis).atZone(zone))
    fun time(millis: Long, zoneId: ZoneId = zone): String = timeFmt.format(Instant.ofEpochMilli(millis).atZone(zoneId))
    fun fullDate(date: LocalDate): String = fullDateFmt.format(date)
    fun shortDay(date: LocalDate): String = dayShort.format(date)
    fun month(date: LocalDate): String = monthDay.format(date).uppercase()
    fun weekdayYear(date: LocalDate): String = weekdayYearFmt.format(date)
    fun dateTime(millis: Long): String = "${date(millis)} ${time(millis)}"

    /** "Today", "Yesterday", or "Thu, Oct 8, 2026". */
    fun relativeDay(date: LocalDate): String {
        val today = LocalDate.now(zone)
        return when (date) {
            today -> "Today"
            today.minusDays(1) -> "Yesterday"
            else -> weekdayYear(date)
        }
    }

    fun count(n: Int, noun: String): String = "$n $noun${if (n == 1) "" else "s"}"
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text, modifier.padding(top = 22.dp, bottom = 8.dp),
        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
    )
}

@Composable
fun StatTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    sub: String? = null,
    onClick: (() -> Unit)? = null,
    accent: Color? = null,
    compact: Boolean = false,
) {
    val content: @Composable ColumnScope.() -> Unit = {
        Column(Modifier.padding(horizontal = if (compact) 10.dp else 14.dp, vertical = if (compact) 8.dp else 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(label, style = if (compact) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, modifier = Modifier.weight(1f))
                if (onClick != null) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(if (compact) 14.dp else 16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            FitText(value, (if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge).copy(fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum", color = accent ?: MaterialTheme.colorScheme.onSurface))
            if (sub != null) Text(sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
    AppCard(modifier, onClick, shape = RoundedCornerShape(if (compact) 14.dp else 16.dp), content = content)
}

/**
 * Tiles in rows of [perRow], all the same width and all the same height: the height of the tallest tile (the one with a second line
 * of text), so a tile never ends shorter than its neighbour. A short last row keeps the same tile size.
 */
@Composable
fun StatGrid(tiles: List<@Composable (Modifier) -> Unit>, modifier: Modifier = Modifier, perRow: Int = 2, spacing: Dp = 10.dp) {
    Layout(content = { tiles.forEach { tile -> tile(Modifier) } }, modifier = modifier.fillMaxWidth()) { measurables, constraints ->
        val gap = spacing.roundToPx()
        val columns = perRow.coerceAtLeast(1)
        val cellWidth = ((constraints.maxWidth - gap * (columns - 1)) / columns).coerceAtLeast(0)
        // the tallest tile at this width sets the height of every tile
        val cellHeight = measurables.maxOfOrNull { it.minIntrinsicHeight(cellWidth) } ?: 0
        val placeables = measurables.map { it.measure(Constraints.fixed(cellWidth, cellHeight)) }
        val rows = (placeables.size + columns - 1) / columns
        val height = if (rows == 0) 0 else rows * cellHeight + (rows - 1) * gap
        layout(constraints.maxWidth, height) {
            placeables.forEachIndexed { i, placeable ->
                placeable.placeRelative((i % columns) * (cellWidth + gap), (i / columns) * (cellHeight + gap))
            }
        }
    }
}

/** One line of text that shrinks until it fits its width, so a long value is never cut off. */
@Composable
fun FitText(text: String, style: TextStyle, modifier: Modifier = Modifier, minSize: TextUnit = 11.sp) {
    var size by remember(text, style.fontSize) { mutableStateOf(style.fontSize) }
    Text(
        text, modifier, style = style.copy(fontSize = size), maxLines = 1, softWrap = false,
        onTextLayout = { if (it.didOverflowWidth && size > minSize) size = (size.value * 0.92f).sp },
    )
}

@Composable
fun EmptyState(icon: ImageVector, title: String, body: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Column(
        modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(icon, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.outline)
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        if (action != null) { Spacer(Modifier.size(4.dp)); action() }
    }
}

@Composable
fun ConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    destructive: Boolean = false,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            TextButton(onClick = { onConfirm(); onDismiss() }) {
                Text(confirmLabel, color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun TextInputDialog(
    title: String,
    initial: String,
    label: String,
    confirmLabel: String = "Save",
    singleLine: Boolean = true,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(text, { text = it }, label = { Text(label) }, singleLine = singleLine, modifier = Modifier.fillMaxWidth()) },
        confirmButton = { TextButton(onClick = { onConfirm(text.trim()); onDismiss() }, enabled = text.isNotBlank() || !singleLine) { Text(confirmLabel) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun SwitchRow(label: String, checked: Boolean, summary: String? = null, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(label)
            if (summary != null) Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked, onChange)
    }
}

@Composable
fun OptionRow(selected: Boolean, label: String, summary: String? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick)
        Column(Modifier.padding(vertical = 6.dp)) {
            Text(label)
            if (summary != null) Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** A tappable settings line: title, current value / summary underneath, optional trailing content. */
@Composable
fun SettingRow(title: String, summary: String? = null, onClick: (() -> Unit)? = null, trailing: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title)
            if (summary != null) Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        trailing?.invoke()
    }
}

@Composable
fun Pill(text: String, color: Color, modifier: Modifier = Modifier) {
    Box(modifier.clip(CircleShape).background(color.copy(alpha = 0.16f)).padding(horizontal = 10.dp, vertical = 4.dp)) {
        Text(text, style = MaterialTheme.typography.labelMedium, color = color, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun RatingStars(rating: Int, modifier: Modifier = Modifier, size: Dp = 20.dp, onChange: ((Int) -> Unit)? = null) {
    Row(modifier) {
        for (i in 1..5) {
            val on = i <= rating
            Icon(
                if (on) Icons.Filled.Star else Icons.Outlined.StarBorder, if (onChange != null) "$i stars" else null,
                Modifier.size(size).then(if (onChange != null) Modifier.clickable { onChange(if (rating == i) 0 else i) } else Modifier),
                tint = if (on) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.outline,
            )
        }
    }
}

@Composable
fun CenteredProgress() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        androidx.compose.material3.CircularProgressIndicator()
    }
}
