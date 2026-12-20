package com.naryzach.skilog.ui.home

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.DownhillSkiing
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.GpsNotFixed
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Snowboarding
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.naryzach.skilog.core.Activity
import com.naryzach.skilog.core.Analytics
import com.naryzach.skilog.core.Mountain
import com.naryzach.skilog.core.Segment
import com.naryzach.skilog.core.SegmentType
import com.naryzach.skilog.core.Track
import com.naryzach.skilog.core.Units
import com.naryzach.skilog.data.Library
import com.naryzach.skilog.data.db.PhotoEntity
import com.naryzach.skilog.data.settings.AppSettings
import com.naryzach.skilog.data.settings.Sport
import com.naryzach.skilog.tracking.LapPhase
import com.naryzach.skilog.tracking.LiveState
import com.naryzach.skilog.tracking.NotificationText
import com.naryzach.skilog.tracking.TrackStatus
import com.naryzach.skilog.tracking.TrackingController
import com.naryzach.skilog.ui.components.AppCard
import com.naryzach.skilog.ui.components.ConfirmDialog
import com.naryzach.skilog.ui.components.FitText
import com.naryzach.skilog.ui.components.Fmt
import com.naryzach.skilog.ui.components.PhotoStrip
import com.naryzach.skilog.ui.components.PhotoViewerDialog
import com.naryzach.skilog.ui.components.Pill
import com.naryzach.skilog.ui.components.SectionTitle
import com.naryzach.skilog.ui.components.SegmentDetailSheet
import com.naryzach.skilog.ui.components.StatGrid
import com.naryzach.skilog.ui.components.StatTile
import com.naryzach.skilog.ui.components.container
import com.naryzach.skilog.ui.components.rememberPhotoCapture
import com.naryzach.skilog.ui.days.DayRow
import com.naryzach.skilog.ui.laps.LapPanel
import com.naryzach.skilog.ui.laps.LapRow
import com.naryzach.skilog.ui.theme.extra
import com.naryzach.skilog.ui.theme.forType
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onOpenDay: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDays: () -> Unit,
    onOpenLap: (Long) -> Unit,
    onOpenMap: (String?) -> Unit,
) {
    val c = container()
    val live by c.tracking.state.collectAsStateWithLifecycle()
    val library by c.library.collectAsStateWithLifecycle()
    val settings = library?.settings ?: AppSettings()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text("SkiLog", fontWeight = FontWeight.Bold) },
                actions = {
                    IconButton(onClick = { onOpenMap(live.mountainKey.ifBlank { null }) }) {
                        Icon(Icons.Filled.Map, "Trail map")
                    }
                    IconButton(onOpenSettings) { Icon(Icons.Filled.Settings, "Settings") }
                },
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when {
                live.status == TrackStatus.INTERRUPTED -> InterruptedView(live, settings)
                live.isActive || live.status == TrackStatus.FINISHING -> LiveView(live, settings, library, onOpenLap, onMessage = { scope.launch { snackbar.showSnackbar(it) } })
                else -> IdleView(library, settings, onOpenDay, onOpenDays)
            }
        }
    }
    // keep the screen awake while recording, if the person asked for that
    val activity = context as? android.app.Activity
    LaunchedEffect(live.isActive, settings.keepScreenOn) {
        val window = activity?.window ?: return@LaunchedEffect
        if (live.isActive && settings.keepScreenOn) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
}

// =================================================================================================
// idle
// =================================================================================================

