package com.yamstack.viim.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.yamstack.viim.R
import com.yamstack.viim.ui.design.ViimColors

private val Navy = ViimColors.navy
private val Blue = ViimColors.blue
private val Green = ViimColors.green
private val Red = ViimColors.red

@Composable
fun ViimTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = lightColorScheme(primary = Navy, secondary = Blue, tertiary = Green), content = content)
}

private enum class ViimTab(@param:StringRes val label: Int, val icon: @Composable () -> Unit, val tint: Color) {
    ACCUEIL(R.string.tab_home, { Icon(Icons.Default.Home, null) }, Navy),
    CONDUITE(R.string.tab_driving, { Icon(Icons.Default.DirectionsCar, null) }, Blue),
    ASSISTANCE(R.string.tab_assistance, { Icon(Icons.Default.Warning, null) }, Red),
    PREVENTION(R.string.tab_prevention, { Icon(Icons.Default.Shield, null) }, Green)
}

@Composable
fun ViimRoot() {
    var tab by rememberSaveable { mutableStateOf(ViimTab.ACCUEIL) }
    Scaffold(bottomBar = {
        NavigationBar {
            ViimTab.entries.forEach { item ->
                NavigationBarItem(selected = tab == item, onClick = { tab = item }, icon = item.icon,
                    label = { Text(stringResource(item.label)) },
                    colors = NavigationBarItemDefaults.colors(selectedIconColor = item.tint, selectedTextColor = item.tint))
            }
        }
    }) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (tab) {
                ViimTab.ACCUEIL -> Screen(R.string.tab_home, R.string.home_unavailable, Navy)
                ViimTab.CONDUITE -> Screen(R.string.tab_driving, R.string.driving_unavailable, Blue)
                ViimTab.ASSISTANCE -> Screen(R.string.tab_assistance, R.string.assistance_unavailable, Red, R.string.assistance_publisher)
                ViimTab.PREVENTION -> Screen(R.string.tab_prevention, R.string.prevention_unavailable, Green)
            }
        }
    }
}

@Composable
private fun Screen(@StringRes title: Int, @StringRes detail: Int, color: Color, @StringRes footer: Int? = null) {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(stringResource(title), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = color)
        Card(colors = CardDefaults.cardColors(containerColor = color.copy(alpha = .10f))) {
            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                Text(stringResource(detail), style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (footer != null) Text(stringResource(footer), style = MaterialTheme.typography.bodySmall)
    }
}
