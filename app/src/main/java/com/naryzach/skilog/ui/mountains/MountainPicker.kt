package com.naryzach.skilog.ui.mountains

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.naryzach.skilog.core.Mountain
import com.naryzach.skilog.core.MountainCatalog
import com.naryzach.skilog.ui.components.container
import kotlinx.coroutines.launch

/**
 * Pick a mountain by name from the built-in list, from the closest ones to a spot, or add a new one at that spot.
 * [onPick] gets null for "no mountain".
 */
@Composable
fun MountainPickerDialog(nearLat: Double?, nearLon: Double?, allowNone: Boolean = true, onPick: (Mountain?) -> Unit, onDismiss: () -> Unit) {
    val c = container()
    val scope = rememberCoroutineScope()
    var catalog by remember { mutableStateOf<MountainCatalog?>(null) }
    var query by remember { mutableStateOf("") }
    var adding by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { catalog = c.mountains.catalog() }
    val cat = catalog

    if (adding && nearLat != null && nearLon != null) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text("Add a mountain here") },
            text = {
                Column {
                    OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Text(
                        "It's saved at this spot, and any day you ski within 5 km of it will be matched to it automatically.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp),
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = { scope.launch { onPick(c.mountains.addCustom(name, nearLat, nearLon, 5_000.0)) } }) { Text("Add") }
            },
            dismissButton = { TextButton({ adding = false }) { Text("Back") } },
        )
        return
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Choose the mountain") },
        text = {
            Column {
                OutlinedTextField(query, { query = it }, label = { Text("Search by name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                val results: List<Mountain> = when {
                    cat == null -> emptyList()
                    query.isNotBlank() -> cat.search(query)
                    nearLat != null && nearLon != null -> cat.closest(nearLat, nearLon, 6, 80_000.0).map { it.first }
                    else -> emptyList()
                }
                if (query.isBlank() && results.isNotEmpty()) Text("Closest to where you skied", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                LazyColumn(Modifier.heightIn(max = 300.dp)) {
                    items(results, key = { it.key }) { m ->
                        Column(Modifier.fillMaxWidth().clickable { onPick(m) }.padding(vertical = 10.dp)) {
                            Text(m.name, fontWeight = FontWeight.Medium)
                            if (m.subtitle.isNotBlank()) Text(m.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        HorizontalDivider()
                    }
                }
                if (query.isNotBlank() && results.isEmpty() && cat != null) Text("Nothing called that.", Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (nearLat != null && nearLon != null) TextButton({ adding = true }) { Text("Not listed? Add it here") }
            }
        },
        confirmButton = { if (allowNone) TextButton({ onPick(null) }) { Text("No mountain") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}
