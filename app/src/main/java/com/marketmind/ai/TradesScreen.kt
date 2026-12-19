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
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.abs

private val EMOTIONS = listOf("Calm", "Confident", "FOMO", "Revenge", "Fear", "Bored")

@Composable
fun TradesScreen(state: UiState, vm: TradeViewModel, sub: Int, onSub: (Int) -> Unit) {
    Column(Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = sub, containerColor = BgDark, contentColor = Green) {
            listOf("Open (${state.positions.size})", "Journal", "Size", "Paper").forEachIndexed { i, t ->
                Tab(selected = sub == i, onClick = { onSub(i) }, text = { Text(t) })
            }
        }
        when (sub) {
            0 -> OpenPane(state, vm)
            1 -> JournalPane(state, vm)
            2 -> SizePane(state, vm)
            else -> PaperPane(state, vm)
        }
    }
}

// =====================================================================
// OPEN POSITIONS
// =====================================================================
@Composable
fun OpenPane(state: UiState, vm: TradeViewModel) {
    var closing by remember { mutableStateOf<Position?>(null) }
    var adding by remember { mutableStateOf(false) }
    val total = state.positions.sumOf { p -> state.quotes[p.key]?.ltp?.let { p.pnl(it) } ?: 0.0 }
    val atRisk = state.positions.sumOf { it.risk }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            SectionCard("Live positions", "Monitored here. Orders are placed in your broker app") {
                MetricGrid(
                    listOf(
                        Triple("Open P&L", signedMoney(total), pnlColor(total)),
                        Triple("Capital at risk", money(atRisk), if (atRisk > state.settings.capital * state.settings.riskPct / 100 * 2) Amber else TextMain),
                    ),
                )
                Spacer(Modifier.height(6.dp))
                Button(onClick = { adding = true }) { Text("+ Track a position") }
            }
        }
        if (state.positions.isEmpty()) {
            item { Hint("No open positions. Use \"Track this trade\" on the Analyze tab, or add one manually.") }
        }
        items(state.positions, key = { it.id }) { p ->
            val ltp = state.quotes[p.key]?.ltp
            val pnl = ltp?.let { p.pnl(it) } ?: 0.0
            val r = ltp?.let { p.rNow(it) } ?: 0.0
            val span = if (p.long) p.target - p.stop else p.stop - p.target
            val prog = if (ltp == null || span <= 0) 0f else (if (p.long) (ltp - p.stop) / span else (p.stop - ltp) / span).toFloat().coerceIn(0f, 1f)
            AppCard(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${p.symbol}  ${p.side}  x${p.qty}", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text("Entry %.2f   Stop %.2f   Target %.2f".format(p.entry, p.stop, p.target), fontSize = 12.sp, color = TextDim)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(signedMoney(pnl), fontWeight = FontWeight.Bold, color = pnlColor(pnl), fontSize = 16.sp)
                        Pill("%+.1fR".format(r), pnlColor(r))
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("Now ${ltp?.let { "%.2f".format(it) } ?: "--"}   (stop on the left, target on the right)", fontSize = 11.sp, color = TextDim)
                LinearProgressIndicator(
                    progress = { prog }, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    color = pnlColor(r), trackColor = LineDark,
                )
                Hint(
                    when {
                        r >= 2.0 -> "+2R or better: trail your stop behind the 1-minute EMA 21 or last swing and let the winner run."
                        r >= 1.0 -> "+1R: book half and move the stop to breakeven."
                        r <= -0.8 -> "Close to your stop. Respect it. Do not widen it."
                        else -> "Stay with the plan. Do not move the stop further away."
                    },
                    if (r <= -0.8) Red else TextDim,
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { closing = p }) { Text("Close") }
                    OutlinedButton(
                        enabled = if (p.long) p.stop < p.entry else p.stop > p.entry,
                        onClick = { vm.moveStopToBreakeven(p.id) },
                    ) { Text("Stop to entry") }
                    TextButton(onClick = { vm.removePosition(p.id) }) { Text("Discard") }
                }
            }
        }
    }

    closing?.let { p ->
        ClosePositionDialog(
            p, state.quotes[p.key]?.ltp ?: p.entry,
            onDismiss = { closing = null },
            onClose = { exit, emo, note -> vm.closePosition(p.id, exit, emo, note); closing = null },
        )
    }
    if (adding) {
        AddPositionDialog(vm.allInstruments(), state.quotes, state.settings,
            onDismiss = { adding = false },
            onAdd = { inst, long, qty, e, s, t -> vm.openPosition(inst, long, qty, e, s, t); adding = false })
    }
}

