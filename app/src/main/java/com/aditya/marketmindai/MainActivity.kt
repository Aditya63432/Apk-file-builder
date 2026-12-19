package com.aditya.marketmindai

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val Navy = Color(0xFF071321)
private val Panel = Color(0xFF112338)
private val Panel2 = Color(0xFF172D43)
private val Cyan = Color(0xFF36C8E8)
private val Green = Color(0xFF25D6A0)
private val Red = Color(0xFFFF667A)
private val Muted = Color(0xFF9CB1C5)

data class MarketNewsItem(val title: String, val link: String, val date: String, val source: String, val summary: String)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(7, 19, 33)
        window.navigationBarColor = android.graphics.Color.rgb(7, 19, 33)
        setContent { MarketMindApp() }
    }
}

@Composable
fun MarketMindApp() {
    var tab by remember { mutableStateOf("Home") }
    var balance by remember { mutableDoubleStateOf(500000.0) }
    var position by remember { mutableIntStateOf(0) }
    var entry by remember { mutableDoubleStateOf(0.0) }
    var current by remember { mutableDoubleStateOf(24850.0) }
    var trades by remember { mutableIntStateOf(0) }
    var side by remember { mutableStateOf("BUY") }
    var qtyText by remember { mutableStateOf("25") }
    var message by remember { mutableStateOf("Paper trading only — no real orders are sent.") }
    val pnl = if (position == 0) 0.0 else (current - entry) * position

    MaterialTheme(colorScheme = darkColorScheme(primary = Cyan, background = Navy, surface = Panel)) {
        Scaffold(
            containerColor = Navy,
            bottomBar = {
                NavigationBar(containerColor = Panel) {
                    listOf("Home", "Markets", "News", "Portfolio").forEach { name ->
                        NavigationBarItem(
                            selected = tab == name,
                            onClick = { tab = name },
                            icon = { Text(when (name) { "Home" -> "⌂"; "Markets" -> "▥"; "News" -> "◉"; else -> "▤" }, fontSize = 19.sp) },
                            label = { Text(name, fontSize = 10.sp) }
                        )
                    }
                }
            }
        ) { padding ->
            when (tab) {
                "Home" -> HomeScreen(Modifier.padding(padding), current, onNews = { tab = "News" }, onMarkets = { tab = "Markets" })
                "Markets" -> MarketsScreen(Modifier.padding(padding), current)
                "News" -> NewsScreen(Modifier.padding(padding))
                else -> PortfolioScreen(
                    Modifier.padding(padding), balance, position, entry, current, pnl, trades, side, qtyText, message,
                    onSide = { side = it }, onQty = { qtyText = it },
                    onOpen = {
                        if (position == 0) {
                            val qty = qtyText.toIntOrNull()?.coerceIn(1, 500) ?: 25
                            position = if (side == "BUY") qty else -qty
                            entry = current
                            trades++
                            message = "Simulated $side position opened."
                        } else message = "Close the current position before opening another."
                    },
                    onClose = {
                        if (position != 0) {
                            balance += pnl
                            position = 0
                            entry = 0.0
                            message = "Paper position closed. P&L added to wallet."
                        } else message = "There is no open position."
                    }
                )
            }
        }
    }
}

@Composable
private fun AppHeader(subtitle: String) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text("MARKETMIND", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Black, letterSpacing = 1.2.sp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("AI", color = Cyan, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp)
            Text("  •  $subtitle  •  TESTING APP", color = Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun HomeScreen(modifier: Modifier, current: Double, onNews: () -> Unit, onMarkets: () -> Unit) {
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        AppHeader("Powered by Aditya Kurulkar")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Market overview", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text("DEMO DATA", color = Color(0xFFFFC857), fontSize = 10.sp, fontWeight = FontWeight.Bold)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            IndexCard("NIFTY 50", "24,850.00", "+0.42%", true, Modifier.weight(1f))
            IndexCard("SENSEX", "81,320.45", "+0.31%", true, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            IndexCard("BANK NIFTY", "56,240.10", "-0.18%", false, Modifier.weight(1f))
            IndexCard("INDIA VIX", "14.25", "-2.10%", true, Modifier.weight(1f))
        }
        CardBox {
            Text("MarketMind insight", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text("Neutral market conditions", color = Color(0xFFFFC857), fontWeight = FontWeight.Bold)
            Text("This testing build does not calculate live signals. Connect a licensed market-data provider before using real-time indicators or forecasts.", color = Muted, fontSize = 12.sp)
            Button(onClick = onMarkets, modifier = Modifier.fillMaxWidth()) { Text("Explore markets") }
        }
        CardBox {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Market news", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                TextButton(onClick = onNews) { Text("View all") }
            }
            Text("Read the latest business and stock-market headlines in the News tab.", color = Muted, fontSize = 12.sp)
            OutlinedButton(onClick = onNews, modifier = Modifier.fillMaxWidth()) { Text("Open live news feed") }
        }
        Text("Market prices shown here are sample values, not live exchange quotes.", color = Muted, fontSize = 10.sp)
    }
}

@Composable
private fun MarketsScreen(modifier: Modifier, current: Double) {
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AppHeader("Markets")
        Text("Indices", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        listOf(
            Triple("NIFTY 50", "24,850.00", "+0.42%"),
            Triple("NIFTY BANK", "56,240.10", "-0.18%"),
            Triple("SENSEX", "81,320.45", "+0.31%"),
            Triple("INDIA VIX", "14.25", "-2.10%"),
            Triple("NIFTY IT", "38,420.60", "+0.76%"),
            Triple("NIFTY AUTO", "23,105.20", "+0.24%")
        ).forEach { row ->
            CardBox {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column {
                        Text(row.first, color = Color.White, fontWeight = FontWeight.Bold)
                        Text("NSE index • sample quote", color = Muted, fontSize = 10.sp)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(row.second, color = Color.White, fontWeight = FontWeight.Bold)
                        Text(row.third, color = if (row.third.startsWith("+")) Green else Red, fontSize = 12.sp)
                    }
                }
            }
        }
        Text("Quotes are illustrative placeholders. Live NSE/BSE market data requires an authorised data provider.", color = Muted, fontSize = 11.sp)
    }
}

