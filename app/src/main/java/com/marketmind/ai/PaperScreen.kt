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
import androidx.compose.runtime.saveable.rememberSaveable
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
    var acct by rememberSaveable { mutableStateOf(MAIN) }
    val b = if (acct == FNO) state.paperFno else state.paper
    val startCap = if (acct == FNO) s.fnoCapital else s.capital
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
                        Text("Buys and sells on live data when a setup reaches your minimum score of ${s.minScore}. No real orders are ever sent.", fontSize = 12.sp, color = TextDim)
                    }
                    Switch(
                        checked = s.paperAuto,
                        onCheckedChange = { on -> if (on) enable() else vm.saveSettings(s.copy(paperAuto = false)) },
                    )
                }
                Spacer(Modifier.height(6.dp))
                when {
                    s.token.isBlank() -> Hint("It needs a FYERS or Upstox login and live market data. In demo mode it cannot trade.", Red)
                    s.paperAuto -> Hint("Running in the background during market hours (9:30 to 15:00 for entries, square-off at 15:15). Set battery to Unrestricted so Android does not stop it.", Green)
                    else -> Hint("Turned off.")
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("Stocks account", acct == MAIN, { acct = MAIN })
                Chip("Futures & options account", acct == FNO, { acct = FNO })
            }
            if (acct == FNO && !s.fnoAccount) Hint("This account is switched off in More > Settings.", Amber)
        }
        item {
            val rs = remember(b, state.lastUpdate) { RiskEngine.state(b, s, state.quotes, java.time.ZonedDateTime.now(IST)) }
            SectionCard("Risk today", if (rs.blocked == null) "New trades are allowed" else "New trades are stopped: ${rs.blocked}") {
                MetricGrid(
                    listOf(
                        Triple("Booked today", signedMoney(rs.dayPnl), pnlColor(rs.dayPnl)),
                        Triple("Open now", signedMoney(rs.openPnl), pnlColor(rs.openPnl)),
                        Triple("Trades today", "${rs.entriesToday} of ${s.maxTrades}", TextMain),
                        Triple("Losses in a row", "${rs.streak} of ${s.maxLosses}", TextMain),
                        Triple("Open positions", "${rs.openCount} of ${s.maxOpen}", TextMain),
                        Triple("Free virtual money", money(rs.free), TextMain),
                    ),
                )
            }
        }
        item {
            SectionCard("Performance report", "Real numbers from your paper trades, after costs") {
                val pf = remember(b) { PerfStats.of(b.trades, openIds) }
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
                            Text((if (p.total > 0) "Score ${p.total}, ${p.strategy.lowercase()}" else "Grade ${p.grade}, score ${p.score}") + if (p.partial) ", half booked" else "", fontSize = 11.sp, color = TextDim)
                            if (p.lastAt > 0 && System.currentTimeMillis() - p.lastAt > 3 * 60_000 && ltp == null) Text("No live price. The stop is not being checked.", fontSize = 11.sp, color = Red)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(signedMoney(pnl), color = pnlColor(pnl), fontWeight = FontWeight.Bold)
                            Pill("%+.1fR".format(r), pnlColor(r))
                        }
                    }
                    if (p.total > 0) {
                        val dir = if (p.long) 1 else -1
                        Text("Target 1 %.2f, target 2 %.2f. Risk ${money(p.perUnit * p.initQty)}, reward %.1f times the risk after costs.".format(p.entry + dir * p.perUnit, p.target, p.rr), fontSize = 12.sp)
                        if (p.note.isNotBlank()) Text("Why: ${p.note}", fontSize = 12.sp, color = TextDim)
                        if (p.invalidIf.isNotBlank()) Text("Wrong if: ${p.invalidIf}", fontSize = 12.sp, color = TextDim)
                    }
                    TextButton(onClick = { vm.closePaperNow(p.id, acct) }) { Text("Close now") }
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
                    b.log.takeLast(30).reversed().forEach { Text(it, fontSize = 12.sp, modifier = Modifier.padding(vertical = 2.dp)) }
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
        item { RejectsCard(state.rejects) }
        item { LearningCards(state, vm) }
        item {
            SectionCard("How it decides") {
                Hint("Entry: every index and watchlist stock is scored out of 100 about once a minute. A trade needs at least ${s.minScore} points, fresh prices, agreement with the index trend for stocks, and a reward of ${s.minRR} times the risk after costs. Entries run from 9:30 to 15:00, one new trade at a time, with a 45-minute wait before trading the same name again.")
                Hint("Choice: for each setup that passes, the app prices the stock, the option and the future where they exist, drops anything with wide or missing quotes, and takes the best one. Options are only bought, never sold, and not after 14:30. Futures need a FYERS login, and their margin is an estimate.")
                Hint("Size: risks ${s.riskPct}% of the account per trade, in whole lots, and never more than the free virtual money.")
                Hint("Exits: stop-loss, target, half booked at +1R with the stop moved to breakeven, trailing at +2R, an exit if the signal flips, and square-off at 15:15.")
                Hint("Your rules apply to each account: max ${s.maxTrades} trades a day, ${s.maxOpen} open positions, stop after ${s.maxLosses} losses in a row, stop at a ${s.dailyLossPct}% daily loss including open losses.")
                Hint("Realism: fills are 0.02% worse than the live price and each round trip costs about 0.08% on shares. Options fill 0.5% worse than the ask, with flat brokerage, STT and GST estimated per trade. Prices are checked every 15 seconds, so a stop can fill beyond its level. If live prices stop, the app warns you and closes at the last known price at 15:15. Real fills, queues and gaps will still differ.", Amber)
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
            text = { Text("This closes the account without booking its open positions and restarts with ${money(startCap)}. Finished trades stay in the permanent history and in the learning reports.") },
            confirmButton = { TextButton(onClick = { vm.resetPaper(acct); confirmReset = false }) { Text("Reset") } },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Cancel") } },
        )
    }
}
