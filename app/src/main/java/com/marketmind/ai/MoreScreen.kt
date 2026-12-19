package com.marketmind.ai

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun MoreScreen(state: UiState, vm: TradeViewModel) {
    var sub by rememberSaveable { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = sub, containerColor = BgDark, contentColor = Green) {
            listOf("Alerts", "News", "Settings").forEachIndexed { i, t ->
                Tab(selected = sub == i, onClick = { sub = i }, text = { Text(t) })
            }
        }
        when (sub) {
            0 -> AlertsPane(state, vm)
            1 -> NewsPane(state, vm)
            else -> SettingsPane(state, vm)
        }
    }
}

@Composable
fun AlertsPane(state: UiState, vm: TradeViewModel) {
    var picked by remember { mutableStateOf(INDICES[0]) }
    var above by remember { mutableStateOf(true) }
    var price by remember { mutableStateOf("") }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            SectionCard("New price alert", "Checked every 5 seconds while the app is open") {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(vm.allInstruments(), key = { it.key }) { i ->
                        Chip(i.symbol, picked.key == i.key, { picked = i })
                    }
                }
                state.quotes[picked.key]?.let { Text("Now ${money(it.ltp)}", fontSize = 12.sp, color = TextDim) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip("Goes above", above, { above = true }, Green)
                    Chip("Falls below", !above, { above = false }, Red)
                }
                NumField("Price", price, { price = it }, Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                Button(onClick = { vm.addAlert(picked, above, price.num() ?: 0.0); price = "" }) { Text("Add alert") }
                Hint("Alerts do not run when the app is closed.")
            }
        }
        items(state.alerts, key = { it.id }) { a ->
            AppCard(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${a.symbol} ${if (a.above) "above" else "below"} ${money(a.price)}", fontWeight = FontWeight.SemiBold)
                        Text(if (a.triggered) "Triggered" else "Waiting", fontSize = 12.sp, color = if (a.triggered) Green else TextDim)
                    }
                    TextButton(onClick = { vm.deleteAlert(a.id) }) { Text("Delete") }
                }
            }
        }
    }
}

@Composable
fun NewsPane(state: UiState, vm: TradeViewModel) {
    val uri = LocalUriHandler.current
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Market headlines (last 24h)", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = { vm.refreshNews() }) { Text(if (state.newsLoading) "Loading..." else "Refresh") }
            }
            Hint("Tone tags come from a simple keyword check on the headline and are only a rough hint. Read the story before acting on it.")
            state.newsError?.let { Hint("Could not load news: $it", Red) }
        }
        items(state.news) { n ->
            val c = when (n.tone) { "Positive" -> Green; "Negative" -> Red; "Mixed" -> Amber; else -> TextDim }
            AppCard(Modifier.fillMaxWidth().clickable { if (n.link.isNotBlank()) uri.openUri(n.link) }) {
                Text(n.title, fontSize = 14.sp)
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill(n.tone, c)
                    Text("${n.source}  ${n.time}", fontSize = 11.sp, color = TextDim)
                }
            }
        }
    }
}

@Composable
fun SettingsPane(state: UiState, vm: TradeViewModel) {
    val s = state.settings
    var token by remember { mutableStateOf(s.token) }
    var capital by remember { mutableStateOf(s.capital.toString()) }
    var risk by remember { mutableStateOf(s.riskPct.toString()) }
    var daily by remember { mutableStateOf(s.dailyLossPct.toString()) }
    var rr by remember { mutableStateOf(s.rr.toString()) }
    var maxTrades by remember { mutableStateOf(s.maxTrades.toString()) }
    var maxLosses by remember { mutableStateOf(s.maxLosses.toString()) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            SectionCard("Live data: Upstox") {
                Hint("Paste your Upstox token to get live NSE prices. Upstox offers a long-lived read-only Analytics Token for market data (generate it from your Upstox developer account). The normal daily access token also works but expires every day. This app only reads prices and never places orders.")
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    token, { token = it.trim() }, label = { Text("Upstox token") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
                )
                Hint("Stored only on this phone.")
                Text(state.status, fontSize = 12.sp, color = if (state.live) Green else Amber)
            }
        }
        item {
            SectionCard("Your trading rules", "These drive position sizing and the discipline warnings") {
                NumField("Trading capital (₹)", capital, { capital = it }, Modifier.fillMaxWidth())
                NumField("Risk per trade (% of capital)", risk, { risk = it }, Modifier.fillMaxWidth())
                NumField("Daily loss limit (% of capital)", daily, { daily = it }, Modifier.fillMaxWidth())
                NumField("Default reward:risk", rr, { rr = it }, Modifier.fillMaxWidth())
                NumField("Max trades per day", maxTrades, { maxTrades = it.filter(Char::isDigit) }, Modifier.fillMaxWidth())
                NumField("Stop after this many losses in a row", maxLosses, { maxLosses = it.filter(Char::isDigit) }, Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Button(onClick = {
                    vm.saveSettings(
                        Settings(
                            token = token,
                            capital = capital.num()?.takeIf { it > 0 } ?: s.capital,
                            riskPct = risk.num()?.takeIf { it > 0 } ?: s.riskPct,
                            dailyLossPct = daily.num()?.takeIf { it > 0 } ?: s.dailyLossPct,
                            rr = rr.num()?.takeIf { it > 0 } ?: s.rr,
                            maxTrades = maxTrades.toIntOrNull()?.takeIf { it > 0 } ?: s.maxTrades,
                            maxLosses = maxLosses.toIntOrNull()?.takeIf { it > 0 } ?: s.maxLosses,
                        ),
                    )
                }) { Text("Save") }
                Hint("The rules are advisory warnings. Only you can stop yourself from taking another trade.")
            }
        }
        item {
            Hint("Market Mind AI is an educational decision-support tool. Signals, plans and simulations are rule-based maths on recent prices, not predictions or advice. Trading, especially intraday and options, can lose money quickly.")
        }
    }
}