@Composable
fun ClosePositionDialog(p: Position, ltp: Double, onDismiss: () -> Unit, onClose: (Double, String, String) -> Unit) {
    var exit by remember { mutableStateOf("%.2f".format(ltp)) }
    var emotion by remember { mutableStateOf("Calm") }
    var note by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CardHigh,
        title = { Text("Close ${p.symbol}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                NumField("Exit price", exit, { exit = it }, Modifier.fillMaxWidth())
                Hint("How did you feel during this trade?")
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(EMOTIONS) { e -> Chip(e, emotion == e, { emotion = e }) }
                }
                OutlinedTextField(note, { note = it }, label = { Text("What did you learn?") }, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { TextButton(onClick = { onClose(exit.num() ?: ltp, emotion, note) }) { Text("Save to journal") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun AddPositionDialog(
    instruments: List<Instrument>,
    quotes: Map<String, Quote>,
    st: Settings,
    onDismiss: () -> Unit,
    onAdd: (Instrument, Boolean, Int, Double, Double, Double) -> Unit,
) {
    var inst by remember { mutableStateOf(instruments.first()) }
    var long by remember { mutableStateOf(true) }
    var qty by remember { mutableStateOf("") }
    var entry by remember { mutableStateOf(quotes[inst.key]?.ltp?.let { "%.2f".format(it) } ?: "") }
    var stop by remember { mutableStateOf("") }
    var target by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CardHigh,
        title = { Text("Track a position") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(instruments, key = { it.key }) { i ->
                        Chip(i.symbol, inst.key == i.key, { inst = i; quotes[i.key]?.ltp?.let { entry = "%.2f".format(it) } })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip("LONG", long, { long = true }, Green)
                    Chip("SHORT", !long, { long = false }, Red)
                }
                NumField("Quantity", qty, { qty = it.filter(Char::isDigit) }, Modifier.fillMaxWidth())
                NumField("Entry price", entry, { entry = it }, Modifier.fillMaxWidth())
                NumField("Stop-loss", stop, { stop = it }, Modifier.fillMaxWidth())
                NumField("Target (blank = ${st.rr}R)", target, { target = it }, Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val e = entry.num() ?: 0.0
                val s = stop.num() ?: 0.0
                val t = target.num() ?: (if (long) e + (e - s) * st.rr else e - (s - e) * st.rr)
                onAdd(inst, long, qty.toIntOrNull() ?: 0, e, s, t)
            }) { Text("Track") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

// =====================================================================
// JOURNAL
// =====================================================================
@Composable
fun JournalPane(state: UiState, vm: TradeViewModel) {
    var symbol by rememberSaveable { mutableStateOf("") }
    var side by rememberSaveable { mutableStateOf("LONG") }
    var qty by rememberSaveable { mutableStateOf("") }
    var entry by rememberSaveable { mutableStateOf("") }
    var exit by rememberSaveable { mutableStateOf("") }
    var emotion by rememberSaveable { mutableStateOf("Calm") }
    var note by rememberSaveable { mutableStateOf("") }

    val j = state.journal
    val disc = vm.discipline()
    val wins = j.filter { it.pnl > 0 }
    val losses = j.filter { it.pnl < 0 }
    val grossWin = wins.sumOf { it.pnl }
    val grossLoss = abs(losses.sumOf { it.pnl })
    val curve = j.sortedBy { it.time }.runningFold(0.0) { acc, t -> acc + t.pnl }
    var peak = 0.0
    var maxDd = 0.0
    for (v in curve) {
        if (v > peak) peak = v
        if (peak - v > maxDd) maxDd = peak - v
    }
    val rs = j.mapNotNull { it.rMultiple }
    val fmt = DateTimeFormatter.ofPattern("dd MMM HH:mm")

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            SectionCard("Today", "Your rules: ${disc.maxTrades} trades, ${disc.maxLosses} losses in a row, ${money(disc.limit)} daily loss") {
                MetricGrid(
                    listOf(
                        Triple("P&L today", signedMoney(disc.pnlToday), pnlColor(disc.pnlToday)),
                        Triple("Trades", "${disc.tradesToday} / ${disc.maxTrades}", if (disc.tradesToday >= disc.maxTrades) Red else TextMain),
                        Triple("Loss streak", "${disc.lossStreak}", if (disc.lossStreak >= disc.maxLosses) Red else TextMain),
                        Triple("Daily limit used", "%.0f%%".format(if (disc.limit > 0) (-disc.pnlToday / disc.limit * 100).coerceAtLeast(0.0) else 0.0), TextMain),
                    ),
                )
                disc.reason?.let { Text(it, color = Red, fontWeight = FontWeight.Bold, fontSize = 13.sp) }
            }
        }
        if (j.isNotEmpty()) {
            item {
                SectionCard("Performance (${j.size} trades)", "Judge yourself on expectancy and discipline, not single trades") {
                    LineChart(curve, Modifier.fillMaxWidth().height(110.dp))
                    Hint("Equity curve: cumulative profit and loss across all logged trades")
                    Spacer(Modifier.height(6.dp))
                    MetricGrid(
                        listOf(
                            Triple("Total P&L", signedMoney(j.sumOf { it.pnl }), pnlColor(j.sumOf { it.pnl })),
                            Triple("Win rate", "%.0f%%".format(wins.size * 100.0 / j.size), TextMain),
                            Triple("Expectancy per trade", signedMoney(j.sumOf { it.pnl } / j.size), pnlColor(j.sumOf { it.pnl })),
                            Triple("Profit factor", if (grossLoss > 0) "%.2f".format(grossWin / grossLoss) else "n/a", TextMain),
                            Triple("Average win", if (wins.isNotEmpty()) money(grossWin / wins.size) else "n/a", Green),
                            Triple("Average loss", if (losses.isNotEmpty()) money(grossLoss / losses.size) else "n/a", Red),
                            Triple("Max drawdown", money(maxDd), Red),
                            Triple("Average R", if (rs.isNotEmpty()) "%+.2f R".format(rs.average()) else "n/a (log via Track)", TextMain),
                        ),
                    )
                    val byEmotion = j.filter { it.emotion.isNotBlank() }.groupBy { it.emotion }
                        .mapValues { (_, v) -> v.sumOf { it.pnl } to v.size }
                    if (byEmotion.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text("By emotion", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        byEmotion.entries.sortedBy { it.value.first }.forEach { (emo, v) ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                                Text("$emo (${v.second})", Modifier.weight(1f), fontSize = 13.sp)
                                Text(signedMoney(v.first), color = pnlColor(v.first), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        val worst = byEmotion.entries.minByOrNull { it.value.first }
                        if (worst != null && worst.value.first < 0) {
                            Hint("Pattern: your worst results come when you trade feeling ${worst.key}. Make that feeling a signal to stop.", Amber)
                        }
                    }
                }
            }
        }
        item {
            SectionCard("Log a closed trade") {
                OutlinedTextField(symbol, { symbol = it }, label = { Text("Symbol / option name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip("LONG", side == "LONG", { side = "LONG" }, Green)
                    Chip("SHORT", side == "SHORT", { side = "SHORT" }, Red)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumField("Qty", qty, { qty = it.filter(Char::isDigit) }, Modifier.weight(1f))
                    NumField("Entry", entry, { entry = it }, Modifier.weight(1f))
                    NumField("Exit", exit, { exit = it }, Modifier.weight(1f))
                }
                Hint("How did you feel?")
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(EMOTIONS) { em -> Chip(em, emotion == em, { emotion = em }) }
                }
                OutlinedTextField(note, { note = it }, label = { Text("Why you took it, what you learned") }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Button(onClick = {
                    vm.addTrade(symbol, side, qty.toIntOrNull() ?: 0, entry.num() ?: 0.0, exit.num() ?: 0.0, emotion, note)
                    if ((qty.toIntOrNull() ?: 0) > 0 && symbol.isNotBlank()) { symbol = ""; qty = ""; entry = ""; exit = ""; note = "" }
                }) { Text("Save trade") }
            }
        }
        items(j, key = { it.id }) { t ->
            AppCard(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${t.symbol}  ${t.side}  x${t.qty}", fontWeight = FontWeight.SemiBold)
                        Text("%.2f to %.2f  ${t.emotion}".format(t.entry, t.exit), fontSize = 12.sp, color = TextDim)
                        Text(ZonedDateTime.ofInstant(Instant.ofEpochMilli(t.time), IST).format(fmt), fontSize = 11.sp, color = TextDim)
                        if (t.note.isNotBlank()) Text(t.note, fontSize = 12.sp)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(signedMoney(t.pnl), color = pnlColor(t.pnl), fontWeight = FontWeight.Bold)
                        t.rMultiple?.let { Pill("%+.1fR".format(it), pnlColor(it)) }
                        TextButton(onClick = { vm.deleteTrade(t.id) }) { Text("Delete", fontSize = 11.sp) }
                    }
                }
            }
        }
    }
}

// =====================================================================
// POSITION SIZE CALCULATOR
// =====================================================================
@Composable
fun SizePane(state: UiState, vm: TradeViewModel) {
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
    val plan = if (e != null && s != null) Analysis.plan(st.capital, st.riskPct, e, s, r, if (option) true else long, lotSize) else null

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            SectionCard(
                "Position size and risk",
                "Capital ${money(st.capital)}, risk ${st.riskPct}% = ${money(st.capital * st.riskPct / 100)} max loss per trade",
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip("Stock", !option, { option = false }, Blue)
                    Chip("Option buying", option, { option = true }, Blue)
                }
                if (!option) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Chip("LONG", long, { long = true }, Green)
                        Chip("SHORT", !long, { long = false }, Red)
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Chip("CALL (CE)", isCall, { isCall = true }, Green)
                        Chip("PUT (PE)", !isCall, { isCall = false }, Red)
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
                    Hint("Lot sizes are set by NSE and change from time to time. For full option pricing use the Options tab.")
                }
            }
        }
        if (plan != null) {
            item {
                SectionCard("Result") {
                    if (plan.qty > 0) {
                        Text(
                            if (option) "Buy ${plan.lots} lot(s) = ${plan.qty} qty" else "${plan.qty} shares",
                            fontWeight = FontWeight.Bold, fontSize = 20.sp,
                        )
                    } else Text("Size is 0 with these numbers", fontWeight = FontWeight.Bold, color = Red)
                    Text("Max loss if stop hits: ${money(plan.riskAmount)}", color = Red, fontSize = 13.sp)
                    Text("Target ${"%.2f".format(plan.target)}   Reward ${money(plan.rewardAmount)}", color = Green, fontSize = 13.sp)
                    Text("Capital used ${money(plan.capitalUsed)}", fontSize = 13.sp)
                    plan.warnings.forEach { Hint("⚠ $it", Amber) }
                }
            }
            if (plan.qty > 0 && e != null && s != null) {
                item {
                    SectionCard("What if price moves?") {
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
                                Hint("Enter the underlying price to see option scenarios.")
                            } else {
                                listOf(-0.6, -0.3, -0.15, 0.0, 0.15, 0.3, 0.6).forEach { pct ->
                                    val pts = und * pct / 100
                                    val newPrem = (e + d * pts * (if (isCall) 1 else -1)).coerceAtLeast(0.0)
                                    val stopped = newPrem <= s
                                    val pnl = if (stopped) (s - e) * plan.qty else (newPrem - e) * plan.qty
                                    ScenarioRow("%+.2f%% (%+.0f pts)".format(pct, pts), "prem %.2f".format(newPrem), pnl, if (stopped) "stop hit" else "")
                                }
                                Hint("Approximation with a fixed delta. Real premiums also change with time decay and volatility.")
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
        Text(price, Modifier.weight(1f), fontSize = 13.sp, color = TextDim)
        Text(signedMoney(pnl), Modifier.weight(1f), color = pnlColor(pnl), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        Text(note, fontSize = 11.sp, color = Amber)
    }
}
