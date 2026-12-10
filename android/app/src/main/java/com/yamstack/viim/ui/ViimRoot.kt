package com.yamstack.viim.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.yamstack.viim.R
import com.yamstack.viim.core.VehicleType
import com.yamstack.viim.safety.LocationReadiness
import com.yamstack.viim.safety.ProtectionReadinessSnapshot
import com.yamstack.viim.trip.StoredTrip
import com.yamstack.viim.ui.assistance.AssistanceScreen
import com.yamstack.viim.ui.design.ViimColors
import com.yamstack.viim.ui.driving.ConduiteScreen
import com.yamstack.viim.ui.home.AccueilScreen
import com.yamstack.viim.ui.prevention.PreventionScreen
import com.yamstack.viim.ui.profile.ProfilScreen
import com.yamstack.viim.ui.trips.TripDetailScreen
import com.yamstack.viim.ui.trips.TripListScreen
import com.yamstack.viim.ui.trips.MissingTripHelpScreen
import com.yamstack.viim.ui.driving.IndicatorSnapshot
import com.yamstack.viim.ui.driving.IndicatorDetailScreen
import com.yamstack.viim.ui.driving.CalculationMethodScreen
import com.yamstack.viim.app.viim

@Composable
fun ViimTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = ViimColors.indigo,
            secondary = ViimColors.blue,
            tertiary = ViimColors.nereGreen,
            background = ViimColors.background,
            surface = ViimColors.cardSurface
        ),
        content = content
    )
}

private enum class ViimTab(@param:StringRes val label: Int, val icon: @Composable () -> Unit, val tint: Color) {
    ACCUEIL(R.string.tab_home, { Icon(Icons.Default.Home, null) }, ViimColors.indigo),
    CONDUITE(R.string.tab_driving, { Icon(Icons.Default.DirectionsCar, null) }, ViimColors.indigo),
    ASSISTANCE(R.string.tab_assistance, { Icon(Icons.Default.Warning, null) }, ViimColors.danger),
    PREVENTION(R.string.tab_prevention, { Icon(Icons.Default.Shield, null) }, ViimColors.nereGreen)
}

private sealed interface Overlay {
    data class Profile(val suggestedVehicle: VehicleType? = null) : Overlay
    data object Trips : Overlay
    data class Trip(val trip: StoredTrip, val fromList: Boolean) : Overlay
    data class Indicator(val snapshot: IndicatorSnapshot) : Overlay
    data class Method(val from: Overlay?) : Overlay
    data class MissingTrip(val from: Overlay?) : Overlay
}

@Composable
fun ViimRoot(readiness: LocationReadiness, snapshot: ProtectionReadinessSnapshot, onRefreshPermissions: () -> Unit) {
    var tab by rememberSaveable { mutableStateOf(ViimTab.ACCUEIL) }
    var overlay by remember { mutableStateOf<Overlay?>(null) }
    val back: () -> Unit = {
        overlay = when (val o = overlay) {
            is Overlay.Trip -> if (o.fromList) Overlay.Trips else null
            is Overlay.Method -> o.from
            is Overlay.MissingTrip -> o.from
            else -> null
        }
    }
    BackHandler(overlay != null) { back() }
    Scaffold(
        containerColor = ViimColors.background,
        bottomBar = {
            if (overlay == null) Column {
                HorizontalDivider(color = ViimColors.cardBorder, thickness = 1.dp)
                NavigationBar(containerColor = Color.White, tonalElevation = 0.dp) {
                    ViimTab.entries.forEach { item ->
                        NavigationBarItem(
                            selected = tab == item,
                            onClick = { tab = item },
                            icon = item.icon,
                            label = { Text(stringResource(item.label)) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = item.tint,
                                selectedTextColor = item.tint,
                                indicatorColor = item.tint.copy(alpha = 0.12f),
                                unselectedIconColor = ViimColors.muted,
                                unselectedTextColor = ViimColors.muted
                            )
                        )
                    }
                }
            }
        }
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (val o = overlay) {
                is Overlay.Profile -> ProfilScreen(back, suggestedVehicle = o.suggestedVehicle)
                Overlay.Trips -> TripListScreen(back, { overlay = Overlay.Trip(it, true) }, { overlay = Overlay.MissingTrip(Overlay.Trips) })
                is Overlay.Trip -> TripDetailScreen(o.trip, back) { overlay = Overlay.MissingTrip(o) }
                is Overlay.Indicator -> {
                    val graphState by androidx.compose.ui.platform.LocalContext.current.viim.tripManager.state.collectAsState()
                    val profile by androidx.compose.ui.platform.LocalContext.current.viim.profiles.profile.collectAsState()
                    IndicatorDetailScreen(o.snapshot, profile?.vehicle ?: VehicleType.MOTO, graphState.recentTrips, back) { overlay = Overlay.Method(o) }
                }
                is Overlay.Method -> CalculationMethodScreen(back)
                is Overlay.MissingTrip -> MissingTripHelpScreen(back)
                null -> when (tab) {
                    ViimTab.ACCUEIL -> AccueilScreen(
                        readiness = readiness,
                        snapshot = snapshot,
                        onRefreshPermissions = onRefreshPermissions,
                        onOpenTrip = { overlay = Overlay.Trip(it, false) },
                        onOpenAllTrips = { overlay = Overlay.Trips },
                        onOpenProfile = { suggested -> overlay = Overlay.Profile(suggested) },
                        onOpenPrevention = { tab = ViimTab.PREVENTION }
                    )
                    ViimTab.CONDUITE -> ConduiteScreen(
                        onOpenTrip = { overlay = Overlay.Trip(it, false) },
                        onOpenAllTrips = { overlay = Overlay.Trips },
                        onOpenIndicator = { overlay = Overlay.Indicator(it) },
                        onOpenMethod = { overlay = Overlay.Method(null) }
                    )
                    ViimTab.ASSISTANCE -> AssistanceScreen(snapshot, onRefreshPermissions)
                    ViimTab.PREVENTION -> PreventionScreen()
                }
            }
        }
    }
}
