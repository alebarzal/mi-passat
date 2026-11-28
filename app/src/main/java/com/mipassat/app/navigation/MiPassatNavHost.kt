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
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.navigation.NavType
import androidx.navigation.navArgument
import com.mipassat.app.domain.CarZone
import com.mipassat.app.domain.MaintenanceType
import com.mipassat.app.feature.dashboard.DashboardScreen
import com.mipassat.app.feature.maintenance.MaintenanceScreen
import com.mipassat.app.feature.update.UpdateDialogs
import com.mipassat.app.feature.fuel.FuelScreen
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

    /** A una sección con algo concreto abierto (zona, ficha): sin restaurar lo que hubiera, que ignoraría los argumentos. */
    fun goTo(route: String) = nav.navigate(route) {
        popUpTo(nav.graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
    }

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
            // Fundido corto entre pestañas (el de serie dura 700 ms y se nota como retraso).
            NavHost(
                nav, startDestination = Tab.HOME.route,
                enterTransition = { fadeIn(tween(120)) },
                exitTransition = { fadeOut(tween(90)) },
                popEnterTransition = { fadeIn(tween(120)) },
                popExitTransition = { fadeOut(tween(90)) },
            ) {
                composable(Tab.HOME.route) {
                    DashboardScreen(
                        onOpenMaintenance = { zone -> goTo(Tab.MAINTENANCE.route + (zone?.let { "?zona=${it.name}" } ?: "")) },
                        onOpenFuel = { go(Tab.FUEL.route) },
                        // Una pieza del vano motor: Taller con su zona y la ficha de ese tipo abierta.
                        onOpenType = { t -> goTo(Tab.MAINTENANCE.route + "?zona=${t.zone.name}&tipo=${t.name}") },
                        onOpenRoute = { nav.navigate(it) },
                    )
                }
                // Pantallas sin pestaña propia, a las que se llega desde Inicio.
                composable("viajes") { com.mipassat.app.feature.trip.TripScreen(onBack = { nav.popBackStack() }) }
                composable("gasolineras") { com.mipassat.app.feature.stations.StationsScreen(onBack = { nav.popBackStack() }) }
                composable("obd") { com.mipassat.app.feature.obd.ObdScreen(onBack = { nav.popBackStack() }) }
                composable("guantera") { com.mipassat.app.feature.glovebox.GloveboxScreen(onBack = { nav.popBackStack() }) }
                composable(
                    Tab.MAINTENANCE.route + "?zona={zona}&tipo={tipo}",
                    arguments = listOf(
                        navArgument("zona") { type = NavType.StringType; nullable = true },
                        navArgument("tipo") { type = NavType.StringType; nullable = true },
                    ),
                ) { e ->
                    val zone = e.arguments?.getString("zona")?.let { z -> CarZone.entries.firstOrNull { it.name == z } }
                    val type = e.arguments?.getString("tipo")?.let { MaintenanceType.from(it) }
                    MaintenanceScreen(initialZone = zone, initialType = type)
                }
                composable(Tab.FUEL.route) { FuelScreen() }
                composable(Tab.SETTINGS.route) { SettingsScreen() }
            }
            // Aviso de versión nueva en GitHub y novedades tras actualizar.
            UpdateDialogs()
            // Revisión de facturas en PDF (botón Importar, "Abrir con" o "Compartir").
            com.mipassat.app.feature.importer.InvoiceImportHost()
        }
    }
}
