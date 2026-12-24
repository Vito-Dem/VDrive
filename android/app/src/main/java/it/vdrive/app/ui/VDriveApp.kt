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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import it.vdrive.app.AppStore
import it.vdrive.app.ui.screens.ConnectionTestScreen
import it.vdrive.app.ui.screens.DayScreen
import it.vdrive.app.ui.screens.DiagnosticsScreen
import it.vdrive.app.ui.screens.ExploreScreen
import it.vdrive.app.ui.screens.FuelScreen
import it.vdrive.app.ui.screens.HomeScreen
import it.vdrive.app.ui.screens.LiveScreen
import it.vdrive.app.ui.screens.MoreScreen
import it.vdrive.app.ui.screens.SettingsScreen
import it.vdrive.app.ui.screens.SetupScreen
import it.vdrive.app.ui.screens.StatsScreen
import it.vdrive.app.ui.screens.TripDetailScreen
import it.vdrive.app.ui.screens.TripsScreen
import it.vdrive.app.ui.theme.VDriveColors
import java.time.LocalDate
import kotlinx.coroutines.flow.first

private data class Tab(val route: String, val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab("home", "Home", Icons.Outlined.Home),
    Tab("live", "Live", Icons.Outlined.Speed),
    Tab("trips", "Viaggi", Icons.Outlined.Route),
    Tab("stats", "Statistiche", Icons.Outlined.BarChart),
    Tab("more", "Altro", Icons.Outlined.MoreHoriz),
)

@Composable
fun VDriveApp(requestedRoute: String? = null, onRouteOpened: () -> Unit = {}) {
    val context = LocalContext.current
    val startDestination = remember { if (AppStore.adapterAddress(context) == null) "setup" else "home" }
    val navController = rememberNavController()
    val backStack by navController.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route

    fun openTab(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    // Una pagina chiesta da fuori, per esempio dalla notifica: si apre solo a configurazione fatta.
    LaunchedEffect(requestedRoute) {
        val route = requestedRoute ?: return@LaunchedEffect
        // Dopo un avvio da notifica il grafo di navigazione può non essere ancora pronto.
        navController.currentBackStackEntryFlow.first()
        if (startDestination != "setup" && tabs.any { it.route == route }) openTab(route)
        onRouteOpened()
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            if (currentRoute == "setup") return@Scaffold
            NavigationBar(containerColor = VDriveColors.Surface) {
                tabs.forEach { tab ->
                    NavigationBarItem(
                        selected = currentRoute == tab.route,
                        onClick = { openTab(tab.route) },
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
            startDestination = startDestination,
            modifier = Modifier.padding(padding),
        ) {
            composable("setup") {
                SetupScreen(
                    onDone = {
                        navController.navigate("home") {
                            popUpTo("setup") { inclusive = true }
                        }
                    },
                )
            }
            composable("home") {
                HomeScreen(
                    onOpenTrip = { navController.navigate("trip/$it") },
                    onOpenDiagnostics = { navController.navigate("diagnostics") },
                )
            }
            composable("live") { LiveScreen() }
            composable("trips") {
                TripsScreen(
                    onOpenTrip = { navController.navigate("trip/$it") },
                    onOpenDay = { navController.navigate("day/$it") },
                )
            }
            composable(
                route = "day/{date}",
                arguments = listOf(navArgument("date") { type = NavType.StringType }),
            ) { entry ->
                DayScreen(
                    date = LocalDate.parse(entry.arguments?.getString("date")),
                    onOpenTrip = { navController.navigate("trip/$it") },
                    onBack = { navController.popBackStack() },
                )
            }
            composable("stats") { StatsScreen() }
            composable("more") { MoreScreen(onNavigate = { navController.navigate(it) }) }
            composable("diagnostics") {
                DiagnosticsScreen(
                    onBack = { navController.popBackStack() },
                    onExplore = { navController.navigate("explore") },
                )
            }
            composable("explore") { ExploreScreen(onBack = { navController.popBackStack() }) }
            composable("fuel") { FuelScreen(onBack = { navController.popBackStack() }) }
            composable("settings") {
                SettingsScreen(
                    onBack = { navController.popBackStack() },
                    onNavigate = { navController.navigate(it) },
                )
            }
            composable("connection-test") { ConnectionTestScreen(onBack = { navController.popBackStack() }) }
            composable(
                route = "trip/{id}",
                arguments = listOf(navArgument("id") { type = NavType.StringType }),
            ) { entry ->
                TripDetailScreen(
                    tripId = entry.arguments?.getString("id").orEmpty(),
                    onBack = { navController.popBackStack() },
                )
            }
        }
    }
}
