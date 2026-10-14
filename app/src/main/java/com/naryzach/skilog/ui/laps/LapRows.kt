package com.naryzach.skilog.ui.laps

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.naryzach.skilog.core.Units
import com.naryzach.skilog.ui.components.AppCard
import com.naryzach.skilog.ui.theme.extra

/**
 * One lap in a list: its place (1 is the best on its course), what it is, its time and how far off the best it was.
 * [rank] is null where there is nothing to rank against.
 */
@Composable
fun LapRow(rank: Int?, title: String, subtitle: String, timeMs: Long, deltaMs: Long?, highlight: Boolean = false, onClick: (() -> Unit)? = null) {
    val best = rank == 1
    AppCard(
        onClick = onClick, shape = RoundedCornerShape(14.dp),
        color = if (highlight) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val tint = if (best) MaterialTheme.extra.good else MaterialTheme.colorScheme.onSurfaceVariant
            Box(Modifier.size(34.dp).clip(CircleShape).background(tint.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
                Text(rank?.toString() ?: "·", color = tint, fontWeight = FontWeight.Bold)
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(Units.lapTime(timeMs) + " s", style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"), fontWeight = FontWeight.Bold)
                if (deltaMs != null) Text(
                    if (deltaMs == 0L) "best" else Units.lapDelta(deltaMs),
                    style = MaterialTheme.typography.labelSmall, color = if (deltaMs == 0L) MaterialTheme.extra.good else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
