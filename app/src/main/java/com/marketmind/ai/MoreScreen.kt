package com.marketmind.ai

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun MoreScreen(state: UiState, vm: TradeViewModel) {
    var sub by rememberSaveable { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = sub, containerColor = BgDark, contentColor = Green) {
            listOf("Alerts", "World", "News", "Settings").forEachIndexed { i, t ->
                Tab(selected = sub == i, onClick = { sub = i }, text = { Text(t) })
            }
        }
        when (sub) {
            0 -> AlertsPane(state, vm)
            1 -> WorldPane(state)
            2 -> NewsPane(state, vm)
            else -> SettingsPane(state, vm)
        }
    }
}

@Composable
fun AlertsPane(state: UiState, vm: TradeViewModel) {
    var picked by remember { mutableStateOf(INDICES[0]) }
    var above by remember { mutableStateOf(true) }
    var price by remember { mutableStateOf("") }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            SectionCard("New price alert", "Checked every 5 seconds while the app is open") {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(vm.allInstruments(), key = { it.key }) { i ->
                        Chip(i.symbol, picked.key == i.key, { picked = i })
                    }
                }
                state.quotes[picked.key]?.let { Text("Now ${money(it.ltp)}", fontSize = 12.sp, color = TextDim) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip("Goes above", above, { above = true }, Green)
                    Chip("Falls below", !above, { above = false }, Red)
                }
                NumField("Price", price, { price = it }, Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                Button(onClick = { vm.addAlert(picked, above, price.num() ?: 0.0); price = "" }) { Text("Add alert") }
                Hint("Alerts do not run when the app is closed.")
            }
        }
        items(state.alerts, key = { it.id }) { a ->
            AppCard(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${a.symbol} ${if (a.above) "above" else "below"} ${money(a.price)}", fontWeight = FontWeight.SemiBold)
                        Text(if (a.triggered) "Triggered" else "Waiting", fontSize = 12.sp, color = if (a.triggered) Green else TextDim)
                    }
                    TextButton(onClick = { vm.deleteAlert(a.id) }) { Text("Delete") }
                }
            }
        }
    }
}

@Composable
fun NewsPane(state: UiState, vm: TradeViewModel) {
    val uri = LocalUriHandler.current
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Market headlines (last 24h)", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = { vm.refreshNews() }) { Text(if (state.newsLoading) "Loading..." else "Refresh") }
            }
            Hint("Tone tags come from a simple keyword check on the headline and are only a rough hint. Read the story before acting on it.")
            state.newsError?.let { Hint("Could not load news: $it", Red) }
        }
        items(state.news) { n ->
            val c = when (n.tone) { "Positive" -> Green; "Negative" -> Red; "Mixed" -> Amber; else -> TextDim }
            AppCard(Modifier.fillMaxWidth().clickable { if (n.link.isNotBlank()) uri.openUri(n.link) }) {
                Text(n.title, fontSize = 14.sp)
                if (n.impact.isNotBlank()) Text(n.impact, fontSize = 12.sp, color = Amber)
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill(n.tone, c)
                    if (n.severity >= 2) Pill("Big impact", Amber)
                    Text("${n.source}  ${n.time}", fontSize = 11.sp, color = TextDim)
                }
            }
        }
    }
}