@Composable
private fun NewsScreen(modifier: Modifier) {
    val context = LocalContext.current
    var items by remember { mutableStateOf<List<MarketNewsItem>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var lastUpdated by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("All") }
    var refreshKey by remember { mutableIntStateOf(0) }

    LaunchedEffect(refreshKey) {
        loading = true
        error = ""
        val result = withContext(Dispatchers.IO) { loadMarketNews() }
        items = result.first
        error = result.second
        lastUpdated = SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault()).format(Date())
        loading = false
    }

    val filtered = items.filter {
        when (category) {
            "Markets" -> (it.title + it.summary).contains(Regex("market|nifty|sensex|stock|share|bse|nse", RegexOption.IGNORE_CASE))
            "Economy" -> (it.title + it.summary).contains(Regex("economy|RBI|inflation|GDP|rupee|policy", RegexOption.IGNORE_CASE))
            "Companies" -> (it.title + it.summary).contains(Regex("company|shares|IPO|earnings|results|bank|Tata|Reliance", RegexOption.IGNORE_CASE))
            else -> true
        }
    }

    Column(modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column {
                AppHeader("Market news")
                Text("Latest headlines • India", color = Muted, fontSize = 11.sp)
            }
            IconButton(onClick = { refreshKey++ }, enabled = !loading) {
                Text("↻", color = Cyan, fontSize = 25.sp)
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(if (loading) "Updating headlines…" else "LATEST UPDATES", color = Cyan, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            Text(lastUpdated.ifBlank { "Not updated yet" }, color = Muted, fontSize = 10.sp)
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("All", "Markets", "Economy", "Companies").forEach {
                FilterChip(selected = category == it, onClick = { category = it }, label = { Text(it, fontSize = 11.sp) })
            }
        }
        Spacer(Modifier.height(8.dp))
        if (loading && items.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Cyan) }
        } else if (items.isEmpty()) {
            Column(Modifier.fillMaxWidth().padding(top = 32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("News feed unavailable", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text(error.ifBlank { "Check your internet connection and try again." }, color = Muted, fontSize = 12.sp)
                Button(onClick = { refreshKey++ }) { Text("Try again") }
            }
        } else {
            if (error.isNotBlank()) Text(error, color = Color(0xFFFFC857), fontSize = 11.sp)
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                filtered.forEachIndexed { index, item ->
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable {
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(item.link))) }
                        },
                        colors = CardDefaults.cardColors(containerColor = Panel),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(item.source.ifBlank { "Market news" }.uppercase(), color = Cyan, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                Text(item.date, color = Muted, fontSize = 9.sp)
                            }
                            Text(item.title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, lineHeight = 20.sp)
                            if (item.summary.isNotBlank()) Text(item.summary.take(150), color = Muted, fontSize = 11.sp, lineHeight = 16.sp)
                            Text("Read original article  ↗", color = Cyan, fontSize = 10.sp)
                        }
                    }
                }
                if (filtered.isEmpty()) Text("No headlines in this category right now.", color = Muted, modifier = Modifier.padding(18.dp))
                Text("Headlines are fetched from Google News RSS and link to publisher pages. Updates depend on publisher feed availability and may be delayed.", color = Muted, fontSize = 10.sp)
            }
        }
    }
}

