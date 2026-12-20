package com.naryzach.skilog.ui.components

import android.content.ActivityNotFoundException
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.naryzach.skilog.core.UnitSystem
import com.naryzach.skilog.core.Units
import com.naryzach.skilog.data.db.PhotoEntity
import com.naryzach.skilog.data.media.PhotoPinner
import com.naryzach.skilog.data.media.PhotoStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZoneId

/**
 * Returns a function that opens the phone's camera app. The picture goes straight into the phone's own picture library
 * (`Pictures/SkiLog`, so the Photos app has it too) and is then pinned to the map of day [sessionId], at the place where the shutter
 * was pressed. [onMessage] says how that went. Nothing happens when [sessionId] is null (no day is being recorded).
 */
@Composable
fun rememberPhotoCapture(sessionId: String?, onMessage: (String) -> Unit): () -> Unit {
    val context = LocalContext.current
    val c = container()
    // kept across the camera app taking over the screen, even if Android closes this app meanwhile
    var pendingUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var pendingTime by rememberSaveable { mutableLongStateOf(0L) }
    var pendingSession by rememberSaveable { mutableStateOf<String?>(null) }
    val say by rememberUpdatedState(onMessage)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = pendingUri
        val opened = pendingTime
        val day = pendingSession
        pendingUri = null
        pendingSession = null
        if (uri == null || day == null) return@rememberLauncherForActivityResult
        if (!ok || !PhotoStore.hasContent(context, uri)) {
            PhotoStore.discard(context, uri)
            return@rememberLauncherForActivityResult
        }
        val app = context.applicationContext
        // in the app's own scope: the pin is saved even if this screen is left straight away
        c.appScope.launch {
            val text = when (val outcome = c.photos.pin(app, uri, opened, day)) {
                is PhotoPinner.Outcome.Pinned -> "Photo added to the map"
                is PhotoPinner.Outcome.NotPinned -> outcome.reason
            }
            withContext(Dispatchers.Main) { say(text) }
        }
    }
    return start@{
        val day = sessionId ?: return@start
        val uri = PhotoStore.createCameraUri(context)
        if (uri == null) { say("Couldn't get a place for the picture in your Photos library."); return@start }
        pendingUri = uri
        pendingTime = System.currentTimeMillis()
        pendingSession = day
        try {
            launcher.launch(uri)
        } catch (_: ActivityNotFoundException) {
            pendingUri = null
            pendingSession = null
            PhotoStore.discard(context, uri)
            say("There is no camera app on this phone.")
        }
    }
}

/** Loads small thumbnails for [photos] asynchronously and builds [MapPhotoPin]s for [TrackMap]. */
@Composable
fun rememberPhotoPins(photos: List<PhotoEntity>): List<MapPhotoPin> {
    val context = LocalContext.current
    val thumbs = remember { mutableStateMapOf<Long, ImageBitmap?>() }
    LaunchedEffect(photos) {
        for (p in photos) {
            if (!thumbs.containsKey(p.id)) {
                thumbs[p.id] = PhotoStore.loadThumbnail(context, p.uri, 128)
            }
        }
    }
    return remember(photos, thumbs.size) {
        photos.map { p -> MapPhotoPin(id = p.id, lat = p.lat, lon = p.lon, thumbnail = thumbs[p.id]) }
    }
}

/** Horizontal gallery strip of thumbnails for a day or run. */
@Composable
fun PhotoStrip(
    photos: List<PhotoEntity>,
    zone: ZoneId = ZoneId.systemDefault(),
    onClick: (PhotoEntity) -> Unit,
) {
    val context = LocalContext.current
    LazyRow(
        contentPadding = PaddingValues(horizontal = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(photos, key = { it.id }) { p ->
            val thumb by produceState<ImageBitmap?>(null, p.uri) {
                value = PhotoStore.loadThumbnail(context, p.uri, 240)
            }
            Box(
                modifier = Modifier
                    .size(92.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .clickable { onClick(p) },
                contentAlignment = Alignment.Center,
            ) {
                if (thumb != null) {
                    Image(
                        bitmap = thumb!!,
                        contentDescription = p.caption.ifBlank { "Ski photo" },
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(Icons.Filled.PhotoCamera, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.52f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        Fmt.time(p.takenAt, zone),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** Full preview dialog for a pinned photo, with caption editing, "Open in Photos", and unpinning. */
@Composable
fun PhotoViewerDialog(
    photo: PhotoEntity,
    u: UnitSystem,
    zone: ZoneId = ZoneId.systemDefault(),
    onUpdateCaption: ((String) -> Unit)? = null,
    onRemove: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var loaded by remember(photo.uri) { mutableStateOf(false) }
    val bitmap by produceState<ImageBitmap?>(null, photo.uri) {
        value = PhotoStore.loadViewerBitmap(context, photo.uri)
        loaded = true
    }
    var editingCaption by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) {
                        Text(Fmt.time(photo.takenAt, zone), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        val meta = buildString {
                            photo.alt?.let { append("Altitude ${Units.height(it, u)}") }
                            if (isNotEmpty()) append(" · ")
                            append("%.4f, %.4f".format(photo.lat, photo.lon))
                        }
                        Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onDismiss) { Icon(Icons.Filled.Close, "Close") }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(320.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center,
                ) {
                    val bmp = bitmap
                    when {
                        bmp != null -> Image(
                            bitmap = bmp,
                            contentDescription = photo.caption.ifBlank { "Ski photo" },
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize(),
                        )
                        loaded -> Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(20.dp)) {
                            Icon(Icons.Filled.BrokenImage, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.outline)
                            Text(
                                "SkiLog can't open this picture any more. It may have been deleted in your Photos app.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                        else -> Text("Loading photo…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }

                if (photo.caption.isNotBlank()) {
                    Text(
                        photo.caption,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.fillMaxWidth().let { m -> if (onUpdateCaption != null) m.clickable { editingCaption = true } else m },
                    )
                } else if (onUpdateCaption != null) {
                    TextButton({ editingCaption = true }) { Text("Add caption") }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { if (!PhotoStore.openInPhotos(context, photo.uri)) Toast.makeText(context, "No app could open the picture.", Toast.LENGTH_SHORT).show() },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.size(18.dp))
                        Text("Open in Photos", Modifier.padding(start = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (onRemove != null) {
                        OutlinedButton(
                            onClick = { confirmRemove = true },
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Icon(Icons.Filled.DeleteOutline, "Remove pin", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }

    if (editingCaption && onUpdateCaption != null) {
        var draft by remember { mutableStateOf(photo.caption) }
        AlertDialog(
            onDismissRequest = { editingCaption = false },
            title = { Text("Photo caption") },
            text = { OutlinedTextField(draft, { draft = it }, label = { Text("Caption") }, singleLine = false, maxLines = 3, modifier = Modifier.fillMaxWidth()) },
            confirmButton = { TextButton({ onUpdateCaption(draft); editingCaption = false }) { Text("Save") } },
            dismissButton = { TextButton({ editingCaption = false }) { Text("Cancel") } },
        )
    }

    if (confirmRemove && onRemove != null) {
        ConfirmDialog(
            title = "Remove photo pin?",
            message = "This removes the marker from this ski day. The picture itself stays in your Photos app.",
            confirmLabel = "Remove",
            onConfirm = { confirmRemove = false; onRemove(); onDismiss() },
            onDismiss = { confirmRemove = false },
            destructive = true,
        )
    }
}
