package com.evglukhov.scalelab.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.platform.LocalView
import com.evglukhov.scalelab.ui.diagnostics.DiagnosticsScreen
import com.evglukhov.scalelab.ui.diagnostics.DiagnosticsViewModel
import com.evglukhov.scalelab.ui.experiment.ExperimentScreen
import com.evglukhov.scalelab.ui.experiment.ExperimentViewModel
import com.evglukhov.scalelab.ui.history.HistoryScreen
import com.evglukhov.scalelab.ui.history.HistoryViewModel

private data class AppTab(val label: String, val icon: ImageVector)

private val TABS = listOf(
    AppTab("Диагностика", Icons.Filled.Build),
    AppTab("Эксперимент", Icons.Filled.PlayArrow),
    AppTab("История", Icons.Filled.List),
)

@Composable
fun ScaleLabApp(experimentViewModel: ExperimentViewModel) {
    val experiment by experimentViewModel.state.collectAsStateWithLifecycle()
    val view = LocalView.current
    DisposableEffect(view, experiment.automatic) {
        val previous = view.keepScreenOn
        if (experiment.automatic) view.keepScreenOn = true
        onDispose { view.keepScreenOn = previous }
    }
    var tabIndex by rememberSaveable { mutableIntStateOf(1) }

    // При сворачивании приложения эксперимент останавливается и помечается прерванным.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                experimentViewModel.onAppBackgrounded()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        bottomBar = {
            NavigationBar {
                TABS.forEachIndexed { index, tab ->
                    NavigationBarItem(
                        selected = tabIndex == index,
                        enabled = !experiment.automatic,
                        onClick = { tabIndex = index },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label) },
                    )
                }
            }
        },
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            when (tabIndex) {
                0 -> DiagnosticsScreen(viewModel<DiagnosticsViewModel>())
                1 -> ExperimentScreen(experimentViewModel)
                else -> HistoryScreen(viewModel<HistoryViewModel>(), onRemoved = { id ->
                    if (id in experiment.calibration.ids) experimentViewModel.reset()
                })
            }
        }
    }
}