private suspend fun loadMarketNews(): Pair<List<MarketNewsItem>, String> {
    val feeds = listOf(
        "https://news.google.com/rss/search?q=Indian+stock+market+NSE+BSE+Nifty&hl=en-IN&gl=IN&ceid=IN:en",
        "https://news.google.com/rss/search?q=India+business+economy+RBI+markets&hl=en-IN&gl=IN&ceid=IN:en"
    )
    val all = mutableListOf<MarketNewsItem>()
    var failures = 0
    for (feed in feeds) {
        try {
            val connection = URL(feed).openConnection() as HttpURLConnection
            connection.connectTimeout = 10000
            connection.readTimeout = 12000
            connection.setRequestProperty("User-Agent", "MarketMindAI/0.2 Android")
            connection.connect()
            connection.inputStream.use { stream ->
                val parser = XmlPullParserFactory.newInstance().newPullParser()
                parser.setInput(stream, "UTF-8")
                var event = parser.eventType
                while (event != XmlPullParser.END_DOCUMENT) {
                    if (event == XmlPullParser.START_TAG && parser.name == "item") {
                        var title = ""
                        var link = ""
                        var date = ""
                        var source = ""
                        var summary = ""
                        var inner = parser.next()
                        while (!(inner == XmlPullParser.END_TAG && parser.name == "item") && inner != XmlPullParser.END_DOCUMENT) {
                            if (inner == XmlPullParser.START_TAG) {
                                when (parser.name) {
                                    "title" -> title = parser.nextText()
                                    "link" -> link = parser.nextText()
                                    "pubDate" -> date = parser.nextText()
                                    "source" -> source = parser.nextText()
                                    "description" -> summary = parser.nextText().replace(Regex("<[^>]*>"), "").replace("&nbsp;", " ").trim()
                                }
                            }
                            inner = parser.next()
                        }
                        if (title.isNotBlank() && link.startsWith("http")) {
                            all.add(MarketNewsItem(title.trim(), link.trim(), date.trim(), source.trim(), summary.trim()))
                        }
                    }
                    event = parser.next()
                }
            }
            connection.disconnect()
        } catch (_: Exception) {
            failures++
        }
    }
    val unique = all.distinctBy { it.title }.take(60)
    val message = if (unique.isEmpty()) "Unable to reach the news providers. Please retry when your connection is available." else if (failures > 0) "Some news sources could not be reached; showing the available headlines." else ""
    return Pair(unique, message)
}

@Composable
private fun PortfolioScreen(
    modifier: Modifier, balance: Double, position: Int, entry: Double, current: Double, pnl: Double, trades: Int,
    side: String, qtyText: String, message: String, onSide: (String) -> Unit, onQty: (String) -> Unit,
    onOpen: () -> Unit, onClose: () -> Unit
) {
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
        AppHeader("Portfolio & paper trading")
        CardBox {
            Text("Virtual balance", color = Muted, fontSize = 12.sp)
            Text("₹" + String.format(Locale.US, "%,.2f", balance), color = Green, fontSize = 28.sp, fontWeight = FontWeight.Bold)
            Text("Starting capital ₹5,00,000 • Simulation only", color = Muted, fontSize = 11.sp)
        }
        CardBox {
            Text("Positions", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text(if (position == 0) "No open positions" else (if (position > 0) "LONG " else "SHORT ") + kotlin.math.abs(position) + " units • NIFTY demo", color = Color.White)
            Text("Entry: " + if (position == 0) "—" else String.format(Locale.US, "%.2f", entry), color = Muted, fontSize = 12.sp)
            Text("Demo LTP: " + String.format(Locale.US, "%.2f", current), color = Muted, fontSize = 12.sp)
            Text("Unrealised P&L: ₹" + String.format(Locale.US, "%,.2f", pnl), color = if (pnl >= 0) Green else Red, fontWeight = FontWeight.Bold)
        }
        CardBox {
            Text("Place paper order", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = side == "BUY", onClick = { onSide("BUY") }, label = { Text("BUY") })
                FilterChip(selected = side == "SELL", onClick = { onSide("SELL") }, label = { Text("SELL") })
            }
            OutlinedTextField(value = qtyText, onValueChange = onQty, label = { Text("Quantity") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Button(onClick = onOpen, modifier = Modifier.fillMaxWidth()) { Text("Open $side position") }
            OutlinedButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) { Text("Close position") }
            Text(message, color = Muted, fontSize = 11.sp)
            Text("Paper orders completed: $trades", color = Muted, fontSize = 11.sp)
        }
        Text("No broker connection. No real orders are transmitted.", color = Color(0xFFFFC857), fontSize = 11.sp)
    }
}

@Composable
private fun IndexCard(name: String, price: String, change: String, positive: Boolean, modifier: Modifier = Modifier) {
    Card(modifier, colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(name, color = Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            Text(price, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text(change, color = if (positive) Green else Red, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun CardBox(content: @Composable ColumnScope.() -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}
