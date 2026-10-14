package com.naryzach.skilog.ui

import android.net.Uri
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.DownhillSkiing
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.naryzach.skilog.ui.days.DayDetailScreen
import com.naryzach.skilog.ui.days.DaysScreen
import com.naryzach.skilog.ui.home.HomeScreen
import com.naryzach.skilog.ui.laps.LapDetailScreen
import com.naryzach.skilog.ui.laps.LapsScreen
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

private fun NavHostController.openDay(id: String) = navigate("day/${Uri.encode(id)}")
private fun NavHostController.openMountain(key: String) = navigate("mountain/${Uri.encode(key)}")
private fun NavHostController.openLap(id: Long) = navigate("lap/$id")

@Composable
fun AppNav(openSession: StateFlow<String?>, onOpenHandled: () -> Unit) {
    val nav = rememberNavController()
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
                    NavigationBarItem(
                        selected = route == tab.route,
                        onClick = {
                            nav.navigate(tab.route) {
                                popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Icon(tab.icon, null) },
                        label = { Text(tab.label) },
                    )
                }
            }
        },
    ) { padding ->
        NavHost(nav, startDestination = Tab.HOME.route, modifier = Modifier.padding(padding).consumeWindowInsets(padding)) {
            composable(Tab.HOME.route) {
                HomeScreen(onOpenDay = nav::openDay, onOpenSettings = { nav.navigate("settings") }, onOpenDays = { nav.navigate(Tab.DAYS.route) }, onOpenLap = nav::openLap)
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
            composable("laps") { LapsScreen(onBack = { nav.popBackStack() }, onOpenLap = nav::openLap) }
            composable("settings") { SettingsScreen(onBack = { nav.popBackStack() }, onOpenBackup = { nav.navigate("settings/backup") }, onOpenData = { nav.navigate("settings/data") }) }
            composable("settings/backup") { BackupScreen(onBack = { nav.popBackStack() }) }
            composable("settings/data") { DataScreen(onBack = { nav.popBackStack() }) }
        }
    }
}