@Composable
private fun IdleView(library: Library?, settings: AppSettings, onOpenDay: (String) -> Unit, onOpenDays: () -> Unit) {
    val context = LocalContext.current
    val c = container()
    var hasLocation by remember { mutableStateOf(hasFineLocation(context)) }
    var approximateOnly by remember { mutableStateOf(!hasFineLocation(context) && hasCoarseLocation(context)) }
    var nearby by remember { mutableStateOf<Mountain?>(null) }

    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { TrackingController.start(context) }
    fun startWithNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else TrackingController.start(context)
    }
    val locationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        hasLocation = result[Manifest.permission.ACCESS_FINE_LOCATION] == true
        approximateOnly = !hasLocation && result[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (hasLocation) startWithNotifications()
    }

    // "You're at Crystal Mountain" from the phone's last known position, if it is near one
    LaunchedEffect(hasLocation) {
        if (!hasLocation) return@LaunchedEffect
        val last = lastKnown(context) ?: return@LaunchedEffect
        val catalog = c.mountains.catalog()
        nearby = catalog.nearest(last.first, last.second) ?: catalog.closest(last.first, last.second, 1, 25_000.0).firstOrNull()?.first
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
        // ---- start -----------------------------------------------------------------------------------------
        AppCard(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(24.dp)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val here = nearby
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(
                        if (settings.sport == Sport.SNOWBOARD) Icons.Filled.Snowboarding else Icons.Filled.DownhillSkiing,
                        null,
                        Modifier.size(30.dp),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    Text(
                        "Ready to ${if (settings.sport == Sport.SNOWBOARD) "ride" else "ski"}?",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
                Text(
                    if (here != null) "You're near ${here.name}." else "Start when you reach the mountain. Runs, lifts and your mountain are worked out for you.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                )
                Button(
                    onClick = { if (hasLocation) startWithNotifications() else locationLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) },
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp).height(56.dp),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Icon(Icons.Filled.PlayArrow, null); Text("Start tracking", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.titleMedium)
                }
                if (approximateOnly) Text(
                    "Only approximate location is allowed. SkiLog needs precise location to find runs and lifts: allow it in the phone's app settings.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 6.dp),
                )
            }
        }

        if (library == null) return@Column
        val days = library.days
        // ---- season ----------------------------------------------------------------------------------------
        val season = library.currentSeason
        val totals = Analytics.totals(library.daysIn(season))
        SectionTitle("${season.label} season")
        val u = settings.units
        StatGrid(
            listOf(
                { m -> StatTile("Days", "${totals.days}", m) },
                { m -> StatTile("Runs", "${totals.runs}", m) },
                { m -> StatTile("Vertical", Units.height(totals.verticalM, u), m) },
                { m -> StatTile("Distance", Units.distance(totals.distanceM, u), m) },
            ),
        )
        if (settings.goalVerticalM > 0) GoalBar("Vertical goal", totals.verticalM / settings.goalVerticalM, "${Units.height(totals.verticalM, u)} of ${Units.height(settings.goalVerticalM, u)}")
        if (settings.goalDays > 0) GoalBar("Days goal", totals.days.toDouble() / settings.goalDays, "${totals.days} of ${settings.goalDays} days")

        // ---- recent days -------------------------------------------------------------------------------------
        SectionTitle("Recent days")
        if (days.isEmpty()) {
            AppCard {
                Column(Modifier.padding(16.dp)) {
                    Text("No days yet", fontWeight = FontWeight.SemiBold)
                    Text(
                        "Tap Start tracking when you get to the mountain, and put the phone in your pocket. Or bring in a ski day you recorded with another app from Settings > Import & export.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            val sessions = library.sessions.take(3)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                sessions.forEach { DayRow(it, settings, onClick = { onOpenDay(it.id) }) }
            }
            if (library.sessions.size > 3) TextButton(onOpenDays, Modifier.align(Alignment.End)) { Text("All ${library.sessions.size} days") }
        }
        androidx.compose.foundation.layout.Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun GoalBar(title: String, fraction: Double, caption: String) {
    Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
        Row {
            Text(title, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
            Text(caption, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LinearProgressIndicator(
            progress = { fraction.coerceIn(0.0, 1.0).toFloat() },
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp).height(8.dp),
            color = if (fraction >= 1.0) MaterialTheme.extra.good else MaterialTheme.colorScheme.primary,
            strokeCap = androidx.compose.ui.graphics.StrokeCap.Round,
        )
    }
}

private fun hasFineLocation(c: Context) = ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
private fun hasCoarseLocation(c: Context) = ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

@SuppressLint("MissingPermission")
private fun lastKnown(context: Context): Pair<Double, Double>? {
    val lm = context.getSystemService(LocationManager::class.java) ?: return null
    return try {
        listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
            .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }?.let { it.latitude to it.longitude }
    } catch (_: SecurityException) { null }
}

// =================================================================================================
// interrupted
// =================================================================================================

@Composable
private fun InterruptedView(live: LiveState, settings: AppSettings) {
    val context = LocalContext.current
    val u = settings.units
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AppCard(color = MaterialTheme.colorScheme.tertiaryContainer) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Filled.Warning, null, tint = MaterialTheme.colorScheme.onTertiaryContainer)
                    Text("Your last day was interrupted", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onTertiaryContainer)
                }
                Text(
                    "SkiLog was closed while it was recording, but everything up to ${Fmt.time(live.lastFixAt)} was kept: ${NotificationText.runs(live.stats.runCount)}, " +
                        "${Units.distance(live.stats.distanceM, u)} and ${Units.height(live.stats.verticalM, u)} of vertical so far.",
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
                Button({ TrackingController.resumeInterrupted(context) }, Modifier.fillMaxWidth()) { Text("Carry on recording") }
                OutlinedButton({ TrackingController.saveInterrupted(context) }, Modifier.fillMaxWidth()) { Text("Save the day as it is") }
            }
        }
        Text(
            "Tip: to stop Android closing the app while you ski, allow SkiLog to run in the background (Settings > Keep tracking reliable).",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// =================================================================================================
// live
// =================================================================================================

@Composable
private fun LiveView(
    live: LiveState,
    settings: AppSettings,
    library: Library?,
    onOpenLap: (Long) -> Unit,
    onMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val c = container()
    val u = settings.units
    val now by produceState(System.currentTimeMillis()) { while (true) { value = System.currentTimeMillis(); delay(1000) } }
    var confirmStop by remember { mutableStateOf(false) }
    var showRunStats by remember { mutableStateOf(false) }
    var sheetShowLifts by remember { mutableStateOf(false) }
    // the run or lift whose map and details are open, named by what it is and when it began
    var openSegment by remember { mutableStateOf<Pair<SegmentType, Long>?>(null) }
    var viewingPhoto by remember { mutableStateOf<Long?>(null) }
    val photos by remember(live.sessionId) { live.sessionId?.let { c.sessions.observePhotos(it) } ?: flowOf(emptyList()) }.collectAsStateWithLifecycle(emptyList())
    val takePhoto = rememberPhotoCapture(live.sessionId, onMessage)
    val st = live.stats
    val finishing = live.status == TrackStatus.FINISHING
    val paused = live.status == TrackStatus.PAUSED
    val waiting = live.status == TrackStatus.WAITING_FOR_GPS

    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // ---- status ------------------------------------------------------------------------------------------
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            val label = when {
                finishing -> "Saving…"
                paused -> "Paused"
                waiting -> "Looking for GPS…"
                else -> NotificationText.activityLabel(live.activity, live.sport)
            }
            val color = when {
                paused || waiting || finishing -> MaterialTheme.colorScheme.outline
                live.activity == Activity.SKIING -> MaterialTheme.extra.run
                live.activity == Activity.LIFT -> MaterialTheme.extra.lift
                live.activity == Activity.CLIMBING -> MaterialTheme.extra.climb
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            Pill(label, color)
            GpsChip(live, now)
            if (live.mountainName.isNotBlank()) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f, fill = false)) {
                    Icon(Icons.Filled.Place, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(
                        live.mountainName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                Spacer(Modifier.weight(1f))
            }
            Text(Units.clock(live.elapsedMs(now)), style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"), fontWeight = FontWeight.Bold)
        }
        if (finishing) LinearProgressIndicator(Modifier.fillMaxWidth())

        // ---- the speed (or the fast lap while one is armed or running) takes the height the numbers below leave. When there is
        // not room for both (a small screen, a large font) this part scrolls; Pause and Stop underneath always stay in view. ----
        FlexibleTopColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            minTop = 120.dp,
            // the fast lap card has buttons that must not be cut off; the speed card can give way (its figure shrinks to fit)
            topKeepsNaturalHeight = live.lap.phase != LapPhase.NONE,
            gap = 8.dp,
            top = {
                if (live.lap.phase != LapPhase.NONE) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        LapPanel(live, settings, library, onOpenLap)
                    }
                } else {
                    AppCard(
                        modifier = Modifier.fillMaxSize(),
                        shape = RoundedCornerShape(22.dp),
                    ) {
                        Column(
                            Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            val speed = if (paused || waiting) 0.0 else live.speedMps
                            FitText(
                                Units.num(Units.speedValue(speed, u), 0),
                                MaterialTheme.typography.displayLarge.copy(
                                    fontSize = 80.sp,
                                    lineHeight = 84.sp,
                                    fontWeight = FontWeight.Black,
                                    fontFeatureSettings = "tnum",
                                ),
                                minSize = 44.sp,
                            )
                            Text(Units.speedLabel(u), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (!live.altM.isNaN()) {
                                Text(
                                    "Altitude ${Units.height(live.altM, u)}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                        }
                    }
                }
            },
            bottom = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    live.message?.let {
                        AppCard(color = MaterialTheme.colorScheme.errorContainer) {
                            Text(it, Modifier.padding(10.dp), color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodySmall)
                        }
                    }

                    // ---- numbers (compact 2x3 grid) ----------------------------------------------------------------------
                    StatGrid(
                        listOf(
                            { m -> StatTile("Runs", "${st.runCount}", m, onClick = { sheetShowLifts = false; showRunStats = true }, accent = MaterialTheme.extra.run, compact = true) },
                            { m -> StatTile("Vertical", Units.height(st.verticalM, u), m, compact = true) },
                            { m -> StatTile("Distance", Units.distance(st.distanceM, u), m, compact = true) },
                            { m -> StatTile("Top speed", if (st.topSpeed > 0) Units.speed(st.topSpeed, u) else "–", m, compact = true) },
                            { m -> StatTile("Lifts", "${st.liftCount}", m, onClick = { sheetShowLifts = true; showRunStats = true }, accent = MaterialTheme.extra.lift, compact = true) },
                            { m -> StatTile("Avg speed", if (st.avgSpeed > 0) Units.speed(st.avgSpeed, u) else "–", m, compact = true) },
                        ),
                        perRow = 3,
                        spacing = 8.dp,
                    )

                    // ---- last run summary (compact row; tap to see all runs) ---------------------------------------------
                    live.lastRun?.let { r ->
                        AppCard(onClick = { sheetShowLifts = false; showRunStats = true }, shape = RoundedCornerShape(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text("Last run", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(
                                        "${Units.height(r.verticalM, u)} down · ${Units.distanceShort(r.distanceM, u)} · ${Units.duration(r.durationMs)}",
                                        style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                                    )
                                }
                                Text("Top ${Units.speed(r.maxSpeed, u)}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.padding(start = 4.dp).size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }

                    // ---- fast lap button (if not already running) --------------------------------------------------------
                    if (live.lap.phase == LapPhase.NONE && !finishing && !paused && !waiting) {
                        LapPanel(live, settings, library, onOpenLap)
                    }
                }
            },
        )

        // ---- controls ------------------------------------------------------------------------------------------
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = takePhoto,
                // there has to be a place to pin the picture to
                enabled = !finishing && !waiting && live.sessionId != null,
                modifier = Modifier.width(52.dp).height(48.dp), shape = RoundedCornerShape(14.dp), contentPadding = PaddingValues(0.dp),
            ) {
                BadgedBox(badge = { if (photos.isNotEmpty()) Badge { Text("${photos.size}") } }) { Icon(Icons.Filled.PhotoCamera, "Take a photo") }
            }
            OutlinedButton(
                onClick = { if (paused) TrackingController.resume(context) else TrackingController.pause(context) },
                enabled = !finishing, modifier = Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(14.dp),
                // snug, so "Resume" still fits next to the camera button on a small screen with a large font
                contentPadding = PaddingValues(horizontal = 10.dp),
            ) {
                Icon(if (paused) Icons.Filled.PlayArrow else Icons.Filled.Pause, null)
                Text(if (paused) "Resume" else "Pause", Modifier.padding(start = 4.dp), maxLines = 1)
            }
            Button(
                onClick = { confirmStop = true }, enabled = !finishing, modifier = Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(14.dp),
                contentPadding = PaddingValues(horizontal = 10.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
            ) {
                Icon(Icons.Filled.Stop, null)
                Text("Stop", Modifier.padding(start = 4.dp), maxLines = 1)
            }
        }
    }

    if (showRunStats) {
        LiveRunsSheet(
            live = live,
            settings = settings,
            library = library,
            photos = photos,
            showLifts = sheetShowLifts,
            onShowLiftsChange = { sheetShowLifts = it },
            onOpenLap = { showRunStats = false; onOpenLap(it) },
            onOpenSegment = { openSegment = it.type to it.startTime },
            onOpenPhoto = { viewingPhoto = it.id },
            onDismiss = { showRunStats = false },
        )
    }

    // the map and details of one run or lift of today, drawn from the points recorded so far
    val shown = openSegment?.let { (type, startTime) -> live.segments.firstOrNull { it.type == type && it.startTime == startTime } }
    if (shown != null) {
        val track by produceState<Track?>(null, shown.endTime) { value = c.tracking.snapshotTrack().takeUnless { it.isEmpty } }
        SegmentDetailSheet(
            segment = shown,
            number = live.segments.count { it.type == shown.type && it.startTime <= shown.startTime },
            track = track, photos = photos, u = u,
            onPhotoClick = { viewingPhoto = it.id },
            onDismiss = { openSegment = null },
        )
    }
    val viewing = viewingPhoto?.let { id -> photos.firstOrNull { it.id == id } }
    if (viewing != null) PhotoViewerDialog(
        photo = viewing, u = u,
        onUpdateCaption = { text -> c.appScope.launch { c.sessions.updatePhotoCaption(viewing.id, text) } },
        onRemove = { c.appScope.launch { c.sessions.deletePhoto(viewing.id) } },
        onDismiss = { viewingPhoto = null },
    )

    if (confirmStop) ConfirmDialog(
        "Finish this day?", "SkiLog will work out your runs and lifts and save the day. This can't be resumed afterward.",
        "Finish and save", { TrackingController.stop(context) }, { confirmStop = false },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LiveRunsSheet(
    live: LiveState,
    settings: AppSettings,
    library: Library?,
    photos: List<PhotoEntity>,
    showLifts: Boolean,
    onShowLiftsChange: (Boolean) -> Unit,
    onOpenLap: (Long) -> Unit,
    onOpenSegment: (Segment) -> Unit,
    onOpenPhoto: (PhotoEntity) -> Unit,
    onDismiss: () -> Unit,
) {
    val u = settings.units
    val st = live.stats
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val counters = HashMap<SegmentType, Int>()
    val numbered = live.segments.mapNotNull { seg ->
        if (seg.type == SegmentType.REST) return@mapNotNull null
        val n = (counters[seg.type] ?: 0) + 1
        counters[seg.type] = n
        seg to n
    }
    val visible = numbered.filter { (seg, _) -> showLifts || seg.type == SegmentType.RUN }.asReversed()
    val sessionLaps = remember(library, live.sessionId) {
        val sid = live.sessionId ?: return@remember emptyList()
        library?.laps?.filter { it.sessionId == sid }?.sortedBy { it.startTime } ?: emptyList()
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text("Today's runs", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(
                        "${Fmt.count(st.runCount, "run")} · ${Fmt.count(st.liftCount, "lift")} · ${Units.height(st.verticalM, u)} vertical",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(!showLifts, { onShowLiftsChange(false) }, { Text("Runs") })
                    FilterChip(showLifts, { onShowLiftsChange(true) }, { Text("All") })
                }
            }

            if (st.runCount > 0) {
                StatGrid(
                    listOf(
                        { m -> StatTile("Longest", Units.distanceShort(st.longestRunM, u), m, compact = true) },
                        { m -> StatTile("Biggest drop", Units.height(st.biggestDropM, u), m, compact = true) },
                        { m -> StatTile("Steepest", Units.slope(st.steepestDeg), m, compact = true) },
                    ),
                    perRow = 3,
                    spacing = 8.dp,
                )
                if (st.maxAlt > 0) {
                    Text(
                        "Altitude ${Units.height(st.minAlt, u)} – ${Units.height(st.maxAlt, u)}" +
                            if (st.liftVerticalM > 0) " · ${Units.height(st.liftVerticalM, u)} up on lifts" else "",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (photos.isNotEmpty()) {
                Text("Photos · ${photos.size}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                PhotoStrip(photos, onClick = onOpenPhoto)
            }
            if (visible.isNotEmpty()) {
                Text("Tap a run or lift to see it on the map.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            if (visible.isEmpty() && sessionLaps.isEmpty()) {
                AppCard(shape = RoundedCornerShape(14.dp)) {
                    Text(
                        if (showLifts) "No completed runs or lifts yet. They'll appear here as you finish them."
                        else "No completed runs yet. Your runs will appear here as soon as you finish one.",
                        modifier = Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                    contentPadding = PaddingValues(vertical = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(visible, key = { (seg, n) -> "${seg.type}-$n-${seg.startTime}" }) { (seg, n) ->
                        LiveSegmentRow(seg, n, u, onClick = { onOpenSegment(seg) })
                    }
                    if (sessionLaps.isNotEmpty()) {
                        item(key = "laps-header") { SectionTitle("Fast laps today") }
                        itemsIndexed(sessionLaps, key = { _, lap -> "live-lap-${lap.id}" }) { i, lap ->
                            val course = library?.courseOf(lap.id)
                            val rank = course?.laps?.indexOfFirst { it.id == lap.id }?.plus(1)
                            LapRow(
                                rank = rank?.takeIf { (course?.laps?.size ?: 0) > 1 },
                                title = "Lap ${i + 1} · ${Fmt.time(lap.startTime)}",
                                subtitle = (course?.name ?: "Fast lap") + " · top ${Units.speed(lap.topSpeed, u)} · ${Units.distanceShort(lap.distanceM, u)}",
                                timeMs = lap.durationMs,
                                deltaMs = course?.takeIf { it.laps.size > 1 }?.let { lap.durationMs - it.best.durationMs },
                                onClick = { onOpenLap(lap.id) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveSegmentRow(seg: Segment, number: Int, u: com.naryzach.skilog.core.UnitSystem, onClick: () -> Unit) {
    val color = MaterialTheme.extra.forType(seg.type)
    val rideDown = seg.type == SegmentType.LIFT && seg.endAlt < seg.startAlt - 20
    AppCard(onClick = onClick, shape = RoundedCornerShape(14.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.size(34.dp).clip(CircleShape).background(color.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                Text("$number", color = color, fontWeight = FontWeight.Bold)
            }
            Column(Modifier.weight(1f)) {
                Text(
                    "${seg.type.label} $number${if (rideDown) " (ride down)" else ""}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    "${Fmt.time(seg.startTime)} · ${Units.duration(seg.durationMs)} · ${Units.distanceShort(seg.distanceM, u)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    (if (seg.type == SegmentType.RUN || rideDown) "↓ " else "↑ ") + Units.height(if (rideDown) seg.startAlt - seg.endAlt else seg.verticalM, u),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    if (seg.type == SegmentType.RUN) "top ${Units.speed(seg.maxSpeed, u)} · avg ${Units.speed(seg.avgSpeed, u)}"
                    else "avg ${Units.speed(seg.avgSpeed, u)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (seg.type == SegmentType.RUN && seg.avgSlopeDeg > 0.5) {
                    Text(
                        "pitch ${Units.slope(seg.avgSlopeDeg)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/**
 * Two blocks, one above the other. The upper block takes whatever height the lower one leaves, but never less than its own
 * natural height (when [topKeepsNaturalHeight]) or [minTop]. When both do not fit in the space there is, the pair scrolls instead of being cut off.
 */
@Composable
private fun FlexibleTopColumn(
    modifier: Modifier,
    minTop: Dp,
    topKeepsNaturalHeight: Boolean,
    gap: Dp,
    top: @Composable () -> Unit,
    bottom: @Composable () -> Unit,
) {
    BoxWithConstraints(modifier) {
        val availablePx = constraints.maxHeight
        Layout(
            content = { Box { top() }; Box { bottom() } },
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        ) { measurables, c ->
            val w = c.maxWidth
            val bottomPlaceable = measurables[1].measure(Constraints(minWidth = w, maxWidth = w))
            val gapPx = gap.roundToPx()
            val natural = if (topKeepsNaturalHeight) measurables[0].minIntrinsicHeight(w) else 0
            val topHeight = maxOf(minTop.roundToPx(), natural, availablePx - bottomPlaceable.height - gapPx)
            val topPlaceable = measurables[0].measure(Constraints.fixed(w, topHeight))
            layout(w, topHeight + gapPx + bottomPlaceable.height) {
                topPlaceable.placeRelative(0, 0)
                bottomPlaceable.placeRelative(0, topHeight + gapPx)
            }
        }
    }
}

@Composable
private fun GpsChip(live: LiveState, now: Long) {
    val age = if (live.lastFixAt == 0L) Long.MAX_VALUE else now - live.lastFixAt
    val stale = live.status == TrackStatus.RECORDING && age > 15_000
    val icon = if (live.status == TrackStatus.RECORDING && !stale) Icons.Filled.GpsFixed else Icons.Filled.GpsNotFixed
    val color = if (stale) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(18.dp), tint = color)
        if (!live.accuracyM.isNaN() && live.status == TrackStatus.RECORDING) Text(" ±${live.accuracyM.toInt()} m", style = MaterialTheme.typography.labelMedium, color = color)
        else if (stale) Text(" no signal", style = MaterialTheme.typography.labelMedium, color = color)
    }
}
