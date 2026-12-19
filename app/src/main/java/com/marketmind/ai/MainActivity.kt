package com.marketmind.ai

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel

private val Green = Color(0xFF00B386)
private val Red = Color(0xFFEB5B3C)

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
fun MarketMindApp(vm: MarketViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    var tab by remember { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf<Stock?>(null) }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(state.message) {
        state.message?.let { snackbar.showSnackbar(it); vm.clearMessage() }
    }

    Scaffold(
        topBar = {
            TopAppBar(title = {
                Column {
                    Text("Market Mind AI", fontWeight = FontWeight.Bold)
                    Text("Paper trading · simulated prices", fontSize = 11.sp, color = Color.Gray)
                }
            })
        },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            NavigationBar {
                listOf("Watchlist" to "★", "Portfolio" to "₹", "AI Insights" to "✦", "Orders" to "≡")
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
                0 -> Watchlist(state.stocks) { selected = it }
                1 -> Portfolio(state)
                2 -> Insights(state.stocks, vm)
                else -> Orders(state.orders)
            }
        }
    }

    selected?.let { s ->
        val live = state.stocks.first { it.symbol == s.symbol }
        TradeSheet(live, state.holdings[s.symbol]?.qty ?: 0, vm.insightFor(live),
            onBuy = { vm.buy(s.symbol, it) }, onSell = { vm.sell(s.symbol, it) },
            onDismiss = { selected = null })
    }
}

@Composable
fun Watchlist(stocks: List<Stock>, onClick: (Stock) -> Unit) {
    LazyColumn(Modifier.fillMaxSize()) {
        items(stocks, key = { it.symbol }) { s ->
            Row(
                Modifier.fillMaxWidth().clickable { onClick(s) }.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(s.symbol, fontWeight = FontWeight.SemiBold)
                    Text(s.name, fontSize = 12.sp, color = Color.Gray)
                }
                Sparkline(s.history.takeLast(30), s.change >= 0, Modifier.size(70.dp, 28.dp))
                Spacer(Modifier.width(12.dp))
                Column(horizontalAlignment = Alignment.End) {
                    Text("₹%.2f".format(s.price), fontWeight = FontWeight.SemiBold)
                    Text(
                        "%+.2f (%+.2f%%)".format(s.change, s.changePct), fontSize = 12.sp,
                        color = if (s.change >= 0) Green else Red,
                    )
                }
            }
            HorizontalDivider()
        }
    }
}

@Composable
fun Sparkline(data: List<Double>, up: Boolean, modifier: Modifier) {
    Canvas(modifier) {
        if (data.size < 2) return@Canvas
        val mn = data.min(); val mx = data.max(); val rng = (mx - mn).takeIf { it > 0 } ?: 1.0
        val path = Path()
        data.forEachIndexed { i, v ->
            val x = i / (data.size - 1f) * size.width
            val y = size.height - ((v - mn) / rng).toFloat() * size.height
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, if (up) Green else Red, style = Stroke(width = 3f))
    }
}

@Composable
fun Portfolio(state: AppState) {
    val prices = state.stocks.associate { it.symbol to it.price }
    val invested = state.holdings.values.sumOf { it.avgPrice * it.qty }
    val current = state.holdings.values.sumOf { (prices[it.symbol] ?: 0.0) * it.qty }
    val pnl = current - invested
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("Available cash (virtual)", color = Color.Gray, fontSize = 12.sp)
                    Text("₹%,.2f".format(state.cash), fontSize = 24.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Text("Invested ₹%,.2f · Current ₹%,.2f".format(invested, current), fontSize = 13.sp)
                    Text(
                        "P&L ₹%+,.2f".format(pnl), fontWeight = FontWeight.SemiBold,
                        color = if (pnl >= 0) Green else Red,
                    )
                }
            }
        }
        if (state.holdings.isEmpty()) item { Text("No holdings yet. Tap a stock in Watchlist to buy.", color = Color.Gray) }
        items(state.holdings.values.toList()) { h ->
            val ltp = prices[h.symbol] ?: 0.0
            val p = (ltp - h.avgPrice) * h.qty
            Card(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(h.symbol, fontWeight = FontWeight.SemiBold)
                        Text("${h.qty} shares · avg ₹%.2f".format(h.avgPrice), fontSize = 12.sp, color = Color.Gray)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("₹%.2f".format(ltp))
                        Text("₹%+,.2f".format(p), color = if (p >= 0) Green else Red, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
fun Insights(stocks: List<Stock>, vm: MarketViewModel) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text(
                "Signals come from SMA crossover, RSI and momentum on the simulated feed. " +
                    "They are educational, not investment advice.",
                fontSize = 12.sp, color = Color.Gray,
            )
        }
        items(stocks, key = { it.symbol }) { s ->
            val ins = vm.insightFor(s)
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(s.symbol, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        SignalChip(ins)
                    }
                    ins.reasons.forEach { Text("• $it", fontSize = 12.sp, color = Color.Gray) }
                }
            }
        }
    }
}

@Composable
fun SignalChip(ins: Insight) {
    val c = when (ins.signal) { "BUY" -> Green; "SELL" -> Red; else -> Color(0xFFF2B600) }
    Text(
        "${ins.signal} (${ins.score})", color = c, fontWeight = FontWeight.Bold, fontSize = 12.sp,
        modifier = Modifier.background(c.copy(alpha = 0.15f), RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

@Composable
fun Orders(orders: List<Order>) {
    if (orders.isEmpty()) {
        Box(Modifier.fillMaxSize(), Alignment.Center) { Text("No orders yet", color = Color.Gray) }
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        items(orders, key = { it.id }) { o ->
            Row(Modifier.fillMaxWidth().padding(16.dp)) {
                Text(o.side, color = if (o.side == "BUY") Green else Red, fontWeight = FontWeight.Bold, modifier = Modifier.width(52.dp))
                Text("${o.symbol} × ${o.qty}", modifier = Modifier.weight(1f))
                Text("₹%.2f".format(o.price))
            }
            HorizontalDivider()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TradeSheet(
    stock: Stock, owned: Int, insight: Insight,
    onBuy: (Int) -> Unit, onSell: (Int) -> Unit, onDismiss: () -> Unit,
) {
    var qty by remember { mutableStateOf("1") }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stock.name, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text("₹%.2f  %+.2f%%".format(stock.price, stock.changePct), color = if (stock.change >= 0) Green else Red)
            Sparkline(stock.history, stock.change >= 0, Modifier.fillMaxWidth().height(120.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("AI signal:  ", fontSize = 13.sp); SignalChip(insight)
            }
            Text("You own $owned shares", fontSize = 12.sp, color = Color.Gray)
            OutlinedTextField(
                value = qty, onValueChange = { qty = it.filter(Char::isDigit).take(6) },
                label = { Text("Quantity") }, singleLine = true,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = { onBuy(qty.toIntOrNull() ?: 0) }, modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = Green),
                ) { Text("BUY") }
                Button(
                    onClick = { onSell(qty.toIntOrNull() ?: 0) }, modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = Red),
                ) { Text("SELL") }
            }
        }
    }
}