@Composable
fun SettingsPane(state: UiState, vm: TradeViewModel) {
    val s = state.settings
    val ctx = LocalContext.current
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.saveSettings(s.copy(bgAlerts = true))
        else vm.toast("Notification permission denied. Allow it in Android settings to get alerts.")
    }
    fun enableBackground() {
        val needs = Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (needs) permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) else vm.saveSettings(s.copy(bgAlerts = true))
    }
    var token by remember(s.token) { mutableStateOf(s.token) }
    var capital by remember { mutableStateOf(s.capital.toString()) }
    var risk by remember { mutableStateOf(s.riskPct.toString()) }
    var daily by remember { mutableStateOf(s.dailyLossPct.toString()) }
    var rr by remember { mutableStateOf(s.rr.toString()) }
    var maxTrades by remember { mutableStateOf(s.maxTrades.toString()) }
    var maxLosses by remember { mutableStateOf(s.maxLosses.toString()) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            SectionCard("Live data: Upstox or FYERS") {
                Hint("Paste a token to get live NSE prices. Upstox: its long-lived read-only Analytics Token works (generate it in your Upstox developer account); the daily access token also works. FYERS: use the FYERS login helper below, or paste \"APPID-100:ACCESS_TOKEN\" (with the colon). FYERS tokens expire every day at 6:30 AM. This app only reads prices and never places orders.")
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    token, { token = it.trim() }, label = { Text("Token (Upstox, or FYERS as APPID:TOKEN)") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
                )
                Hint("Stored only on this phone.")
                Text(state.status, fontSize = 12.sp, color = if (state.live) Green else Amber)
            }
        }
        item {
            var appId by rememberSaveable { mutableStateOf("") }
            var secret by remember { mutableStateOf("") } // never saved
            var redirect by rememberSaveable { mutableStateOf("https://trade.fyers.in/api-login/redirect-uri/index.html") }
            var pasted by remember { mutableStateOf("") }
            var msg by remember { mutableStateOf("") }
            val ctx = LocalContext.current
            SectionCard("FYERS login helper", "Get today's FYERS token inside the app") {
                Hint("One time: create an app at FYERS (myapi.fyers.in), allow Market Data, and set its Redirect URL to the address below. Each trading day: 1) open the FYERS login, 2) log in, 3) copy the address your browser lands on (it contains auth_code=) and paste it here, 4) tap Get token. Your App Secret is used once and is not stored.")
                OutlinedTextField(appId, { appId = it.trim() }, label = { Text("App ID (like ABCD1234E5-100)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(redirect, { redirect = it.trim() }, label = { Text("Redirect URL (must match your FYERS app)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(secret, { secret = it.trim() }, label = { Text("App Secret") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                Button(enabled = appId.isNotBlank() && redirect.isNotBlank(), onClick = {
                    try {
                        ctx.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(Fyers.loginUrl(appId, redirect))))
                    } catch (e: Exception) { msg = "Could not open the browser." }
                }) { Text("1. Open FYERS login") }
                OutlinedTextField(pasted, { pasted = it }, label = { Text("Paste the address (or auth_code)") }, modifier = Modifier.fillMaxWidth())
                Button(enabled = appId.isNotBlank() && secret.isNotBlank() && pasted.isNotBlank(), onClick = {
                    msg = "Working..."
                    vm.fyersLogin(appId, secret, pasted) { m -> msg = m; if (m.startsWith("FYERS token saved")) { secret = ""; pasted = "" } }
                }) { Text("2. Get token") }
                if (msg.isNotEmpty()) Text(msg, fontSize = 12.sp, color = if (msg.startsWith("Login failed")) Red else Green)
            }
        }
        item {
            SectionCard("Your trading rules", "These drive position sizing and the discipline warnings") {
                NumField("Trading capital (₹)", capital, { capital = it }, Modifier.fillMaxWidth())
                NumField("Risk per trade (% of capital)", risk, { risk = it }, Modifier.fillMaxWidth())
                NumField("Daily loss limit (% of capital)", daily, { daily = it }, Modifier.fillMaxWidth())
                NumField("Default reward:risk", rr, { rr = it }, Modifier.fillMaxWidth())
                NumField("Max trades per day", maxTrades, { maxTrades = it.filter(Char::isDigit) }, Modifier.fillMaxWidth())
                NumField("Stop after this many losses in a row", maxLosses, { maxLosses = it.filter(Char::isDigit) }, Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Button(onClick = {
                    vm.saveSettings(
                        s.copy(
                            token = token,
                            capital = capital.num()?.takeIf { it > 0 } ?: s.capital,
                            riskPct = risk.num()?.takeIf { it > 0 } ?: s.riskPct,
                            dailyLossPct = daily.num()?.takeIf { it > 0 } ?: s.dailyLossPct,
                            rr = rr.num()?.takeIf { it > 0 } ?: s.rr,
                            maxTrades = maxTrades.toIntOrNull()?.takeIf { it > 0 } ?: s.maxTrades,
                            maxLosses = maxLosses.toIntOrNull()?.takeIf { it > 0 } ?: s.maxLosses,
                        ),
                    )
                }) { Text("Save") }
                Hint("The rules are advisory warnings. Only you can stop yourself from taking another trade.")
            }
        }
        item {
            SectionCard("Background alerts", "Get notified even when the app is closed") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Watch the market for me", fontWeight = FontWeight.SemiBold)
                        Text("Price alerts, stop-loss, +1R and target alerts for tracked trades", fontSize = 12.sp, color = TextDim)
                    }
                    Switch(
                        checked = s.bgAlerts,
                        onCheckedChange = { on -> if (on) enableBackground() else vm.saveSettings(s.copy(bgAlerts = false)) },
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Alert me to A-grade setups", fontWeight = FontWeight.SemiBold)
                        Text("Scans your watchlist every minute from 9:30 to 15:00 and sends entry, stop, target and size", fontSize = 12.sp, color = TextDim)
                    }
                    Switch(checked = s.setupAlerts, onCheckedChange = { vm.saveSettings(s.copy(setupAlerts = it)) })
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.sendTestNotification() }) { Text("Send test alert") }
                    OutlinedButton(onClick = {
                        try {
                            ctx.startActivity(Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        } catch (e: Exception) {
                            vm.toast("Open Android Settings > Apps > Market Mind AI > Battery > Unrestricted")
                        }
                    }) { Text("Battery settings") }
                }
                Spacer(Modifier.height(6.dp))
                Hint("For reliable alerts set the app's battery use to Unrestricted. On Xiaomi, Oppo, Vivo, Realme and Samsung phones also allow auto-start and remove the app from any sleeping or battery-saver list. Android may still pause apps in deep sleep, and alerts need an internet connection and a valid Upstox token.")
                Hint("Alerts only tell you to look. They never place orders. You decide and trade in your broker app.")
            }
        }
        item {
            Hint("Market Mind AI is an educational decision-support tool. Signals, plans and simulations are rule-based maths on recent prices, not predictions or advice. Trading, especially intraday and options, can lose money quickly.")
        }
    }
}
