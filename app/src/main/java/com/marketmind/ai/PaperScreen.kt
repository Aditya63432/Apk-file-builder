package com.marketmind.ai

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import java.time.Instant
import java.time.format.DateTimeFormatter
import kotlin.math.abs

@Composable
fun PaperPane(state: UiState, vm: TradeViewModel) {
    val s = state.settings
    val b = state.paper
    val ctx = LocalContext.current
    var confirmReset by remember { mutableStateOf(false) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.saveSettings(s.copy(paperAuto = true))
        else vm.toast("Notification permission denied. Allow it in Android settings to see paper trade alerts.")
    }
    fun enable() {
        val needs = Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (needs) permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) else vm.saveSettings(s.copy(paperAuto = true))
    }

    val eq = PaperEngine.equity(b, state.quotes)
    val unreal = eq - b.startCapital - b.realized
    val openIds = b.positions.map { it.id }.toSet()
    val groups = b.trades.groupBy { it.posId }.filterKeys { it !in openIds }.values.map { l ->
        Triple(l.sumOf { it.pnl }, l.first().risk, l.maxOf { it.closedAt })
    }
    val wins = groups.filter { it.first > 0 }
    val losses = groups.filter { it.first < 0 }
    val grossWin = wins.sumOf { it.first }
    val grossLoss = abs(losses.sumOf { it.first })
    val curve = b.trades.sortedBy { it.closedAt }.runningFold(0.0) { a, t -> a + t.pnl }
    var peak = 0.0
    var maxDd = 0.0
    for (v in curve) {
        if (v > peak) peak = v
        if (peak - v > maxDd) maxDd = peak - v
    }
    val rs = groups.filter { it.second > 0 }.map { it.first / it.second }
    val totalCost = b.trades.sumOf { it.cost }
    val fmt = DateTimeFormatter.ofPattern("dd MMM HH:mm")

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            SectionCard("Auto paper trader", "Virtual money. The app decides, you watch") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Let the app trade for me (paper only)", fontWeight = FontWeight.SemiBold)
                        Text("Buys and sells on live data using the A-grade setup rules. No real orders are ever sent.", fontSize = 12.sp, color = TextDim)
                    }
                    Switch(
                        checked = s.paperAuto,
                        onCheckedChange = { on -> if (on) enable() else vm.saveSettings(s.copy(paperAuto = false)) },
                    )
                }
                Spacer(Modifier.height(6.dp))
                when {
                    s.token.isBlank() -> Hint("It needs your Upstox token and live market data. In demo mode it cannot trade.", Red)
                    s.paperAuto -> Hint("Running in the background during market hours (9:30 to 15:00 for entries, square-off at 15:15). Set battery to Unrestricted so Android does not stop it.", Green)
                    else -> Hint("Turned off.")
                }
            }
        }
        item {
            SectionCard("Performance report", "Real numbers from your paper trades, after costs") {
                val pf = remember(b.trades) { PerfStats.of(b.trades) }
                if (pf == null) Hint("No closed trades yet. Numbers appear after the first exit.")
                else {
                    MetricGrid(
                        listOf(
                            Triple("Trades", "${pf.trades}", TextDim),
                            Triple("Win rate", "%.0f%%".format(pf.winRate), if (pf.winRate >= 50) Green else Amber),
                            Triple("Average win", money(pf.avgWin), Green),
                            Triple("Average loss", money(pf.avgLoss), Red),
                            Triple("Profit factor", pf.profitFactor?.let { "%.2f".format(it) } ?: "n/a", if ((pf.profitFactor ?: 0.0) >= 1.3) Green else Amber),
                            Triple("Per trade", signedMoney(pf.expectancy), pnlColor(pf.expectancy)),
                            Triple("Net P&L", signedMoney(pf.netPnl), pnlColor(pf.netPnl)),
                            Triple("Worst drop", money(pf.maxDrawdown), Red),
                        ),
                    )
                    Hint(
                        if (pf.trades < 50) "Only ${pf.trades} trades so far. Wait for 50 to 100 before trusting these numbers."
                        else "Profit factor above 1.3 and a drawdown you can live with are the signs to look for.",
                    )
                    pf.bestLabel?.let { Hint("Most profitable so far: $it") }
                }
            }
        }
        item {
            SectionCard("Paper account", "Started with ${money(b.startCapital)}") {
                MetricGrid(
                    listOf(
                        Triple("Equity now", money(eq), if (eq >= b.startCapital) Green else Red),
                        Triple("Total P&L", signedMoney(eq - b.startCapital), pnlColor(eq - b.startCapital)),
                        Triple("Realized (after costs)", signedMoney(b.realized), pnlColor(b.realized)),
                        Triple("Open (unrealized)", signedMoney(unreal), pnlColor(unreal)),
                    ),
                )
                if (curve.size >= 2) {
                    LineChart(curve, Modifier.fillMaxWidth().height(100.dp))
                    Hint("Realized P&L over time")
                }
            }
        }
        if (b.positions.isNotEmpty()) {
            item { Text("Open paper positions", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
            items(b.positions, key = { it.id }) { p ->
                val ltp = state.quotes[p.key]?.ltp
                val pnl = ltp?.let { (it - p.entry) * p.qty * (if (p.long) 1 else -1) } ?: 0.0
                val r = ltp?.let { (it - p.entry) * (if (p.long) 1 else -1) / p.perUnit } ?: 0.0
                AppCard(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(if (p.isOpt) "BUY ${p.label}  ${p.qty / p.lot} lot${if (p.qty / p.lot > 1) "s" else ""} (qty ${p.qty})" else "${if (p.long) "LONG" else "SHORT"} ${p.symbol} x${p.qty}", fontWeight = FontWeight.Bold)
                            Text("Entry %.2f  Stop %.2f  Target %.2f".format(p.entry, p.stop, p.target), fontSize = 12.sp, color = TextDim)
                            Text("Grade ${p.grade}, score ${p.score}${if (p.partial) ", half booked" else ""}", fontSize = 11.sp, color = TextDim)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(signedMoney(pnl), color = pnlColor(pnl), fontWeight = FontWeight.Bold)
                            Pill("%+.1fR".format(r), pnlColor(r))
                        }
                    }
                    TextButton(onClick = { vm.closePaperNow(p.id) }) { Text("Close now") }
                }
            }
        }
        if (groups.isNotEmpty()) {
            item {
                SectionCard("Scorecard (${groups.size} closed trades)", "Net of estimated costs and slippage") {
                    MetricGrid(
                        listOf(
                            Triple("Win rate", "%.0f%%".format(wins.size * 100.0 / groups.size), TextMain),
                            Triple("Profit factor", if (grossLoss > 0) "%.2f".format(grossWin / grossLoss) else "n/a", TextMain),
                            Triple("Expectancy per trade", signedMoney(groups.sumOf { it.first } / groups.size), pnlColor(groups.sumOf { it.first })),
                            Triple("Average R", if (rs.isNotEmpty()) "%+.2f R".format(rs.average()) else "n/a", TextMain),
                            Triple("Average win", if (wins.isNotEmpty()) money(grossWin / wins.size) else "n/a", Green),
                            Triple("Average loss", if (losses.isNotEmpty()) money(grossLoss / losses.size) else "n/a", Red),
                            Triple("Max drawdown", money(maxDd), Red),
                            Triple("Costs paid", money(totalCost), TextDim),
                        ),
                    )
                    val byReason = b.trades.groupBy { it.reason }.mapValues { (_, v) -> v.sumOf { it.pnl } to v.size }
                    Spacer(Modifier.height(6.dp))
                    Text("By exit reason", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    byReason.entries.sortedBy { it.value.first }.forEach { (why, v) ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                            Text("$why (${v.second})", Modifier.weight(1f), fontSize = 13.sp)
                            Text(signedMoney(v.first), color = pnlColor(v.first), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    if (groups.size < 30) {
                        Hint("Fewer than 30 trades is too few to judge. Let it run for a few weeks before trusting these numbers.", Amber)
                    }
                }
            }
        }
        if (b.log.isNotEmpty()) {
            item {
                SectionCard("Decision log", "What the app did and why") {
                    b.log.takeLast(20).reversed().forEach { Text(it, fontSize = 12.sp, modifier = Modifier.padding(vertical = 2.dp)) }
                }
            }
        }
        if (b.trades.isNotEmpty()) {
            item { Text("Closed paper trades", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
            items(b.trades.takeLast(30).reversed(), key = { it.id }) { t ->
                AppCard(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(if (t.kind == "OPT") "OPTION ${t.label} x${t.qty}" else "${if (t.long) "LONG" else "SHORT"} ${t.symbol} x${t.qty}", fontWeight = FontWeight.SemiBold)
                            Text("%.2f to %.2f  ${t.reason}".format(t.entry, t.exit), fontSize = 12.sp, color = TextDim)
                            Text(Instant.ofEpochMilli(t.closedAt).atZone(IST).format(fmt), fontSize = 11.sp, color = TextDim)
                        }
                        Text(signedMoney(t.pnl), color = pnlColor(t.pnl), fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        item {
            SectionCard("How it decides") {
                Hint("Entry: only grade-A setups with a signal score of 50 or more, and only if they agree with the Nifty and Bank Nifty trend. Entries run from 9:30 to 15:00 and at most 3 positions at once, one per stock, with a 45-minute wait before re-entering the same stock.")
                Hint("Options: when Nifty or Bank Nifty gives a grade-A signal, it buys one at-the-money call (bullish) or put (bearish) from the live Upstox option chain, in whole lots using the real lot size, from the nearest expiry at least a day away. It only buys options, never sells or writes them. The option stop and target are the index stop and target scaled by the option's delta, with the stop between 12% and 35% of the premium. No new option after 14:30.")
                Hint("Size: risks ${s.riskPct}% of paper equity per trade, with total position value capped at 3 times equity. Stop and target come from the trade plan (reward to risk ${s.rr}).")
                Hint("Exits: stop-loss, target, half booked at +1R with the stop moved to breakeven, trailing at +2R, an exit if the signal flips, and square-off at 15:15.")
                Hint("Your rules apply: max ${s.maxTrades} trades a day, stop after ${s.maxLosses} losses in a row, stop at a ${s.dailyLossPct}% daily loss.")
                Hint("Realism: fills are 0.02% worse than the live price and each round trip costs about 0.08% on shares. Options fill 0.5% worse than the ask, with flat brokerage, STT and GST estimated per trade. Prices are checked every 15 seconds, so a stop can fill beyond its level. Real fills, queues and gaps will still differ.", Amber)
                Hint("Paper results do not guarantee real results. This is a way to test the rules with no money at risk.")
                Spacer(Modifier.height(6.dp))
                OutlinedButton(onClick = { confirmReset = true }) { Text("Reset paper account") }
            }
        }
    }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            containerColor = CardHigh,
            title = { Text("Reset paper account?") },
            text = { Text("This deletes all paper positions, trades and the log, and restarts with ${money(s.capital)}. It cannot be undone.") },
            confirmButton = { TextButton(onClick = { vm.resetPaper(); confirmReset = false }) { Text("Reset") } },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Cancel") } },
        )
    }
}
