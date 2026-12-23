package com.marketmind.ai

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.ZonedDateTime

@Composable
fun AdvisorScreen(state: UiState, vm: TradeViewModel, onOpen: (Instrument) -> Unit) {
    val ses = remember(state.lastUpdate) { Indicators.session(ZonedDateTime.now(IST)) }
    val disc = vm.discipline()
    val advice = Advisor.build(state, disc, ses)

    LaunchedEffect(Unit) { vm.scanNow(); vm.screenNow() }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            AppCard(Modifier.fillMaxWidth()) {
                Text("WHAT TO DO RIGHT NOW", fontSize = 11.sp, color = TextDim, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Text(advice.headline, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = advice.headlineColor)
                Spacer(Modifier.height(6.dp))
                Text(advice.detail, fontSize = 14.sp)
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Pill(ses.label, when (ses.quality) { 2 -> Green; 1 -> Amber; else -> TextDim })
                    Spacer(Modifier.weight(1f))
                    Text(
                        if (state.scanning) "Scanning..." else if (state.scanTime.isNotBlank()) "Scanned ${state.scanTime}" else "",
                        fontSize = 11.sp, color = TextDim,
                    )
                    TextButton(onClick = { vm.scanNow(force = true) }) { Text("Refresh") }
                }
            }
        }

        item { OutlookCard(state, onOpen) }
        item { AssistantCard(vm) }

        item {
            SectionCard("Your next steps") {
                advice.steps.forEachIndexed { i, t ->
                    Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
                        Text("${i + 1}.", Modifier.width(24.dp), fontWeight = FontWeight.Bold, color = Green)
                        Text(t, fontSize = 14.sp)
                    }
                }
            }
        }

        if (advice.positions.isNotEmpty()) {
            item { Text("Your open trades", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
            items(advice.positions, key = { it.pos.id }) { a ->
                AppCard(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${a.pos.symbol} ${a.pos.side} x${a.pos.qty}", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        a.ltp?.let { Pill(signedMoney(a.pos.pnl(it)) + "  %+.1fR".format(a.r), pnlColor(a.r)) }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(a.text, fontSize = 13.sp, color = a.color)
                }
            }
        }

        item {
            SectionCard("Market view", "From Nifty, Bank Nifty, Sensex and your watchlist") {
                state.scan.filter { it.inst.isIndex }.forEach { s ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(s.inst.name, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                        Pill(s.tech.signal, signalColor(s.tech.signal))
                    }
                    Spacer(Modifier.height(6.dp))
                    SignalMeter(s.tech.score)
                    Spacer(Modifier.height(10.dp))
                }
                Text(advice.marketLine, fontSize = 13.sp)
                if (advice.breadth.isNotBlank()) Text(advice.breadth, fontSize = 13.sp, color = TextDim)
            }
        }

        item { TopSetupsCard(state, onOpen) }

        if (!state.scan.isEmpty() && advice.picks.isEmpty()) {
            item {
                AppCard(Modifier.fillMaxWidth()) {
                    Text("No stock setups worth a look", fontWeight = FontWeight.Bold)
                    Hint("A setup needs a clear signal and a score near your minimum of ${state.settings.minScore}. None of your watchlist stocks qualify right now.")
                }
            }
        }
        if (advice.picks.isNotEmpty()) {
            item { Text("Setups to review", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
            items(advice.picks, key = { it.item.inst.key }) { p ->
                val it = p.item
                val c = if (p.verdict == "CONSIDER") Green else Amber
                AppCard(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${if (it.long) "LONG" else "SHORT"}  ${it.inst.symbol}", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                            Text(it.inst.name, fontSize = 12.sp, color = TextDim)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Pill(p.verdict, c)
                            Spacer(Modifier.height(4.dp))
                            Text("Score ${it.setup?.total ?: 0} of 100, ${it.setup?.label ?: ""}", fontSize = 11.sp, color = TextDim)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    MetricGrid(
                        listOf(
                            Triple("Entry (now)", money(it.plan.entry), TextMain),
                            Triple("Stop-loss", money(it.plan.stop), Red),
                            Triple("Target 1 / 2", "${"%.2f".format(it.plan.t1)} / ${"%.2f".format(it.plan.t2)}", Green),
                            Triple("Size / max loss", "${it.qty} / ${money(it.risk)}", TextMain),
                        ),
                    )
                    Text(p.note, fontSize = 13.sp, color = c)
                    Spacer(Modifier.height(4.dp))
                    it.setup?.groups?.sortedByDescending { g -> g.points }?.take(3)?.forEach { g -> Text("• ${g.why} (${g.points}/${g.max})", fontSize = 12.sp, color = TextDim) }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { onOpen(it.inst) }) { Text("Open full analysis") }
                }
            }
        }

        val swing = state.screen.filter { it.fresh }.take(5)
        if (swing.isNotEmpty()) {
            item {
                SectionCard("Swing signals", "Fresh daily ${state.settings.smaFast}/${state.settings.smaSlow} SMA crossovers (details in Market > SMA Screener)") {
                    swing.forEach { r ->
                        Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(r.inst.symbol, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                            Text(if (r.barsSince == 0) "latest bar" else "${r.barsSince}d ago", fontSize = 11.sp, color = TextDim)
                            Spacer(Modifier.width(8.dp))
                            Pill(r.signal, if (r.bullish) Green else Red)
                        }
                    }
                    Hint("Crossovers lag price and fail often in sideways markets. Treat them as a prompt to look, not a trade by themselves.")
                }
            }
        }

        advice.optionIdea?.let { idea ->
            item {
                SectionCard("Options idea") {
                    Text(idea, fontSize = 13.sp)
                }
            }
        }

        if (advice.cautions.isNotEmpty()) {
            item {
                SectionCard("Be careful") {
                    advice.cautions.forEach { Text("⚠ $it", fontSize = 13.sp, color = Amber, modifier = Modifier.padding(vertical = 2.dp)) }
                }
            }
        }

        item {
            Hint("This plan is rule-based maths on recent prices and your own limits. It is not a prediction and not licensed investment advice. Place orders yourself in your broker app, and only risk what you can afford to lose.")
        }
    }
}
