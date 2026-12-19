package com.marketmind.ai

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Green)) {
                Surface(Modifier.fillMaxSize()) { MarketMindApp() }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MarketMindApp(vm: TradeViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    var tab by remember { mutableIntStateOf(0) }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(state.toast) {
        state.toast?.let { snackbar.showSnackbar(it); vm.clearToast() }
    }

    Scaffold(
        topBar = {
            TopAppBar(title = {
                Column {
                    Text("Market Mind AI", fontWeight = FontWeight.Bold)
                    Text(
                        if (state.live) "● LIVE  ${state.lastUpdate}" else "● DEMO (simulated)  ${state.lastUpdate}",
                        fontSize = 11.sp, color = if (state.live) Green else Amber,
                    )
                }
            })
        },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            NavigationBar {
                listOf("Market" to "◉", "Analyze" to "✦", "Risk" to "⚖", "Journal" to "✎", "More" to "≡")
                    .forEachIndexed { i, (label, icon) ->
                        NavigationBarItem(
                            selected = tab == i, onClick = { tab = i },
                            icon = { Text(icon, fontSize = 18.sp) }, label = { Text(label, fontSize = 11.sp) },
                        )
                    }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad)) {
            when (tab) {
                0 -> MarketScreen(state, vm, onOpen = { vm.select(it); tab = 1 })
                1 -> AnalyzeScreen(state, vm, onToRisk = { vm.setPrefill(it); tab = 2 })
                2 -> RiskScreen(state, vm)
                3 -> JournalScreen(state, vm)
                else -> MoreScreen(state, vm)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MarketScreen(state: UiState, vm: TradeViewModel, onOpen: (Instrument) -> Unit) {
    var showAdd by remember { mutableStateOf(false) }
    val todayPnl = vm.todayPnl()
    val limit = state.settings.capital * state.settings.dailyLossPct / 100

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Text(state.status, fontSize = 12.sp, color = if (state.live) Green else Amber)
        }
        if (todayPnl <= -limit) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Red.copy(alpha = 0.25f))) {
                    Text(
                        "Daily loss limit reached (${money(todayPnl)} vs limit ${money(-limit)}). Stop trading for today.",
                        Modifier.padding(14.dp), fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                INDICES.forEach { idx ->
                    val q = state.quotes[idx.key]
                    Card(Modifier.weight(1f).clickable { onOpen(idx) }) {
                        Column(Modifier.padding(14.dp)) {
                            Text(idx.name, fontSize = 12.sp, color = Color.Gray)
                            Text(q?.let { "%,.2f".format(it.ltp) } ?: "--", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            val pct = q?.changePct()
                            Text(pct?.let { "%+.2f%%".format(it) } ?: "", color = pnlColor(pct ?: 0.0), fontSize = 12.sp)
                        }
                    }
                }
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Watchlist", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = { showAdd = true }) { Text("+ Add stock") }
            }
            Text("Tap to analyze. Long-press to remove.", fontSize = 11.sp, color = Color.Gray)
        }
        items(state.watchlist, key = { it.key }) { i ->
            val q = state.quotes[i.key]
            Card(Modifier.fillMaxWidth().combinedClickable(onClick = { onOpen(i) }, onLongClick = { vm.removeInstrument(i) })) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(i.symbol, fontWeight = FontWeight.SemiBold)
                        Text(i.name, fontSize = 12.sp, color = Color.Gray)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(q?.let { "₹%,.2f".format(it.ltp) } ?: "--", fontWeight = FontWeight.SemiBold)
                        val pct = q?.changePct()
                        Text(pct?.let { "%+.2f%%".format(it) } ?: "", color = pnlColor(pct ?: 0.0), fontSize = 12.sp)
                    }
                }
            }
        }
    }

    if (showAdd) AddStockDialog(onDismiss = { showAdd = false }, onAdd = { s, n, k -> vm.addInstrument(s, n, k); showAdd = false })
}

