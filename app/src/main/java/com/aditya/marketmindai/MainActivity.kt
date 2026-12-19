package com.aditya.marketmindai

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.random.Random

private val Navy = Color(0xFF081321)
private val Panel = Color(0xFF122338)
private val Cyan = Color(0xFF35C8E8)
private val Green = Color(0xFF27D69A)
private val Red = Color(0xFFFF657A)
private val Muted = Color(0xFF9BB0C5)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MarketMindApp() }
    }
}

@Composable
fun MarketMindApp() {
    var balance by remember { mutableDoubleStateOf(500000.0) }
    var position by remember { mutableIntStateOf(0) }
    var entry by remember { mutableDoubleStateOf(0.0) }
    var current by remember { mutableDoubleStateOf(24850.0) }
    var trades by remember { mutableIntStateOf(0) }
    var symbol by remember { mutableStateOf("NIFTY 50") }
    var side by remember { mutableStateOf("BUY") }
    var qtyText by remember { mutableStateOf("25") }
    var message by remember { mutableStateOf("Paper trading is ready. No real orders are sent.") }
    val change = current - 24850.0
    val pnl = if (position == 0) 0.0 else (current - entry) * position
    MaterialTheme(colorScheme = darkColorScheme(primary = Cyan, background = Navy, surface = Panel)) {
        Column(Modifier.fillMaxSize().background(Navy).verticalScroll(rememberScrollState()).padding(16.dp)) {
            Text("MARKETMIND AI", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Black)
            Text("Powered by Aditya Kurulkar  •  TESTING APP", color = Cyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(18.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Market dashboard", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                Text("SIMULATED", color = Color(0xFFFFC857), fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("NIFTY 50", "BANK NIFTY", "SENSEX").forEach { item ->
                    FilterChip(selected = symbol == item, onClick = { symbol = item }, label = { Text(item, fontSize = 10.sp) })
                }
            }
            CardBox {
                Text(symbol, color = Muted, fontSize = 13.sp)
                Text(String.format(Locale.US, "%,.2f", current), color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.Bold)
                Text(String.format(Locale.US, "%+.2f (%+.2f%%)", change, change / 24850.0 * 100), color = if (change >= 0) Green else Red)
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Metric("EMA 9", "24,862")
                    Metric("EMA 21", "24,841")
                    Metric("RSI 14", "56.8")
                    Metric("VWAP", "24,855")
                }
            }
            Spacer(Modifier.height(12.dp))
            CardBox {
                Text("AI market behaviour", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                Text("Illustrative signal: NEUTRAL → mildly bullish", color = Green, fontWeight = FontWeight.SemiBold)
                Text("Momentum is mixed in this demo. Wait for price confirmation and volume expansion before considering a setup.", color = Muted, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                Text("15–30 min outlook: uncertain • Demo model only", color = Color(0xFFFFC857), fontSize = 12.sp)
            }
            Spacer(Modifier.height(12.dp))
            CardBox {
                Text("Paper trading wallet", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                Text("₹" + String.format(Locale.US, "%,.2f", balance), color = Green, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                Text("Starting virtual capital: ₹5,00,000", color = Muted, fontSize = 12.sp)
                Spacer(Modifier.height(8.dp))
                Text("Open position: " + if (position == 0) "None" else (if (position > 0) "LONG " else "SHORT ") + kotlin.math.abs(position), color = Color.White)
                Text("Unrealised P&L: ₹" + String.format(Locale.US, "%,.2f", pnl), color = if (pnl >= 0) Green else Red)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        if (position == 0) { position = if (side == "BUY") qtyText.toIntOrNull()?.coerceIn(1, 500) ?: 25 else -(qtyText.toIntOrNull()?.coerceIn(1, 500) ?: 25); entry = current; trades++; message = "Simulated $side order opened." }
                        else message = "Close the current position before opening another."
                    }, modifier = Modifier.weight(1f)) { Text("Open $side") }
                    OutlinedButton(onClick = {
                        if (position != 0) { balance += pnl; position = 0; entry = 0.0; message = "Paper position closed. P&L added to wallet." } else message = "There is no open position."
                    }, modifier = Modifier.weight(1f)) { Text("Close position") }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = side == "BUY", onClick = { side = "BUY" }, label = { Text("BUY") })
                    FilterChip(selected = side == "SELL", onClick = { side = "SELL" }, label = { Text("SELL") })
                    OutlinedTextField(value = qtyText, onValueChange = { qtyText = it.filter(Char::isDigit).take(3) }, label = { Text("Qty") }, modifier = Modifier.weight(1f), singleLine = true)
                }
                Text(message, color = Muted, fontSize = 12.sp)
                Text("Completed paper trades: $trades", color = Muted, fontSize = 12.sp)
            }
            Spacer(Modifier.height(12.dp))
            CardBox {
                Text("Testing controls", color = Color.White, fontWeight = FontWeight.Bold)
                Text("Move the simulated index to test paper positions. This is not a live NSE/BSE feed.", color = Muted, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { current += Random.nextDouble(8.0, 35.0) }) { Text("Simulate ↑") }
                    OutlinedButton(onClick = { current -= Random.nextDouble(8.0, 35.0) }) { Text("Simulate ↓") }
                    TextButton(onClick = { current = 24850.0 }) { Text("Reset") }
                }
            }
            Spacer(Modifier.height(18.dp))
            Text("Risk notice: Educational testing only. Prices and signals are simulated, not investment advice. Options, live quotes, broker connectivity, and a validated forecasting engine are not included in this first APK.", color = Muted, fontSize = 11.sp)
            Spacer(Modifier.height(10.dp))
            Text("MarketMind AI • Build 0.1-testing", color = Cyan, fontSize = 11.sp)
        }
    }
}

@Composable
private fun CardBox(content: @Composable ColumnScope.() -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp), content = content)
    }
}

@Composable
private fun Metric(label: String, value: String) {
    Column { Text(label, color = Muted, fontSize = 10.sp); Text(value, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
}
