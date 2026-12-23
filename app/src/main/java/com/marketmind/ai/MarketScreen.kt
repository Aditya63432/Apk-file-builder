package com.marketmind.ai

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun WatchlistPane(state: UiState, vm: TradeViewModel, onOpen: (Instrument) -> Unit) {
    var showAdd by remember { mutableStateOf(false) }
    val ses = remember(state.lastUpdate) { Indicators.session(ZonedDateTime.now(IST)) }
    val disc = vm.discipline()
    val openPnl = state.positions.sumOf { p -> state.quotes[p.key]?.ltp?.let { p.pnl(it) } ?: 0.0 }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Hint(state.status, if (state.live) Green else Amber)
        }
        if (disc.blocked) {
            item {
                AppCard(Modifier.fillMaxWidth()) {
                    Text("Pause and protect your capital", fontWeight = FontWeight.Bold, color = Red)
                    Text(disc.reason ?: "", fontSize = 13.sp)
                }
            }
        }
        item {
            AppCard(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Session", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Pill(ses.label, when (ses.quality) { 2 -> Green; 1 -> Amber; else -> TextDim })
                }
                Spacer(Modifier.height(6.dp))
                Text(ses.advice, fontSize = 13.sp)
                Spacer(Modifier.height(10.dp))
                MetricGrid(
                    listOf(
                        Triple("Today's P&L", signedMoney(disc.pnlToday), pnlColor(disc.pnlToday)),
                        Triple("Trades today", "${disc.tradesToday} / ${disc.maxTrades}", if (disc.tradesToday >= disc.maxTrades) Red else TextMain),
                        Triple("Loss streak", "${disc.lossStreak} (max ${disc.maxLosses})", if (disc.lossStreak >= disc.maxLosses) Red else TextMain),
                        Triple("Open positions", if (state.positions.isEmpty()) "None" else signedMoney(openPnl), if (state.positions.isEmpty()) TextDim else pnlColor(openPnl)),
                    ),
                )
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                INDICES.forEach { idx ->
                    val q = state.quotes[idx.key]
                    val pct = q?.changePct()
                    AppCard(Modifier.weight(1f).clickable { onOpen(idx) }) {
                        Text(idx.name, fontSize = 12.sp, color = TextDim)
                        Text(q?.let { "%,.2f".format(it.ltp) } ?: "--", fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1)
                        Text(pct?.let { "%+.2f%%".format(it) } ?: "", color = pnlColor(pct ?: 0.0), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
        item {
            HeatmapCard("Heatmap", "Today's change for your watchlist", state.watchlist.mapNotNull { i -> state.quotes[i.key]?.changePct()?.let { i.symbol to it } }, "Waiting for prices.")
        }
        item {
            HeatmapCard("Sector strength", "Today's change by sector index", state.brain?.sectors ?: emptyList(), "Sector prices are not available right now. They need a live login.")
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Watchlist", fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = { showAdd = true }) { Text("+ Add stock") }
            }
            Hint("Tap to analyze. Long-press to remove.")
        }
        items(state.watchlist, key = { it.key }) { i ->
            val q = state.quotes[i.key]
            val pct = q?.changePct()
            AppCard(Modifier.fillMaxWidth().combinedClickable(onClick = { onOpen(i) }, onLongClick = { vm.removeInstrument(i) })) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(i.symbol, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                        Text(i.name, fontSize = 12.sp, color = TextDim)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(q?.let { "₹%,.2f".format(it.ltp) } ?: "--", fontWeight = FontWeight.SemiBold)
                        if (pct != null) Pill("%+.2f%%".format(pct), pnlColor(pct))
                    }
                }
            }
        }
        item { Spacer(Modifier.height(8.dp)) }
    }

    if (showAdd) AddStockDialog(onDismiss = { showAdd = false }, onAdd = { s, n, k -> vm.addInstrument(s, n, k); showAdd = false })
}

@Composable
fun AddStockDialog(onDismiss: () -> Unit, onAdd: (String, String, String) -> Unit) {
    var sym by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("NSE_EQ|") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CardHigh,
        title = { Text("Add stock") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(sym, { sym = it }, label = { Text("Symbol (e.g. WIPRO)") }, singleLine = true)
                OutlinedTextField(name, { name = it }, label = { Text("Name (optional)") }, singleLine = true)
                OutlinedTextField(key, { key = it }, label = { Text("Instrument key") }, singleLine = true)
                Hint("With FYERS, type its name: NSE:WIPRO-EQ or BSE:SBIN-A. With Upstox, use NSE_EQ|<ISIN> or BSE_EQ|<ISIN>.")
            }
        },
        confirmButton = { TextButton(onClick = { onAdd(sym, name, key) }) { Text("Add") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
