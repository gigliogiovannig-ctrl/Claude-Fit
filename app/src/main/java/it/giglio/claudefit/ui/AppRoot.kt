package it.giglio.claudefit.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarDefaults
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import it.giglio.claudefit.R
import it.giglio.claudefit.domain.HealthKind

internal enum class Tab(val label: String, @DrawableRes val icon: Int) {
    WATCH("Orologio", R.drawable.ic_watch),
    HEART("Battito", R.drawable.ic_pulse),
    OXYGEN("Saturazione", R.drawable.ic_oxygen),
    STRESS("Stress", R.drawable.ic_stress),
    SLEEP("Sonno", R.drawable.ic_sleep),
    COMPARE("Confronto", R.drawable.ic_compare),
}

@Composable
fun AppRoot(model: MainViewModel = viewModel()) {
    var tab by rememberSaveable { mutableStateOf(Tab.WATCH) }
    val snackbar = remember { SnackbarHostState() }
    val message by model.message.collectAsStateWithLifecycle()

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { model.onResume() }
    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            model.messageShown()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            TabBar(tab) { tab = it }
        },
    ) { padding ->
        val modifier = Modifier.padding(padding)
        when (tab) {
            Tab.WATCH -> WatchScreen(model, modifier)
            Tab.HEART -> HeartScreen(model, modifier)
            Tab.OXYGEN -> HealthScreen(model, HealthKind.OXYGEN, modifier)
            Tab.STRESS -> HealthScreen(model, HealthKind.STRESS, modifier)
            Tab.SLEEP -> SleepScreen(model, modifier)
            Tab.COMPARE -> CompareScreen(model, modifier)
        }
    }
}

@Composable
internal fun TabBar(selected: Tab, onSelect: (Tab) -> Unit) {
    // Il margine evita che l'evidenziazione della prima e dell'ultima voce esca dagli schermi stretti.
    NavigationBar(windowInsets = NavigationBarDefaults.windowInsets.add(WindowInsets(left = 6.dp, right = 6.dp))) {
        Tab.entries.forEach { item ->
            NavigationBarItem(
                selected = selected == item,
                onClick = { onSelect(item) },
                icon = { Icon(painterResource(item.icon), contentDescription = null) },
                // Sei voci: "Saturazione" usa anche lo spazio vuoto tra una voce e l'altra.
                label = {
                    Text(
                        item.label, Modifier.wrapContentWidth(unbounded = true), maxLines = 1, softWrap = false,
                        style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.sp),
                    )
                },
            )
        }
    }
}

@Composable
fun ScreenColumn(title: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(title, style = MaterialTheme.typography.headlineMedium)
        content()
    }
}

@Composable
fun Section(content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable
fun Metric(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(value, style = MaterialTheme.typography.titleLarge)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
