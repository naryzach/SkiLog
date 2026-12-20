package com.naryzach.skilog.ui.map

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.naryzach.skilog.core.Activity
import com.naryzach.skilog.core.Geo
import com.naryzach.skilog.core.Mountain
import com.naryzach.skilog.core.TerrainBounds
import com.naryzach.skilog.core.TerrainStyle
import com.naryzach.skilog.core.Units
import com.naryzach.skilog.tracking.NotificationText
import com.naryzach.skilog.tracking.TrackStatus
import com.naryzach.skilog.ui.components.MapLine
import com.naryzach.skilog.ui.components.PhotoViewerDialog
import com.naryzach.skilog.ui.components.Pill
import com.naryzach.skilog.ui.components.TrackMap
import com.naryzach.skilog.ui.components.container
import com.naryzach.skilog.ui.components.rememberPhotoCapture
import com.naryzach.skilog.ui.components.rememberPhotoPins
import com.naryzach.skilog.ui.mountains.MountainPickerDialog
import com.naryzach.skilog.ui.theme.extra
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Full-screen interactive resort trail & terrain map for on-mountain navigation.
 * Shows OpenSnowMap pistes, lifts, contour relief, and live GPS location / tracks.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MapScreen(
    initialMountainKey: String? = null,
    onBack: () -> Unit,
) {
    val c = container()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val live by c.tracking.state.collectAsStateWithLifecycle()
    val library by c.library.collectAsStateWithLifecycle()
    val settings = library?.settings

    var mountain by remember { mutableStateOf<Mountain?>(null) }
    var bounds by remember { mutableStateOf<TerrainBounds?>(null) }
    var terrainStyle by remember { mutableStateOf(TerrainStyle.TRAILS) }
    var lines by remember { mutableStateOf<List<MapLine>>(emptyList()) }
    var isCached by remember { mutableStateOf(false) }
    var caching by remember { mutableStateOf(false) }
    var showPicker by remember { mutableStateOf(false) }
    var userPickedMountain by remember { mutableStateOf(false) }
    var recenterTrigger by remember { mutableLongStateOf(0L) }
    var viewingPhoto by remember { mutableStateOf<Long?>(null) }
    val snackbar = remember { SnackbarHostState() }

    // pictures taken today, pinned where they were taken
    val photos by remember(live.sessionId) { live.sessionId?.let { c.sessions.observePhotos(it) } ?: flowOf(emptyList()) }.collectAsStateWithLifecycle(emptyList())
    val photoPins = rememberPhotoPins(photos)
    val takePhoto = rememberPhotoCapture(live.sessionId) { msg -> scope.launch { snackbar.showSnackbar(msg) } }

    // Resolve current GPS location
    val fallbackLoc = remember { lastKnown(context) }
    val currentLat = if (!live.latitude.isNaN()) live.latitude else fallbackLoc?.first
    val currentLon = if (!live.longitude.isNaN()) live.longitude else fallbackLoc?.second
    val currentLoc = if (currentLat != null && currentLon != null) currentLat to currentLon else null
    val currentBearing = if (!live.bearing.isNaN()) live.bearing else null

    // Mountain resolution (avoid re-running on every GPS tick or overriding a manual pick)
    LaunchedEffect(initialMountainKey, live.mountainKey, live.latitude.isNaN(), userPickedMountain) {
        if (userPickedMountain) return@LaunchedEffect
        val cat = c.mountains.catalog()
        val targetKey = initialMountainKey?.ifBlank { null }
            ?: live.mountainKey.ifBlank { null }

        val found = when {
            targetKey != null -> cat.all.firstOrNull { it.key == targetKey } ?: c.mountains.byKey(targetKey)
            !live.latitude.isNaN() && !live.longitude.isNaN() -> cat.nearest(live.latitude, live.longitude)
            currentLat != null && currentLon != null -> cat.nearest(currentLat, currentLon) ?: cat.closest(currentLat, currentLon, 1, 35_000.0).firstOrNull()?.first
            else -> mountain
                ?: library?.sessions?.firstOrNull { it.mountainKey.isNotBlank() }?.mountainKey?.let { c.mountains.byKey(it) }
                ?: cat.all.firstOrNull()
        }
        if (found != null && found.key != mountain?.key) {
            mountain = found
            val dLat = found.radiusM / Geo.METERS_PER_DEGREE_LAT
            val dLon = found.radiusM / Geo.metersPerDegreeLon(found.lat).coerceAtLeast(1000.0)
            bounds = c.terrain.overviewBounds(found.lat - dLat, found.lat + dLat, found.lon - dLon, found.lon + dLon)
            isCached = c.terrain.isMountainFullyCached(found.key)
        }
    }

    // Load active session GPS track
    LaunchedEffect(live.sessionId, live.fixCount) {
        val sid = live.sessionId ?: return@LaunchedEffect
        if (!live.isActive && live.status != TrackStatus.INTERRUPTED) return@LaunchedEffect
        val track = withContext(Dispatchers.IO) { c.sessions.loadAnyTrack(sid) }
        if (track != null && track.size >= 2) {
            val stride = maxOf(1, track.size / 600)
            val idx = (0 until track.size step stride).toMutableList()
            if (idx.last() != track.size - 1) idx.add(track.size - 1)
            val lats = DoubleArray(idx.size) { track.lat[idx[it]] }
            val lons = DoubleArray(idx.size) { track.lon[idx[it]] }
            lines = listOf(
                MapLine(
                    lat = lats,
                    lon = lons,
                    color = Color(0xFF2F7DE1),
                    widthDp = 3.5f,
                )
            )
        }
    }

    fun saveOffline() {
        val m = mountain ?: return
        scope.launch(Dispatchers.Default) {
            caching = true
            try {
                c.terrain.prefetchMountain(m)
            } finally {
                // only true when every tile made it: with the signal lost half way the button stays, and a second try carries on
                isCached = c.terrain.isMountainFullyCached(m.key)
                caching = false
            }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        modifier = Modifier.clickable { showPicker = true },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = mountain?.name ?: "Resort Map",
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                        Icon(Icons.Filled.ArrowDropDown, "Choose mountain")
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (mountain != null) {
                        if (isCached) {
                            Icon(
                                Icons.Filled.CheckCircle,
                                contentDescription = "Saved offline",
                                tint = MaterialTheme.extra.good,
                                modifier = Modifier.padding(end = 12.dp),
                            )
                        } else {
                            IconButton(onClick = { saveOffline() }, enabled = !caching) {
                                Icon(
                                    Icons.Filled.Download,
                                    contentDescription = if (caching) "Saving…" else "Save offline",
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                },
            )
        },
    ) { padding ->
        Box(
            Modifier
                .padding(padding)
                .fillMaxSize()
        ) {
            // Full-screen map
            TrackMap(
                lines = lines,
                modifier = Modifier.fillMaxSize(),
                height = Dp.Unspecified,
                photoPins = photoPins,
                onPhotoClick = { viewingPhoto = it },
                currentLocation = currentLoc,
                currentBearing = currentBearing,
                terrainRepo = c.terrain,
                terrainBounds = bounds,
                terrainStyle = terrainStyle,
                onStyleChange = { terrainStyle = it },
                recenterTrigger = recenterTrigger,
            )

            // Recenter Floating Action Button (bottom right above HUD)
            if (currentLoc != null) {
                FloatingActionButton(
                    onClick = { recenterTrigger = System.currentTimeMillis() },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 16.dp, bottom = if (live.isActive) 100.dp else 32.dp),
                    shape = CircleShape,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.primary,
                ) {
                    Icon(Icons.Filled.MyLocation, contentDescription = "Recenter on me")
                }
            }

            // Take a picture and pin it where you are
            if (live.isActive && live.sessionId != null && live.status != TrackStatus.WAITING_FOR_GPS) {
                FloatingActionButton(
                    onClick = takePhoto,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 16.dp, bottom = if (currentLoc != null) 172.dp else 100.dp),
                    shape = CircleShape,
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ) {
                    Icon(Icons.Filled.PhotoCamera, contentDescription = "Take a photo")
                }
            }

            // Bottom HUD when recording
            if (live.isActive) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                        .navigationBarsPadding(),
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                    tonalElevation = 6.dp,
                    shadowElevation = 8.dp,
                ) {
                    val u = settings?.units ?: com.naryzach.skilog.core.UnitSystem.METRIC
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        val actLabel = NotificationText.activityLabel(live.activity, live.sport)
                        val actColor = when (live.activity) {
                            Activity.SKIING -> MaterialTheme.extra.run
                            Activity.LIFT -> MaterialTheme.extra.lift
                            Activity.CLIMBING -> MaterialTheme.extra.climb
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        Pill(actLabel, actColor)

                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                Units.num(Units.speedValue(if (live.status == TrackStatus.PAUSED) 0.0 else live.speedMps, u), 0),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(Units.speedLabel(u), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }

                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                Units.height(live.stats.verticalM, u),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text("Vertical", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }

                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                "${live.stats.runCount}",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.extra.run,
                            )
                            Text("Runs", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }

    val viewing = viewingPhoto?.let { id -> photos.firstOrNull { it.id == id } }
    if (viewing != null) PhotoViewerDialog(
        photo = viewing, u = settings?.units ?: com.naryzach.skilog.core.UnitSystem.METRIC,
        onUpdateCaption = { text -> c.appScope.launch { c.sessions.updatePhotoCaption(viewing.id, text) } },
        onRemove = { c.appScope.launch { c.sessions.deletePhoto(viewing.id) } },
        onDismiss = { viewingPhoto = null },
    )

    if (showPicker) {
        MountainPickerDialog(
            nearLat = currentLoc?.first,
            nearLon = currentLoc?.second,
            allowNone = false,
            onPick = { picked ->
                if (picked != null) {
                    userPickedMountain = true
                    mountain = picked
                    val dLat = picked.radiusM / Geo.METERS_PER_DEGREE_LAT
                    val dLon = picked.radiusM / Geo.metersPerDegreeLon(picked.lat).coerceAtLeast(1000.0)
                    bounds = c.terrain.overviewBounds(picked.lat - dLat, picked.lat + dLat, picked.lon - dLon, picked.lon + dLon)
                    isCached = c.terrain.isMountainFullyCached(picked.key)
                }
                showPicker = false
            },
            onDismiss = { showPicker = false },
        )
    }
}

@SuppressLint("MissingPermission")
private fun lastKnown(context: Context): Pair<Double, Double>? {
    val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    if (!fine && !coarse) return null
    val lm = context.getSystemService(LocationManager::class.java) ?: return null
    return try {
        listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
            .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }?.let { it.latitude to it.longitude }
    } catch (_: SecurityException) { null }
}
