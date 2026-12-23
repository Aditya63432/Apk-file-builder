package com.marketmind.ai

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
import java.time.ZonedDateTime
import kotlin.math.abs

@Composable
fun Chip(label: String, selected: Boolean, onClick: () -> Unit, color: Color = Green) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = color.copy(alpha = 0.2f),
            selectedLabelColor = color,
        ),
    )
}

private fun trendText(t: Int) = when { t > 0 -> "Up"; t < 0 -> "Down"; else -> "Flat" }
private fun trendColor(t: Int) = when { t > 0 -> Green; t < 0 -> Red; else -> TextDim }

@Composable
fun AnalyzeScreen(state: UiState, vm: TradeViewModel, onToRisk: (Prefill) -> Unit, onTracked: () -> Unit) {
    val inst = state.selected
    val tech = state.tech
    val piv = state.pivots
    val st = state.settings
    var dirOverride by remember { mutableStateOf<Boolean?>(null) }
    var tf by remember { mutableIntStateOf(1) }
    var showLevels by remember { mutableStateOf(true) }
    var sim by remember { mutableStateOf<Sim?>(null) }
    val q = state.quotes[inst.key]
    val ses = remember(state.lastUpdate) { Indicators.session(ZonedDateTime.now(IST)) }
    val chartCandles = remember(state.candles, tf) { Indicators.resample(state.candles, tf) }

    LaunchedEffect(inst.key) { dirOverride = null; sim = null }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(vm.allInstruments(), key = { it.key }) { i ->
                    Chip(i.symbol, i.key == inst.key, { vm.select(i) })
                }
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(inst.name, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(q?.let { "₹%,.2f".format(it.ltp) } ?: "--", fontSize = 26.sp, fontWeight = FontWeight.Bold)
                        q?.changePct()?.let { Pill("%+.2f%%".format(it), pnlColor(it)) }
                    }
                }
                if (tech != null) Pill(tech.signal, signalColor(tech.signal))
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                listOf(1, 5, 15).forEach { m -> Chip("${m}m", tf == m, { tf = m }, Blue) }
                Spacer(Modifier.weight(1f))
                Chip("Levels", showLevels, { showLevels = !showLevels }, Amber)
            }
        }
        item {
            AppCard(Modifier.fillMaxWidth()) {
                if (chartCandles.size < 2) {
                    Text("Waiting for candles...", color = TextDim)
                    Hint("If the market is closed or the token is missing, intraday candles may be empty.")
                } else {
                    CandleChart(chartCandles, tech, piv, showLevels, Modifier.fillMaxWidth().height(240.dp))
                    Spacer(Modifier.height(6.dp))
                    Hint("Amber line EMA 9, purple EMA 21, blue dashed VWAP, amber dashed previous day high/low, grey pivot, green/red R1/S1.")
                }
            }
        }
        if (tech == null) {
            item { Hint("Not enough candles yet (need at least 22 one-minute candles). Try again after the market has been open a while.") }
        } else {
            val p = tech.pro
            val entry = q?.ltp ?: tech.last
            val long = dirOverride ?: (tech.signal != "SHORT BIAS")
            val plan = Analysis.buildPlan(tech, state.candles, entry, long, st.rr, piv)
            val risk = Analysis.plan(st.capital, st.riskPct, entry, plan.stop, st.rr, long)
            val disc = vm.discipline()
            val checks = Analysis.checklist(tech, plan, risk.qty, ses, disc)
            val (grade, gradeText) = Analysis.grade(checks)

            // ---- signal ----
            item {
                SectionCard("Signal strength: ${tech.score}", "Weighs trend, VWAP, momentum, breakout and higher timeframes") {
                    SignalMeter(tech.score)
                    Spacer(Modifier.height(10.dp))
                    tech.reasons.forEach { Text("• $it", fontSize = 13.sp) }
                    tech.cautions.forEach { Text("⚠ $it", fontSize = 13.sp, color = Amber) }
                }
            }
            // ---- setup score ----
            state.scan.firstOrNull { it.inst.key == inst.key }?.setup?.let { sc ->
                item {
                    SectionCard("Setup score: ${sc.total} of 100, ${sc.label}", "${if (sc.bullish) "Bullish" else "Bearish"} view, ${sc.strategy.lowercase()}") { ScoreBreakdown(sc) }
                }
            }
            // ---- market context ----
            item {
                SectionCard("Market context", "Trend on several timeframes plus indicators") {
                    MetricGrid(
                        listOf(
                            Triple("1-min trend", trendText(p.t1), trendColor(p.t1)),
                            Triple("5-min trend", trendText(p.t5), trendColor(p.t5)),
                            Triple("15-min trend", trendText(p.t15), trendColor(p.t15)),
                            Triple("Regime", p.regime.trend, if (p.regime.trend.startsWith("Trending")) Green else Amber),
                            Triple("Volatility", p.regime.volatility, if (p.regime.volatility == "High") Amber else TextMain),
                            Triple("Trend efficiency", "%.2f".format(p.regime.er), TextMain),
                            Triple("RSI (14)", tech.rsi?.let { "%.0f".format(it) } ?: "n/a", TextMain),
                            Triple("MACD histogram", p.macdHist?.let { "%+.2f".format(it) } ?: "n/a", p.macdHist?.let { pnlColor(it) } ?: TextDim),
                            Triple("Bollinger %b", p.bbPos?.let { "%.0f%%".format(it * 100) } ?: "n/a", TextMain),
                            Triple("Supertrend (5m)", when (p.supertrendUp) { true -> "Bullish"; false -> "Bearish"; null -> "n/a" }, when (p.supertrendUp) { true -> Green; false -> Red; null -> TextDim }),
                            Triple("VWAP", tech.vwap?.let { money(it) } ?: "n/a (index)", Blue),
                            Triple("1-min range (ATR)", money(tech.atr), TextMain),
                        ),
                    )
                    Hint("Trend efficiency near 1 means a clean trend; below 0.35 means choppy. Bollinger %b above 100% is stretched high, below 0% is stretched low.")
                }
            }
            // ---- patterns ----
            item {
                SectionCard("Candlestick patterns", "Last 5-minute candle") {
                    if (p.patterns.isEmpty()) Text("No clear pattern right now.", fontSize = 13.sp, color = TextDim)
                    p.patterns.forEach {
                        Text("• ${it.name}", fontSize = 13.sp, color = when (it.bullish) { true -> Green; false -> Red; null -> Amber })
                    }
                    Hint("Patterns matter most at key levels (VWAP, pivots, day high/low). On their own they are weak signals.")
                }
            }
            // ---- levels ----
            item {
                SectionCard("Key levels", "Previous-day pivots and today's range") {
                    if (piv == null) {
                        Hint("Previous-day levels are not available (they need a live login and market history).")
                    } else {
                        val gap = state.candles.firstOrNull()?.o?.let { (it - piv.prevClose) / piv.prevClose * 100 }
                        MetricGrid(
                            listOf(
                                Triple("R3", money(piv.r3), Green),
                                Triple("R2", money(piv.r2), Green),
                                Triple("R1", money(piv.r1), Green),
                                Triple("Pivot", money(piv.pp), TextMain),
                                Triple("S1", money(piv.s1), Red),
                                Triple("S2", money(piv.s2), Red),
                                Triple("S3", money(piv.s3), Red),
                                Triple("Prev close", money(piv.prevClose), TextMain),
                                Triple("Prev high", money(piv.prevHigh), Amber),
                                Triple("Prev low", money(piv.prevLow), Amber),
                                Triple("CPR top / bottom", "${"%.1f".format(maxOf(piv.tc, piv.bc))} / ${"%.1f".format(minOf(piv.tc, piv.bc))}", Purple),
                                Triple("CPR width", "%.2f%%".format(piv.cprWidthPct), Purple),
                            ),
                        )
                        Hint(
                            if (piv.cprWidthPct < 0.15) "Narrow CPR: a trending day is more likely. Favour breakouts."
                            else if (piv.cprWidthPct > 0.4) "Wide CPR: a range-bound day is more likely. Favour fades near the edges."
                            else "Medium CPR width: no strong bias from the CPR.",
                        )
                        if (gap != null && abs(gap) >= 0.2) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Opened with a ${if (gap > 0) "gap up" else "gap down"} of %.2f%%. Wait for the opening range before trading the gap.".format(abs(gap)),
                                fontSize = 13.sp, color = Amber,
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    MetricGrid(
                        listOf(
                            Triple("Day high", money(tech.dayHigh), TextMain),
                            Triple("Day low", money(tech.dayLow), TextMain),
                            Triple("Opening range high", tech.orbHigh?.let { money(it) } ?: "forming", TextMain),
                            Triple("Opening range low", tech.orbLow?.let { money(it) } ?: "forming", TextMain),
                        ),
                    )
                }
            }
            // ---- trade plan ----
            item {
                SectionCard("Trade plan", "A starting framework. Adjust it to your own read") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Chip("LONG", long, { dirOverride = true; sim = null }, Green)
                        Chip("SHORT", !long, { dirOverride = false; sim = null }, Red)
                    }
                    MetricGrid(
                        listOf(
                            Triple("Entry (now)", money(plan.entry), TextMain),
                            Triple("Stop-loss", money(plan.stop), Red),
                            Triple("Target 1 (1R)", money(plan.t1), Green),
                            Triple("Target 2 (${st.rr}R)", money(plan.t2), Green),
                            Triple("Size", if (risk.qty > 0) "${risk.qty} units" else "0 (stop too wide)", if (risk.qty > 0) TextMain else Red),
                            Triple("Max loss", money(risk.riskAmount), Red),
                        ),
                    )
                    plan.nextLevel?.let {
                        Text(
                            "Next level ${money(it)} is %.1fR away".format(plan.roomR ?: 0.0),
                            fontSize = 13.sp, color = if ((plan.roomR ?: 9.0) < 1.5) Amber else TextMain,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Hint("Stop: ${plan.stopWhy}.")
                    Hint("Managing it: ${plan.trail}")
                    risk.warnings.forEach { Hint("⚠ $it", Amber) }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            enabled = risk.qty > 0,
                            onClick = {
                                vm.openPosition(inst, long, risk.qty, plan.entry, plan.stop, plan.t2)
                                onTracked()
                            },
                        ) { Text("Track this trade") }
                        OutlinedButton(onClick = { onToRisk(Prefill(plan.entry, plan.stop, long)) }) { Text("Size calculator") }
                    }
                    Hint("Tracking is a live monitor with alerts. It does not place any order with your broker.")
                }
            }
            // ---- checklist ----
            item {
                SectionCard("Pre-trade checklist", "Grade $grade: $gradeText") {
                    checks.forEach { c ->
                        Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
                            Text(if (!c.known) "–" else if (c.ok) "✔" else "✘", color = if (!c.known) TextDim else if (c.ok) Green else Red, fontWeight = FontWeight.Bold, modifier = Modifier.width(24.dp))
                            Column {
                                Text(c.label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text(c.detail, fontSize = 11.sp, color = TextDim)
                            }
                        }
                    }
                    Hint("The grade only counts how many conditions line up. It does not predict the result.")
                }
            }
            // ---- scenario ----
            item {
                SectionCard("Scenario check (what-if)", "Entry ${money(plan.entry)}, stop ${money(plan.stop)}, target ${money(plan.t2)}") {
                    Button(onClick = {
                        sim = Analysis.simulate(plan.entry, plan.stop, plan.t2, tech.sigmaPerMin, Analysis.minutesLeftInSession(), long)
                    }) { Text("Run 3000 simulations") }
                    sim?.let {
                        Spacer(Modifier.height(8.dp))
                        Text("Hits target first: %.0f%%".format(it.pTarget * 100), color = Green, fontSize = 14.sp)
                        Text("Hits stop first: %.0f%%".format(it.pStop * 100), color = Red, fontSize = 14.sp)
                        Text("Neither by close: %.0f%%".format(it.pNeither * 100), fontSize = 14.sp)
                        Text("Average result: %+.2f R".format(it.expectedR), fontWeight = FontWeight.Bold, color = pnlColor(it.expectedR))
                        Hint("Random price moves using today's volatility. It ignores news, gaps and trend, so use it as a rough risk check, not a prediction.")
                    }
                }
            }
        }
        item {
            Hint("Educational analysis only. Not investment advice. You are responsible for every trade.")
        }
    }
}
