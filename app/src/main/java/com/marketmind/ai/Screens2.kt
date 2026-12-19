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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.abs

// =====================================================================
// RISK
// =====================================================================
@Composable
fun RiskScreen(state: UiState, vm: TradeViewModel) {
    val st = state.settings
    var option by rememberSaveable { mutableStateOf(false) }
    var long by rememberSaveable { mutableStateOf(true) }
    var isCall by rememberSaveable { mutableStateOf(true) }
    var entry by rememberSaveable { mutableStateOf("") }
    var stop by rememberSaveable { mutableStateOf("") }
    var rr by rememberSaveable { mutableStateOf(st.rr.toString()) }
    var lot by rememberSaveable { mutableStateOf("75") }
    var delta by rememberSaveable { mutableStateOf("0.5") }
    var underlying by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(state.prefill) {
        state.prefill?.let {
            option = false
            entry = "%.2f".format(it.entry)
            stop = "%.2f".format(it.stop)
            long = it.long
            vm.setPrefill(null)
        }
    }

    val e = entry.num()
    val s = stop.num()
    val r = rr.num() ?: st.rr
    val lotSize = if (option) (lot.num()?.toInt() ?: 1).coerceAtLeast(1) else 1
    val plan = if (e != null && s != null) {
        Analysis.plan(st.capital, st.riskPct, e, s, r, if (option) true else long, lotSize)
    } else null

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            SectionCard("Position size and risk") {
                Text(
                    "Capital ${money(st.capital)}, risk ${st.riskPct}% per trade = ${money(st.capital * st.riskPct / 100)} max loss. Change in More > Settings.",
                    fontSize = 12.sp, color = Color.Gray,
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !option, onClick = { option = false }, label = { Text("Stock") })
                    FilterChip(selected = option, onClick = { option = true }, label = { Text("Option buying") })
                }
                if (!option) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = long, onClick = { long = true }, label = { Text("LONG") })
                        FilterChip(selected = !long, onClick = { long = false }, label = { Text("SHORT") })
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = isCall, onClick = { isCall = true }, label = { Text("CALL (CE)") })
                        FilterChip(selected = !isCall, onClick = { isCall = false }, label = { Text("PUT (PE)") })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumField(if (option) "Premium entry" else "Entry price", entry, { entry = it }, Modifier.weight(1f))
                    NumField(if (option) "Premium stop" else "Stop-loss", stop, { stop = it }, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumField("Reward:Risk", rr, { rr = it }, Modifier.weight(1f))
                    if (option) NumField("Lot size", lot, { lot = it }, Modifier.weight(1f))
                }
                if (option) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        NumField("Delta (0 to 1)", delta, { delta = it }, Modifier.weight(1f))
                        NumField("Underlying price", underlying, { underlying = it }, Modifier.weight(1f))
                    }
                    Text("Lot sizes are set by NSE and change from time to time. Check the current lot size for your index before trading.", fontSize = 11.sp, color = Color.Gray)
                }
            }
        }
        if (plan != null) {
            item {
                SectionCard("Result") {
                    Spacer(Modifier.height(6.dp))
                    if (plan.qty > 0) {
                        if (option) Text("Buy ${plan.lots} lot(s) = ${plan.qty} qty", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        else Text("Buy/Sell ${plan.qty} shares", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    } else Text("Size is 0 with these numbers", fontWeight = FontWeight.Bold, color = Red)
                    Text("Max loss if stop hits: ${money(plan.riskAmount)}", color = Red, fontSize = 13.sp)
                    Text("Target ${"%.2f".format(plan.target)}  Reward ${money(plan.rewardAmount)}", color = Green, fontSize = 13.sp)
                    Text("Capital used ${money(plan.capitalUsed)}", fontSize = 13.sp)
                    plan.warnings.forEach { Text("⚠ $it", fontSize = 13.sp, color = Amber) }
                }
            }
            if (plan.qty > 0 && e != null && s != null) {
                item {
                    SectionCard("What if price moves?") {
                        Spacer(Modifier.height(6.dp))
                        if (!option) {
                            Analysis.scenarioMoves().forEach { pct ->
                                val price = e * (1 + pct / 100)
                                var pnl = (price - e) * plan.qty * (if (long) 1 else -1)
                                val stopped = if (long) price <= s else price >= s
                                if (stopped) pnl = -plan.riskAmount
                                ScenarioRow("%+.1f%%".format(pct), "₹%.2f".format(price), pnl, if (stopped) "stop hit" else "")
                            }
                        } else {
                            val und = underlying.num() ?: state.quotes[INDICES[0].key]?.ltp ?: 0.0
                            val d = (delta.num() ?: 0.5).coerceIn(0.0, 1.0)
                            if (und <= 0.0) {
                                Text("Enter the underlying price to see option scenarios.", fontSize = 12.sp, color = Color.Gray)
                            } else {
                                listOf(-0.6, -0.3, -0.15, 0.0, 0.15, 0.3, 0.6).forEach { pct ->
                                    val pts = und * pct / 100
                                    val newPrem = (e + d * pts * (if (isCall) 1 else -1)).coerceAtLeast(0.0)
                                    val stopped = newPrem <= s
                                    val pnl = if (stopped) (s - e) * plan.qty else (newPrem - e) * plan.qty
                                    ScenarioRow("%+.2f%% (%+.0f pts)".format(pct, pts), "prem %.2f".format(newPrem), pnl, if (stopped) "stop hit" else "")
                                }
                                Text(
                                    "Approximation using a fixed delta. Real premiums also change with time decay, volatility and gamma, so actual results will differ.",
                                    fontSize = 11.sp, color = Color.Gray,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ScenarioRow(move: String, price: String, pnl: Double, note: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(move, Modifier.weight(1.2f), fontSize = 13.sp)
        Text(price, Modifier.weight(1f), fontSize = 13.sp, color = Color.Gray)
        Text("${if (pnl >= 0) "+" else "-"}${money(abs(pnl))}", Modifier.weight(1f), color = pnlColor(pnl), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        Text(note, fontSize = 11.sp, color = Amber)
    }
}

// =====================================================================
// JOURNAL
// =====================================================================
private val EMOTIONS = listOf("Calm", "Confident", "FOMO", "Revenge", "Fear", "Bored")

@Composable
fun JournalScreen(state: UiState, vm: TradeViewModel) {
    var symbol by rememberSaveable { mutableStateOf("") }
    var side by rememberSaveable { mutableStateOf("LONG") }
    var qty by rememberSaveable { mutableStateOf("") }
    var entry by rememberSaveable { mutableStateOf("") }
    var exit by rememberSaveable { mutableStateOf("") }
    var emotion by rememberSaveable { mutableStateOf("Calm") }
    var note by rememberSaveable { mutableStateOf("") }

    val j = state.journal
    val today = vm.todayPnl()
    val limit = state.settings.capital * state.settings.dailyLossPct / 100
    val wins = j.filter { it.pnl > 0 }
    val losses = j.filter { it.pnl < 0 }
    val grossWin = wins.sumOf { it.pnl }
    val grossLoss = abs(losses.sumOf { it.pnl })
    val fmt = DateTimeFormatter.ofPattern("dd MMM HH:mm")

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            SectionCard("Today") {
                Spacer(Modifier.height(4.dp))
                Text("P&L ${if (today >= 0) "+" else "-"}${money(abs(today))}", color = pnlColor(today), fontWeight = FontWeight.Bold, fontSize = 20.sp)
                Text("Daily loss limit ${money(limit)} (${state.settings.dailyLossPct}% of capital)", fontSize = 12.sp, color = Color.Gray)
                if (today <= -limit) Text("Limit reached. Stop trading for the day.", color = Red, fontWeight = FontWeight.Bold)
                else if (today <= -limit * 0.7) Text("You have used over 70% of your daily loss limit. Slow down.", color = Amber)
            }
        }
        if (j.isNotEmpty()) {
            item {
                SectionCard("Your stats (${j.size} trades)") {
                    Spacer(Modifier.height(4.dp))
                    Text("Win rate %.0f%%   Total P&L ${money(j.sumOf { it.pnl })}".format(wins.size * 100.0 / j.size), fontSize = 13.sp)
                    if (wins.isNotEmpty()) Text("Average win ${money(grossWin / wins.size)}", fontSize = 13.sp, color = Green)
                    if (losses.isNotEmpty()) Text("Average loss ${money(grossLoss / losses.size)}", fontSize = 13.sp, color = Red)
                    if (grossLoss > 0) Text("Profit factor %.2f (above 1 means profitable)".format(grossWin / grossLoss), fontSize = 13.sp)
                    val byEmotion = j.filter { it.emotion.isNotBlank() }.groupBy { it.emotion }.mapValues { (_, v) -> v.sumOf { it.pnl } }
                    val worst = byEmotion.minByOrNull { it.value }
                    if (worst != null && worst.value < 0) {
                        Spacer(Modifier.height(6.dp))
                        Text("Pattern: your worst results come when you trade feeling ${worst.key} (${money(worst.value)} total).", fontSize = 13.sp, color = Amber)
                    }
                }
            }
        }
        item {
            SectionCard("Log a closed trade") {
                OutlinedTextField(symbol, { symbol = it }, label = { Text("Symbol / option name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = side == "LONG", onClick = { side = "LONG" }, label = { Text("LONG") })
                    FilterChip(selected = side == "SHORT", onClick = { side = "SHORT" }, label = { Text("SHORT") })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumField("Qty", qty, { qty = it.filter(Char::isDigit) }, Modifier.weight(1f))
                    NumField("Entry", entry, { entry = it }, Modifier.weight(1f))
                    NumField("Exit", exit, { exit = it }, Modifier.weight(1f))
                }
                Text("How did you feel?", fontSize = 12.sp, color = Color.Gray)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(EMOTIONS) { em -> FilterChip(selected = emotion == em, onClick = { emotion = em }, label = { Text(em) }) }
                }
                OutlinedTextField(note, { note = it }, label = { Text("Note: why you took it, what you learned") }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Button(onClick = {
                    vm.addTrade(symbol, side, qty.toIntOrNull() ?: 0, entry.num() ?: 0.0, exit.num() ?: 0.0, emotion, note)
                    if ((qty.toIntOrNull() ?: 0) > 0 && symbol.isNotBlank()) { symbol = ""; qty = ""; entry = ""; exit = ""; note = "" }
                }) { Text("Save trade") }
            }
        }
        items(j, key = { it.id }) { t ->
            Card(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${t.symbol}  ${t.side}  x${t.qty}", fontWeight = FontWeight.SemiBold)
                        Text("%.2f to %.2f  ${t.emotion}".format(t.entry, t.exit), fontSize = 12.sp, color = Color.Gray)
                        Text(ZonedDateTime.ofInstant(Instant.ofEpochMilli(t.time), IST).format(fmt), fontSize = 11.sp, color = Color.Gray)
                        if (t.note.isNotBlank()) Text(t.note, fontSize = 12.sp)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("${if (t.pnl >= 0) "+" else "-"}${money(abs(t.pnl))}", color = pnlColor(t.pnl), fontWeight = FontWeight.Bold)
                        TextButton(onClick = { vm.deleteTrade(t.id) }) { Text("Delete", fontSize = 11.sp) }
                    }
                }
            }
        }
    }
}

// =====================================================================
// MORE: alerts, news, settings
// =====================================================================
@Composable
fun MoreScreen(state: UiState, vm: TradeViewModel) {
    var sub by rememberSaveable { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = sub) {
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
            SectionCard("New price alert") {
                Text("Alerts are checked every 5 seconds while the app is open. They do not run when the app is closed.", fontSize = 11.sp, color = Color.Gray)
                Spacer(Modifier.height(6.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(vm.allInstruments(), key = { it.key }) { i ->
                        FilterChip(selected = picked.key == i.key, onClick = { picked = i }, label = { Text(i.symbol) })
                    }
                }
                state.quotes[picked.key]?.let { Text("Now ${money(it.ltp)}", fontSize = 12.sp) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = above, onClick = { above = true }, label = { Text("Goes above") })
                    FilterChip(selected = !above, onClick = { above = false }, label = { Text("Falls below") })
                }
                NumField("Price", price, { price = it }, Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                Button(onClick = { vm.addAlert(picked, above, price.num() ?: 0.0); price = "" }) { Text("Add alert") }
            }
        }
        items(state.alerts, key = { it.id }) { a ->
            Card(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${a.symbol} ${if (a.above) "above" else "below"} ${money(a.price)}", fontWeight = FontWeight.SemiBold)
                        Text(if (a.triggered) "Triggered" else "Waiting", fontSize = 12.sp, color = if (a.triggered) Green else Color.Gray)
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
            Text("Tone tags come from a simple keyword check on the headline and are only a rough hint.", fontSize = 11.sp, color = Color.Gray)
            state.newsError?.let { Text("Could not load news: $it", color = Red, fontSize = 12.sp) }
        }
        items(state.news) { n ->
            val c = when (n.tone) { "Positive" -> Green; "Negative" -> Red; "Mixed" -> Amber; else -> Color.Gray }
            Card(Modifier.fillMaxWidth().clickable { if (n.link.isNotBlank()) uri.openUri(n.link) }) {
                Column(Modifier.padding(14.dp)) {
                    Text(n.title, fontSize = 14.sp)
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Tag(n.tone, c)
                        Text("${n.source}  ${n.time}", fontSize = 11.sp, color = Color.Gray)
                    }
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

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            SectionCard("Live data: Upstox") {
                Text(
                    "Paste your Upstox access token to get live NSE prices. Upstox offers a long-lived read-only Analytics Token for market data (generate it from your Upstox developer account). The normal daily access token also works but expires every day. This app only reads prices and never places orders.",
                    fontSize = 12.sp, color = Color.Gray,
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    token, { token = it.trim() }, label = { Text("Upstox token") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
                )
                Text("Stored only on this phone.", fontSize = 11.sp, color = Color.Gray)
                Text(state.status, fontSize = 12.sp, color = if (state.live) Green else Amber)
            }
        }
        item {
            SectionCard("Your trading rules") {
                NumField("Trading capital (₹)", capital, { capital = it }, Modifier.fillMaxWidth())
                NumField("Risk per trade (% of capital)", risk, { risk = it }, Modifier.fillMaxWidth())
                NumField("Daily loss limit (% of capital)", daily, { daily = it }, Modifier.fillMaxWidth())
                NumField("Default reward:risk", rr, { rr = it }, Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Button(onClick = {
                    vm.saveSettings(
                        Settings(
                            token = token,
                            capital = capital.num()?.takeIf { it > 0 } ?: s.capital,
                            riskPct = risk.num()?.takeIf { it > 0 } ?: s.riskPct,
                            dailyLossPct = daily.num()?.takeIf { it > 0 } ?: s.dailyLossPct,
                            rr = rr.num()?.takeIf { it > 0 } ?: s.rr,
                        ),
                    )
                }) { Text("Save") }
            }
        }
        item {
            Text(
                "Market Mind AI is an educational decision-support tool. Signals and simulations are rule-based maths on recent prices, not predictions or advice. Trading, especially intraday and options, can lose money quickly.",
                fontSize = 11.sp, color = Color.Gray,
            )
        }
    }
}
