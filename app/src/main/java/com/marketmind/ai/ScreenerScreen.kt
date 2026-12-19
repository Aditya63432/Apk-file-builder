package com.marketmind.ai

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun MarketScreen(state: UiState, vm: TradeViewModel, onOpen: (Instrument) -> Unit) {
    var sub by rememberSaveable { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = sub, containerColor = BgDark, contentColor = Green) {
            listOf("Watchlist", "SMA Screener").forEachIndexed { i, t ->
                Tab(selected = sub == i, onClick = { sub = i }, text = { Text(t) })
            }
        }
        if (sub == 0) WatchlistPane(state, vm, onOpen) else ScreenerPane(state, vm, onOpen)
    }
}

@Composable
fun ScreenerPane(state: UiState, vm: TradeViewModel, onOpen: (Instrument) -> Unit) {
    val st = state.settings
    var fast by remember { mutableStateOf(st.smaFast.toString()) }
    var slow by remember { mutableStateOf(st.smaSlow.toString()) }
    var filter by rememberSaveable { mutableIntStateOf(0) }

    LaunchedEffect(Unit) { vm.screenNow() }

    val all = state.screen
    val shown = when (filter) {
        1 -> all.filter { it.signal == "FRESH BUY" }
        2 -> all.filter { it.signal == "FRESH SELL" }
        3 -> all.filter { it.bullish }
        4 -> all.filter { !it.bullish }
        else -> all
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            SectionCard("Moving-average crossover screener", "Daily candles. A fast average crossing a slow one marks a possible trend change") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    NumField("Fast SMA (days)", fast, { fast = it.filter(Char::isDigit) }, Modifier.weight(1f))
                    NumField("Slow SMA (days)", slow, { slow = it.filter(Char::isDigit) }, Modifier.weight(1f))
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = {
                        val f = fast.toIntOrNull() ?: 0
                        val s = slow.toIntOrNull() ?: 0
                        if (f < 2 || s <= f || s > 200) {
                            vm.toast("Slow must be larger than fast (fast at least 2, slow at most 200)")
                        } else {
                            vm.saveSettings(st.copy(smaFast = f, smaSlow = s))
                            vm.screenNow(force = true)
                        }
                    }) { Text("Apply and scan") }
                    Spacer(Modifier.weight(1f))
                    Text(
                        if (state.screening) "Scanning..." else if (state.screenTime.isNotBlank()) "Scanned ${state.screenTime}" else "",
                        fontSize = 11.sp, color = TextDim,
                    )
                }
                Hint("Default is the 6-day and 30-day pair. Signals use completed daily candles only, so a fresh crossover appears after the day it formed. It only shows signals. You place any order yourself in your broker app.")
            }
        }
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("All (${all.size})", "Fresh BUY", "Fresh SELL", "Uptrend", "Downtrend").forEachIndexed { i, label ->
                    item { Chip(label, filter == i, { filter = i }) }
                }
            }
        }
        if (all.isEmpty()) {
            item {
                Hint(
                    if (state.screening) "Fetching daily candles for your watchlist..."
                    else "No results yet. This needs at least ${st.smaSlow + 3} days of daily history per stock. Check your Upstox token and the instrument keys.",
                )
            }
        } else if (shown.isEmpty()) {
            item { Hint("No stocks match this filter right now.") }
        }
        items(shown, key = { it.inst.key }) { r ->
            val c = when (r.signal) {
                "FRESH BUY" -> Green
                "FRESH SELL" -> Red
                else -> if (r.bullish) Green.copy(alpha = 0.7f) else Red.copy(alpha = 0.7f)
            }
            AppCard(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(r.inst.symbol, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text(r.inst.name, fontSize = 12.sp, color = TextDim)
                    }
                    Pill(r.signal, c)
                }
                Spacer(Modifier.height(8.dp))
                MetricGrid(
                    listOf(
                        Triple("Close", money(r.close), TextMain),
                        Triple("Gap between averages", "%.2f%%".format(r.gapPct), TextMain),
                        Triple("${st.smaFast}-day SMA", "%.2f".format(r.fast), Amber),
                        Triple("${st.smaSlow}-day SMA", "%.2f".format(r.slow), Purple),
                    ),
                )
                Text(
                    if (r.crossDate.isBlank()) "No crossover in the available history"
                    else "Last crossed ${if (r.bullish) "up" else "down"} ${if (r.barsSince == 0) "on the latest candle" else "${r.barsSince} trading day(s) ago"} (${r.crossDate})",
                    fontSize = 13.sp, color = if (r.fresh) c else TextDim,
                )
                r.backtest?.let { b ->
                    Spacer(Modifier.height(6.dp))
                    if (b.trades == 0) {
                        Hint("History check: this pair gave no completed buy signal in the last ${b.bars} days.")
                    } else {
                        Hint(
                            "History check (${b.bars} days, long only): ${b.trades} trade(s), ${b.wins} won (%.0f%%). Rule return %+.1f%% vs buy and hold %+.1f%%, before costs and taxes."
                                .format(b.wins * 100.0 / b.trades, b.totalPct, b.buyHoldPct),
                            if (b.totalPct > b.buyHoldPct) Green else Amber,
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { onOpen(r.inst) }) { Text("Open analysis") }
            }
        }
        item {
            Hint("Crossover signals lag the price and often whipsaw when the market moves sideways. A few past trades are too few to prove a rule works. Past results do not predict future results. Use this as a screen to find stocks worth a closer look.")
        }
    }
}
