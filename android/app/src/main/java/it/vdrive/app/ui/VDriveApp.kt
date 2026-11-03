package it.vdrive.app.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Route
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import it.vdrive.app.ui.screens.DiagnosticsScreen
import it.vdrive.app.ui.screens.FuelScreen
import it.vdrive.app.ui.screens.HomeScreen
import it.vdrive.app.ui.screens.LiveScreen
import it.vdrive.app.ui.screens.MoreScreen
import it.vdrive.app.ui.screens.SettingsScreen
import it.vdrive.app.ui.screens.StatsScreen
import it.vdrive.app.ui.screens.TripDetailScreen
import it.vdrive.app.ui.screens.TripsScreen
import it.vdrive.app.ui.theme.VDriveColors

private data class Tab(val route: String, val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab("home", "Home", Icons.Outlined.Home),
    Tab("live", "Live", Icons.Outlined.Speed),
    Tab("trips", "Viaggi", Icons.Outlined.Route),
    Tab("stats", "Statistiche", Icons.Outlined.BarChart),
    Tab("more", "Altro", Icons.Outlined.MoreHoriz),
)

@Composable
fun VDriveApp(onOpenConnectionTest: () -> Unit) {
    val navController = rememberNavController()
    val backStack by navController.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar(containerColor = VDriveColors.Surface) {
                tabs.forEach { tab ->
                    NavigationBarItem(
                        selected = currentRoute == tab.route,
                        onClick = {
                            navController.navigate(tab.route) {
                                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Icon(tab.icon, contentDescription = null) },
                        label = { Text(tab.label, maxLines = 1) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = VDriveColors.TextPrimary,
                            selectedTextColor = VDriveColors.TextPrimary,
                            indicatorColor = VDriveColors.Red,
                            unselectedIconColor = VDriveColors.TextSecondary,
                            unselectedTextColor = VDriveColors.TextSecondary,
                        ),
                    )
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = "home",
            modifier = Modifier.padding(padding),
        ) {
            composable("home") { HomeScreen(onOpenTrip = { navController.navigate("trip/$it") }) }
            composable("live") { LiveScreen() }
            composable("trips") { TripsScreen(onOpenTrip = { navController.navigate("trip/$it") }) }
            composable("stats") { StatsScreen() }
            composable("more") { MoreScreen(onNavigate = { navController.navigate(it) }) }
            composable("diagnostics") { DiagnosticsScreen(onBack = { navController.popBackStack() }) }
            composable("fuel") { FuelScreen(onBack = { navController.popBackStack() }) }
            composable("settings") {
                SettingsScreen(
                    onBack = { navController.popBackStack() },
                    onOpenConnectionTest = onOpenConnectionTest,
                )
            }
            composable(
                route = "trip/{id}",
                arguments = listOf(navArgument("id") { type = NavType.IntType }),
            ) { entry ->
                TripDetailScreen(
                    tripId = entry.arguments?.getInt("id") ?: 0,
                    onBack = { navController.popBackStack() },
                )
            }
        }
    }
}