@Composable
fun AddStockDialog(onDismiss: () -> Unit, onAdd: (String, String, String) -> Unit) {
    var sym by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("NSE_EQ|") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add stock") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(sym, { sym = it }, label = { Text("Symbol (e.g. WIPRO)") }, singleLine = true)
                OutlinedTextField(name, { name = it }, label = { Text("Name (optional)") }, singleLine = true)
                OutlinedTextField(key, { key = it }, label = { Text("Upstox instrument key") }, singleLine = true)
                Text("Equity keys look like NSE_EQ|<ISIN>. Find the ISIN in Upstox's instrument list.", fontSize = 11.sp, color = Color.Gray)
            }
        },
        confirmButton = { TextButton(onClick = { onAdd(sym, name, key) }) { Text("Add") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun AnalyzeScreen(state: UiState, vm: TradeViewModel, onToRisk: (Prefill) -> Unit) {
    val inst = state.selected
    val tech = state.tech
    var long by remember { mutableStateOf(true) }
    var sim by remember { mutableStateOf<Sim?>(null) }
    val q = state.quotes[inst.key]

    LaunchedEffect(inst.key, tech?.signal) { sim = null }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(vm.allInstruments(), key = { it.key }) { i ->
                    FilterChip(selected = i.key == inst.key, onClick = { vm.select(i) }, label = { Text(i.symbol) })
                }
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(inst.name, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Text(q?.let { "₹%,.2f".format(it.ltp) } ?: "--", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                }
                if (tech != null) Tag(tech.signal, signalColor(tech.signal))
            }
        }
        item {
            if (state.candles.size < 2) {
                Text("Loading candles...", color = Color.Gray)
            } else {
                PriceChart(state.candles, tech, Modifier.fillMaxWidth().height(200.dp))
                Text("White = price, amber = EMA9, red = EMA21, blue dashed = VWAP, grey dashed = opening range", fontSize = 10.sp, color = Color.Gray)
            }
        }
        if (tech == null) {
            item { Text("Not enough candles yet (need at least 22 one-minute candles). Try again after the market has been open for a while.", color = Color.Gray) }
        } else {
            item {
                SectionCard("Why this signal (score ${tech.score})") {
                    Spacer(Modifier.height(6.dp))
                    tech.reasons.forEach { Text("• $it", fontSize = 13.sp) }
                    tech.cautions.forEach { Text("⚠ $it", fontSize = 13.sp, color = Amber) }
                }
            }
            item {
                SectionCard("Key levels") {
                    Spacer(Modifier.height(6.dp))
                    Text("Day high ${money(tech.dayHigh)}   Day low ${money(tech.dayLow)}", fontSize = 13.sp)
                    tech.vwap?.let { Text("VWAP ${money(it)}", fontSize = 13.sp) }
                    if (tech.orbHigh != null && tech.orbLow != null) Text("Opening range ${money(tech.orbLow)} to ${money(tech.orbHigh)}", fontSize = 13.sp)
                    Text("EMA9 ${money(tech.ema9)}   EMA21 ${money(tech.ema21)}", fontSize = 13.sp)
                    tech.rsi?.let { Text("RSI(14) %.0f".format(it), fontSize = 13.sp) }
                    Text("Typical 1-min range (ATR) ${money(tech.atr)}", fontSize = 13.sp)
                }
            }
            item {
                val entry = q?.ltp ?: tech.last
                val stop = if (long) entry - 1.5 * tech.atr * 3 else entry + 1.5 * tech.atr * 3
                val target = if (long) entry + (entry - stop) * state.settings.rr else entry - (stop - entry) * state.settings.rr
                SectionCard("Scenario check (what-if)") {
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = long, onClick = { long = true; sim = null }, label = { Text("LONG") })
                        FilterChip(selected = !long, onClick = { long = false; sim = null }, label = { Text("SHORT") })
                    }
                    Text(
                        "Entry ${money(entry)}  Stop ${money(stop)}  Target ${money(target)} (1:${state.settings.rr})",
                        fontSize = 13.sp,
                    )
                    Text("Stop is set at 4.5x the typical 1-minute range. Edit it in the Risk tab.", fontSize = 11.sp, color = Color.Gray)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            sim = Analysis.simulate(entry, stop, target, tech.sigmaPerMin, Analysis.minutesLeftInSession(), long)
                        }) { Text("Run 3000 simulations") }
                        OutlinedButton(onClick = { onToRisk(Prefill(entry, stop, long)) }) { Text("Size this trade") }
                    }
                    sim?.let {
                        Spacer(Modifier.height(8.dp))
                        Text("Hits target first: %.0f%%".format(it.pTarget * 100), color = Green, fontSize = 13.sp)
                        Text("Hits stop first: %.0f%%".format(it.pStop * 100), color = Red, fontSize = 13.sp)
                        Text("Neither by close: %.0f%%".format(it.pNeither * 100), fontSize = 13.sp)
                        Text("Average result: %+.2f R".format(it.expectedR), fontWeight = FontWeight.SemiBold, color = pnlColor(it.expectedR))
                        Text(
                            "This replays random price moves using today's volatility. It ignores news, gaps and trend, so treat it as a rough risk check, not a prediction.",
                            fontSize = 11.sp, color = Color.Gray,
                        )
                    }
                }
            }
        }
        item {
            Text("Educational analysis only. Not investment advice. You are responsible for every trade.", fontSize = 11.sp, color = Color.Gray)
        }
    }
}
