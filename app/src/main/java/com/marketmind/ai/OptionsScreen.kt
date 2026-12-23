package com.marketmind.ai

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToLong

@Composable
fun OptionsScreen(state: UiState, vm: TradeViewModel) {
    val st = state.settings
    var pick by rememberSaveable { mutableIntStateOf(0) }
    var isCall by rememberSaveable { mutableStateOf(true) }
    var spotText by rememberSaveable { mutableStateOf("") }
    var strikeText by rememberSaveable { mutableStateOf("") }
    var dte by rememberSaveable { mutableStateOf("3") }
    var ivText by rememberSaveable { mutableStateOf("14") }
    var premText by rememberSaveable { mutableStateOf("") }
    var stopText by rememberSaveable { mutableStateOf("") }
    var lotText by rememberSaveable { mutableStateOf("65") }
    var ivShift by rememberSaveable { mutableStateOf("0") }

    val idx = INDICES[pick]
    val ctx = Contracts.book
    fun lotOf(i: Int): String = (ctx?.future(Contracts.underlying(INDICES[i]), java.time.LocalDate.now(IST))?.lot ?: listOf(65, 30, 20)[i]).toString()
    val liveSpot = state.quotes[idx.key]?.ltp
    val spot = spotText.num() ?: liveSpot ?: 0.0
    val step = if (pick == 0) 50.0 else 100.0
    val atm = if (spot > 0) (spot / step).roundToLong() * step else 0.0
    val strike = strikeText.num() ?: atm
    val days = max(dte.num() ?: 1.0, 0.01)
    val t = days / 365.0
    val lot = max(lotText.num()?.toInt() ?: 1, 1)
    val mkt = premText.num()?.takeIf { it > 0 }
    val implied = if (mkt != null && spot > 0 && strike > 0) Options.impliedVol(isCall, spot, strike, t, mkt) else null
    val vol = implied ?: ((ivText.num() ?: 14.0) / 100)
    val ready = spot > 0 && strike > 0
    val g = if (ready) Options.bs(isCall, spot, strike, t, vol) else null
    val entryPrem = mkt ?: g?.price ?: 0.0
    val stopPrem = stopText.num()

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            SectionCard("Option calculator", "Index options (Black-Scholes, theoretical values)") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("NIFTY", "BANK", "SENSEX").forEachIndexed { i, n -> Chip(n, pick == i, { pick = i; lotText = lotOf(i); strikeText = "" }, Blue) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip("CALL (CE)", isCall, { isCall = true }, Green)
                    Chip("PUT (PE)", !isCall, { isCall = false }, Red)
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    if (liveSpot != null) "${idx.name} now %,.2f".format(liveSpot) else "Waiting for index price",
                    fontSize = 13.sp, color = TextDim,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumField("Spot (blank = live)", spotText, { spotText = it }, Modifier.weight(1f))
                    NumField("Strike (blank = ATM)", strikeText, { strikeText = it }, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumField("Days to expiry", dte, { dte = it }, Modifier.weight(1f))
                    NumField("IV % (guess)", ivText, { ivText = it }, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumField("Market premium (optional)", premText, { premText = it }, Modifier.weight(1f))
                    NumField("Lot size", lotText, { lotText = it }, Modifier.weight(1f))
                }
                Hint("Enter the premium you see in your broker app and the calculator works out the implied volatility. Lot sizes are set by NSE and BSE and change from time to time, so check the current one.")
            }
        }
        if (g == null) {
            item { Hint("Enter a spot price, or wait for the live index price, to see results.", Amber) }
        } else {
            val be = if (isCall) strike + entryPrem else strike - entryPrem
            val pop = Options.probProfitAtExpiry(isCall, spot, strike, t, vol, entryPrem)
            item {
                SectionCard("Greeks and breakeven", if (implied != null) "Using implied volatility from your premium" else "Using your IV guess") {
                    MetricGrid(
                        listOf(
                            Triple("Theoretical premium", money(g.price), TextMain),
                            Triple("Volatility used", "%.1f%%".format(vol * 100), Blue),
                            Triple("Delta", "%.2f".format(g.delta), TextMain),
                            Triple("Gamma", "%.4f".format(g.gamma), TextMain),
                            Triple("Theta per day (1 lot)", signedMoney(g.thetaPerDay * lot), if (g.thetaPerDay < 0) Red else Green),
                            Triple("Vega per 1% IV (1 lot)", signedMoney(g.vegaPer1 * lot), TextMain),
                            Triple("Breakeven at expiry", "%.2f".format(be), Amber),
                            Triple("Chance of profit at expiry", "%.0f%%".format(pop * 100), if (pop >= 0.4) Green else Amber),
                        ),
                    )
                    if (days <= 1.5) Hint("Very close to expiry: time decay and gamma are extreme. Premiums can collapse within minutes.", Amber)
                    Hint("Theta is calendar-day decay and understates how fast value is lost on expiry day. Chance of profit assumes a random walk and ignores your timing and stop-loss.")
                }
            }
            item {
                SectionCard("Strike ladder", "Theoretical premium (delta) at ${"%.1f".format(vol * 100)}% IV") {
                    Row(Modifier.fillMaxWidth()) {
                        Text("CE", Modifier.weight(1f), fontSize = 11.sp, color = TextDim)
                        Text("Strike", Modifier.weight(1f), fontSize = 11.sp, color = TextDim)
                        Text("PE", Modifier.weight(1f), fontSize = 11.sp, color = TextDim)
                    }
                    (-3..3).forEach { n ->
                        val k = atm + n * step
                        val ce = Options.bs(true, spot, k, t, vol)
                        val pe = Options.bs(false, spot, k, t, vol)
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("%.1f (%.2f)".format(ce.price, ce.delta), Modifier.weight(1f), fontSize = 13.sp, color = Green)
                            Text("%.0f%s".format(k, if (n == 0) " ATM" else ""), Modifier.weight(1f), fontSize = 13.sp, fontWeight = if (n == 0) FontWeight.Bold else FontWeight.Normal)
                            Text("%.1f (%.2f)".format(pe.price, pe.delta), Modifier.weight(1f), fontSize = 13.sp, color = Red)
                        }
                    }
                }
            }
            item {
                SectionCard("What if the market moves?", "Profit or loss per your lots, now and after 2 hours") {
                    NumField("Change in IV (points, e.g. -2)", ivShift, { ivShift = it }, Modifier.fillMaxWidth())
                    Spacer(Modifier.height(6.dp))
                    val shift = (ivShift.num() ?: 0.0) / 100
                    Row(Modifier.fillMaxWidth()) {
                        Text("Index move", Modifier.weight(1.3f), fontSize = 11.sp, color = TextDim)
                        Text("P&L now", Modifier.weight(1f), fontSize = 11.sp, color = TextDim)
                        Text("P&L +2h", Modifier.weight(1f), fontSize = 11.sp, color = TextDim)
                    }
                    listOf(-0.8, -0.4, -0.2, 0.0, 0.2, 0.4, 0.8).forEach { pct ->
                        val s2 = spot * (1 + pct / 100)
                        val v2 = max(vol + shift, 0.02)
                        val now = Options.bs(isCall, s2, strike, t, v2).price
                        val later = Options.bs(isCall, s2, strike, max(t - (2.0 / 24.0) / 365.0, 0.0001), v2).price
                        val pnlNow = (now - entryPrem) * lot
                        val pnlLater = (later - entryPrem) * lot
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("%+.1f%% (%+.0f)".format(pct, s2 - spot), Modifier.weight(1.3f), fontSize = 13.sp)
                            Text(signedMoney(pnlNow), Modifier.weight(1f), fontSize = 13.sp, color = pnlColor(pnlNow), fontWeight = FontWeight.SemiBold)
                            Text(signedMoney(pnlLater), Modifier.weight(1f), fontSize = 13.sp, color = pnlColor(pnlLater), fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Hint("Shown per 1 lot. Uses Black-Scholes, so real premiums will differ, especially when volatility jumps or in the last hour before expiry.")
                }
            }
            item {
                val plan = if (stopPrem != null && stopPrem < entryPrem) {
                    Analysis.plan(st.capital, st.riskPct, entryPrem, stopPrem, st.rr, true, lot)
                } else null
                SectionCard("Position size for buying this option", "Based on your risk rule: ${st.riskPct}% of ${money(st.capital)}") {
                    NumField("Stop-loss premium", stopText, { stopText = it }, Modifier.fillMaxWidth())
                    if (stopPrem != null && stopPrem >= entryPrem) Hint("The stop premium must be below the entry premium.", Red)
                    if (plan != null) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            if (plan.lots > 0) "Buy ${plan.lots} lot(s) = ${plan.qty} qty" else "0 lots fit your risk rule",
                            fontWeight = FontWeight.Bold, fontSize = 18.sp, color = if (plan.lots > 0) TextMain else Red,
                        )
                        Text("Max loss ${money(plan.riskAmount)}   Target premium %.2f (reward ${money(plan.rewardAmount)})".format(plan.target), fontSize = 13.sp)
                        Text("Cost ${money(plan.capitalUsed)}", fontSize = 13.sp)
                        if (abs(g.delta) > 0.01) {
                            val against = (entryPrem - stopPrem!!) / abs(g.delta)
                            val toTarget = (plan.target - entryPrem) / abs(g.delta)
                            Hint("With delta %.2f, the index moving about %.0f points against you hits the stop, and about %.0f points in your favour reaches the target.".format(abs(g.delta), against, toTarget))
                        }
                        plan.warnings.forEach { Hint("⚠ $it", Amber) }
                    }
                    Hint("Buying options can lose the whole premium. Never size by hope: size by the stop.")
                }
            }
        }
        item {
            val scope = rememberCoroutineScope()
            var read by remember { mutableStateOf<ChainRead?>(null) }
            var busy by remember { mutableStateOf(false) }
            var err by remember { mutableStateOf<String?>(null) }
            SectionCard("Live option chain reading", "Put-call ratio, max pain, support and resistance from open interest") {
                Button(enabled = !busy && st.token.isNotBlank(), onClick = {
                    busy = true; err = null
                    scope.launch {
                        try {
                            val ch = Market.bestChain(idx.key, st.token, java.time.LocalDate.now(IST))
                            read = ch?.let { OptionsAnalytics.read(it, idx.symbol) }
                            if (read == null) err = "No option chain data came back. This needs a live token and open markets."
                        } catch (e: Exception) { err = e.message ?: "Could not load" }
                        busy = false
                    }
                }) { Text(if (busy) "Loading..." else "Read ${idx.name} chain") }
                if (st.token.isBlank()) Hint("Add your Upstox or FYERS token in More > Settings first.", Red)
                err?.let { Hint(it, Red) }
                read?.let { r ->
                    Text("Expiry ${r.expiry}   Spot %,.2f".format(r.spot), fontSize = 12.sp, color = TextDim)
                    Pill(r.bias, if (r.bias.startsWith("Bull") || r.bias.startsWith("Mildly bull")) Green else if (r.bias.contains("earish")) Red else Amber)
                    r.notes.forEach { Text(it, fontSize = 12.sp) }
                    state.brain?.futMoves?.get(idx.key)?.let { Text("Futures today: ${it.text}.", fontSize = 12.sp, color = if (it.bullish) Green else Red) }
                    val mins = (System.currentTimeMillis() - r.at) / 60_000
                    Hint(if (mins < 1) "Read just now. FYERS open interest can lag the exchange." else "Read $mins minutes ago. FYERS open interest can lag the exchange.")
                    Hint("Open interest shows where traders have positioned, not where price must go.")
                }
            }
        }
        item { Hint("Theoretical values for learning and planning. Not investment advice.") }
    }
}
