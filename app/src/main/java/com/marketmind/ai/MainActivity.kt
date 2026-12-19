package com.marketmind.ai

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Assignment
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.ShowChart
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MarketMindTheme {
                Surface(Modifier.fillMaxSize(), color = BgDark) { MarketMindApp() }
            }
        }
    }
}

private data class NavTab(val label: String, val icon: ImageVector)

@Composable
fun MarketMindApp(vm: TradeViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var tradesSub by rememberSaveable { mutableIntStateOf(0) }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(state.toast) {
        state.toast?.let { snackbar.showSnackbar(it); vm.clearToast() }
    }

    val tabs = listOf(
        NavTab("Advisor", Icons.Rounded.Lightbulb),
        NavTab("Market", Icons.Rounded.Home),
        NavTab("Analyze", Icons.Rounded.ShowChart),
        NavTab("Options", Icons.Rounded.Tune),
        NavTab("Trades", Icons.Rounded.Assignment),
        NavTab("More", Icons.Rounded.MoreHoriz),
    )

    Scaffold(
        containerColor = BgDark,
        topBar = { AppHeader(state) },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            NavigationBar(containerColor = CardDark) {
                tabs.forEachIndexed { i, t ->
                    NavigationBarItem(
                        selected = tab == i,
                        onClick = { tab = i },
                        icon = { Icon(t.icon, contentDescription = t.label) },
                        label = { Text(t.label, fontSize = 11.sp) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = Green, selectedTextColor = Green,
                            unselectedIconColor = TextDim, unselectedTextColor = TextDim,
                            indicatorColor = Green.copy(alpha = 0.16f),
                        ),
                    )
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad)) {
            when (tab) {
                0 -> AdvisorScreen(state, vm, onOpen = { vm.select(it); tab = 2 })
                1 -> MarketScreen(state, vm, onOpen = { vm.select(it); tab = 2 })
                2 -> AnalyzeScreen(
                    state, vm,
                    onToRisk = { vm.setPrefill(it); tradesSub = 2; tab = 4 },
                    onTracked = { tradesSub = 0; tab = 4 },
                )
                3 -> OptionsScreen(state, vm)
                4 -> TradesScreen(state, vm, sub = tradesSub, onSub = { tradesSub = it })
                else -> MoreScreen(state, vm)
            }
        }
    }
}

@Composable
fun AppHeader(state: UiState) {
    val ses = remember(state.lastUpdate) { Indicators.session(java.time.ZonedDateTime.now(IST)) }
    Row(
        Modifier.fillMaxWidth().background(BgDark).statusBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Market Mind AI", fontWeight = FontWeight.Bold, fontSize = 20.sp)
            Text(ses.label, fontSize = 12.sp, color = when (ses.quality) { 2 -> Green; 1 -> Amber; else -> TextDim })
        }
        Pill(if (state.live) "LIVE ${state.lastUpdate}" else "DEMO", if (state.live) Green else Amber)
    }
}
