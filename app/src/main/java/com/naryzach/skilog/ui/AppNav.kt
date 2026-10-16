package com.naryzach.skilog.ui

import android.net.Uri
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.DownhillSkiing
import androidx.compose.material.icons.filled.Snowboarding
import androidx.compose.material.icons.filled.Terrain
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.naryzach.skilog.data.settings.Sport
import com.naryzach.skilog.ui.components.container
import com.naryzach.skilog.ui.days.DayDetailScreen
import com.naryzach.skilog.ui.days.DaysScreen
import com.naryzach.skilog.ui.home.HomeScreen
import com.naryzach.skilog.ui.laps.LapDetailScreen
import com.naryzach.skilog.ui.laps.LapsScreen
import com.naryzach.skilog.ui.map.MapScreen
import com.naryzach.skilog.ui.mountains.MountainDetailScreen
import com.naryzach.skilog.ui.mountains.MountainsScreen
import com.naryzach.skilog.ui.settings.BackupScreen
import com.naryzach.skilog.ui.settings.DataScreen
import com.naryzach.skilog.ui.settings.SettingsScreen
import com.naryzach.skilog.ui.stats.StatsScreen
import kotlinx.coroutines.flow.StateFlow

private enum class Tab(val route: String, val label: String, val icon: ImageVector) {
    HOME("home", "Ski", Icons.Filled.DownhillSkiing),
    DAYS("days", "Days", Icons.Filled.CalendarMonth),
    STATS("stats", "Stats", Icons.Filled.BarChart),
    MOUNTAINS("mountains", "Mountains", Icons.Filled.Terrain),
}

private const val DAY = "day/{id}"
private const val MOUNTAIN = "mountain/{key}"
private const val LAP = "lap/{id}"
private const val MAP = "map?key={key}"

/*
 * Navigation Compose's defaults are a 700 ms crossfade, which makes tab switching feel sluggish.
 * Tab to tab is a quick 90 ms fade with no exit animation; opening a detail screen is a short slide,
 * and going back is a short fade, so the destination screen is interactive almost immediately.
 */
private const val TAB_FADE_MS = 90
private const val PUSH_MS = 170
private const val POP_MS = 140

private fun isTab(route: String?) = Tab.entries.any { it.route == route }

private fun AnimatedContentTransitionScope<NavBackStackEntry>.betweenTabs() =
    isTab(initialState.destination.route) && isTab(targetState.destination.route)

private val navEnter: AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition = {
    if (betweenTabs()) fadeIn(tween(TAB_FADE_MS))
    else slideInHorizontally(tween(PUSH_MS, easing = FastOutSlowInEasing)) { it / 6 } + fadeIn(tween(PUSH_MS))
}

private val navExit: AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition = {
    if (betweenTabs()) ExitTransition.None else fadeOut(tween(PUSH_MS / 2))
}

private val navPopEnter: AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition = {
    fadeIn(tween(POP_MS))
}

private val navPopExit: AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition = {
    slideOutHorizontally(tween(POP_MS, easing = FastOutSlowInEasing)) { it / 6 } + fadeOut(tween(POP_MS))
}

private fun NavHostController.openDay(id: String) = navigate("day/${Uri.encode(id)}")
private fun NavHostController.openMountain(key: String) = navigate("mountain/${Uri.encode(key)}")
private fun NavHostController.openLap(id: Long) = navigate("lap/$id")
private fun NavHostController.openMap(key: String? = null) = navigate(if (key.isNullOrBlank()) "map" else "map?key=${Uri.encode(key)}")

@Composable
fun AppNav(openSession: StateFlow<String?>, onOpenHandled: () -> Unit) {
    val nav = rememberNavController()
    val c = container()
    val library by c.library.collectAsStateWithLifecycle()
    val isBoard = library?.settings?.sport == Sport.SNOWBOARD
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route
    val showBar = Tab.entries.any { it.route == route }
    val requested by openSession.collectAsStateWithLifecycle()

    // a tap on the "day saved" notification opens that day
    LaunchedEffect(requested) {
        requested?.let { nav.openDay(it); onOpenHandled() }
    }

    Scaffold(
        bottomBar = {
            if (showBar) NavigationBar {
                Tab.entries.forEach { tab ->
                    val (label, icon) = if (tab == Tab.HOME && isBoard) {
                        "Board" to Icons.Filled.Snowboarding
                    } else {
                        tab.label to tab.icon
                    }
                    NavigationBarItem(
                        selected = route == tab.route,
                        onClick = {
                            nav.navigate(tab.route) {
                                popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Icon(icon, null) },
                        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                }
            }
        },
    ) { padding ->
        NavHost(
            nav,
            startDestination = Tab.HOME.route,
            modifier = Modifier.padding(padding).consumeWindowInsets(padding),
            enterTransition = navEnter,
            exitTransition = navExit,
            popEnterTransition = navPopEnter,
            popExitTransition = navPopExit,
        ) {
            composable(Tab.HOME.route) {
                HomeScreen(
                    onOpenDay = nav::openDay,
                    onOpenSettings = { nav.navigate("settings") },
                    onOpenDays = { nav.navigate(Tab.DAYS.route) },
                    onOpenLap = nav::openLap,
                    onOpenMap = nav::openMap,
                )
            }
            composable(Tab.DAYS.route) { DaysScreen(onOpenDay = nav::openDay) }
            composable(Tab.STATS.route) { StatsScreen(onOpenDay = nav::openDay, onOpenMountain = nav::openMountain, onOpenLaps = { nav.navigate("laps") }) }
            composable(Tab.MOUNTAINS.route) { MountainsScreen(onOpenMountain = nav::openMountain) }
            composable(DAY, arguments = listOf(navArgument("id") { type = NavType.StringType })) { entry ->
                val id = Uri.decode(entry.arguments?.getString("id").orEmpty())
                DayDetailScreen(id, onBack = { nav.popBackStack() }, onOpenMountain = nav::openMountain, onOpenLap = nav::openLap)
            }
            composable(MOUNTAIN, arguments = listOf(navArgument("key") { type = NavType.StringType })) { entry ->
                val key = Uri.decode(entry.arguments?.getString("key").orEmpty())
                MountainDetailScreen(key, onBack = { nav.popBackStack() }, onOpenDay = nav::openDay)
            }
            composable(LAP, arguments = listOf(navArgument("id") { type = NavType.LongType })) { entry ->
                LapDetailScreen(entry.arguments?.getLong("id") ?: 0L, onBack = { nav.popBackStack() }, onOpenLap = nav::openLap, onOpenDay = nav::openDay)
            }
            composable(
                MAP,
                arguments = listOf(navArgument("key") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                }),
            ) { entry ->
                val key = entry.arguments?.getString("key")?.let { Uri.decode(it) }
                MapScreen(initialMountainKey = key, onBack = { nav.popBackStack() })
            }
            composable("laps") { LapsScreen(onBack = { nav.popBackStack() }, onOpenLap = nav::openLap) }
            composable("settings") { SettingsScreen(onBack = { nav.popBackStack() }, onOpenBackup = { nav.navigate("settings/backup") }, onOpenData = { nav.navigate("settings/data") }) }
            composable("settings/backup") { BackupScreen(onBack = { nav.popBackStack() }) }
            composable("settings/data") { DataScreen(onBack = { nav.popBackStack() }) }
        }
    }
}
