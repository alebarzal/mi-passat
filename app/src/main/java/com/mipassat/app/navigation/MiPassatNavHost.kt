package com.mipassat.app.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.LocalGasStation
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.mipassat.app.core.theme.Hud
import com.mipassat.app.feature.dashboard.DashboardScreen
import com.mipassat.app.feature.placeholder.PhaseScreen
import com.mipassat.app.feature.settings.SettingsScreen

private enum class Tab(val route: String, val label: String, val icon: ImageVector) {
    HOME("inicio", "Inicio", Icons.Outlined.DirectionsCar),
    MAINTENANCE("mantenimiento", "Taller", Icons.Outlined.Build),
    FUEL("combustible", "Combustible", Icons.Outlined.LocalGasStation),
    SETTINGS("ajustes", "Ajustes", Icons.Outlined.Settings),
}

@Composable
fun MiPassatNavHost() {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val current = entry?.destination?.route?.substringBefore("?")

    fun go(route: String) = nav.navigate(route) {
        popUpTo(nav.graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }

    Scaffold(
        containerColor = Hud.Background,
        bottomBar = {
            NavigationBar(containerColor = Hud.Background.copy(alpha = 0.96f), tonalElevation = 0.dp) {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = current == t.route,
                        onClick = { go(t.route) },
                        icon = { Icon(t.icon, contentDescription = null) },
                        label = { Text(t.label) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = Hud.Cyan, selectedTextColor = Hud.Cyan,
                            indicatorColor = Hud.Cyan.copy(alpha = 0.12f),
                            unselectedIconColor = Hud.TextMuted, unselectedTextColor = Hud.TextMuted,
                        ),
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(bottom = padding.calculateBottomPadding())) {
            NavHost(nav, startDestination = Tab.HOME.route) {
                composable(Tab.HOME.route) {
                    DashboardScreen(
                        onOpenMaintenance = { zone -> go(Tab.MAINTENANCE.route + (zone?.let { "?zona=${it.name}" } ?: "")) },
                        onOpenFuel = { go(Tab.FUEL.route) },
                    )
                }
                composable(Tab.MAINTENANCE.route + "?zona={zona}") {
                    PhaseScreen(
                        title = "Mantenimiento",
                        phase = 2,
                        description = "Registro de neumáticos, aceite y filtros, frenos, batería, distribución, ITV, seguro e impuesto, con intervalos configurables, barras de progreso y avisos.",
                    )
                }
                composable(Tab.FUEL.route) {
                    PhaseScreen(
                        title = "Combustible",
                        phase = 3,
                        description = "Repostajes manuales con litros, precio, gasolinera y km; después, detección automática por notificaciones del banco e importación de extractos.",
                    )
                }
                composable(Tab.SETTINGS.route) { SettingsScreen() }
            }
        }
    }
}
