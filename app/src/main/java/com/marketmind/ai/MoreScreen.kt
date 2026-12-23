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
    // FYERS login
    val savedFyers = remember { FyersVault.load(ctx) }
    var appId by rememberSaveable { mutableStateOf(savedFyers?.appId ?: "") }
    var redirect by rememberSaveable { mutableStateOf(savedFyers?.redirect ?: "https://trade.fyers.in/api-login/redirect-uri/index.html") }
    var secret by remember { mutableStateOf(savedFyers?.secret ?: "") }
    var editing by rememberSaveable { mutableStateOf(savedFyers == null) }
    var manual by rememberSaveable { mutableStateOf(false) }
    var pasted by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    fun rememberFyers(): Boolean = try {
        FyersVault.save(ctx, FyersCreds(appId, redirect, secret))
        true
    } catch (e: Exception) {
        msg = "Could not save the FYERS details on this phone."
        false
    }
    fun finishFyers(c: FyersCreds, codeOrAddress: String) {
        busy = true
        msg = ""
        vm.fyersLogin(c.appId, c.secret, codeOrAddress) { m ->
            busy = false
            msg = m
            if (m.startsWith("FYERS token saved")) { pasted = ""; manual = false; editing = false }
        }
    }
    val fyersLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val code = res.data?.getStringExtra(FyersLoginActivity.EXTRA_CODE)
        val creds = FyersVault.load(ctx)
        when {
            code == null -> msg = res.data?.getStringExtra(FyersLoginActivity.EXTRA_ERROR)?.let { "Login failed: $it" } ?: "Login cancelled."
            creds == null -> msg = "Login failed: enter your FYERS details again."
            else -> finishFyers(creds, code)
        }
    }
    var token by remember(s.token) { mutableStateOf(s.token) }
    var capital by remember { mutableStateOf(s.capital.toString()) }
    var risk by remember { mutableStateOf(s.riskPct.toString()) }
    var daily by remember { mutableStateOf(s.dailyLossPct.toString()) }
    var rr by remember { mutableStateOf(s.rr.toString()) }
    var maxTrades by remember { mutableStateOf(s.maxTrades.toString()) }
    var maxLosses by remember { mutableStateOf(s.maxLosses.toString()) }
    var minScore by remember { mutableStateOf(s.minScore.toString()) }
    var minRR by remember { mutableStateOf(s.minRR.toString()) }
    var maxOpen by remember { mutableStateOf(s.maxOpen.toString()) }
    var dayTarget by remember { mutableStateOf(s.profitTargetPct.toString()) }
    var fnoCap by remember { mutableStateOf("%.0f".format(s.fnoCapital)) }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) vm.exportBackup { text -> (ctx.contentResolver.openOutputStream(uri, "wt") ?: error("The file could not be opened")).use { it.write(text.toByteArray()) } }
    }
    val opener = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importBackup { (ctx.contentResolver.openInputStream(uri) ?: error("The file could not be opened")).use { it.readBytes().decodeToString() } }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            SectionCard("Live data: Upstox or FYERS") {
                Hint("Paste a token to get live NSE prices. Upstox: its long-lived read-only Analytics Token works (generate it in your Upstox developer account); the daily access token also works. FYERS: tap Connect FYERS below, or paste \"APPID-100:ACCESS_TOKEN\" (with the colon). FYERS tokens expire every day at 6:30 AM. This app only reads prices and never places orders.")
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    token, { token = it.trim() }, label = { Text("Token (Upstox, or FYERS as APPID:TOKEN)") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
                )
                Hint("Stored only on this phone.")
                Text(state.status, fontSize = 12.sp, color = if (state.live) Green else Amber)
                if (state.usage.isNotBlank()) Hint(state.usage + ". Background scans stop before the limit so that stop-loss checks can continue.")
            }
        }
        item {
            SectionCard("Connect FYERS", "One tap, then log in on the FYERS page") {
                if (editing) {
                    Hint("One time: create an app at FYERS (myapi.fyers.in), allow Market Data, and set its Redirect URL to the address below.")
                    OutlinedTextField(appId, { appId = it.trim() }, label = { Text("App ID (like ABCD1234E5-100)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(redirect, { redirect = it.trim() }, label = { Text("Redirect URL (must match your FYERS app)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(secret, { secret = it.trim() }, label = { Text("App Secret") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                    Hint("Saved only on this phone, with the App Secret encrypted. Your OTP and PIN are typed on the FYERS page and never saved.")
                } else {
                    Text("App ID $appId", fontSize = 12.sp, color = TextDim)
                }
                Button(enabled = !busy && appId.isNotBlank() && redirect.isNotBlank() && secret.isNotBlank(), onClick = {
                    if (rememberFyers()) {
                        msg = ""
                        fyersLauncher.launch(FyersLoginActivity.intent(ctx, appId, redirect))
                    }
                }) { Text(if (busy) "Connecting..." else "Connect FYERS") }
                if (msg.isNotEmpty()) Text(msg, fontSize = 12.sp, color = if (msg.startsWith("FYERS token saved")) Green else Red)
                Hint("Do this once each trading day, after 6:30 AM.")
                Row {
                    if (!editing) {
                        TextButton(onClick = { editing = true }) { Text("Change details") }
                        TextButton(onClick = { FyersVault.clear(ctx); appId = ""; secret = ""; msg = ""; editing = true }) { Text("Forget") }
                    }
                    TextButton(onClick = { manual = !manual }) { Text(if (manual) "Hide paste" else "Paste instead") }
                }
                if (manual) {
                    Hint("Use this only if the FYERS page does not load inside the app. Log in using the browser, copy the full address you land on (it contains auth_code=), and paste it here straight away. Each code works once.")
                    OutlinedButton(enabled = appId.isNotBlank() && redirect.isNotBlank(), onClick = {
                        try {
                            ctx.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(Fyers.loginUrl(appId, redirect))))
                        } catch (e: Exception) { msg = "Could not open the browser." }
                    }) { Text("Open in browser") }
                    OutlinedTextField(pasted, { pasted = it }, label = { Text("Paste the address (or auth_code)") }, modifier = Modifier.fillMaxWidth())
                    Button(enabled = !busy && appId.isNotBlank() && secret.isNotBlank() && pasted.isNotBlank(), onClick = {
                        if (rememberFyers()) finishFyers(FyersCreds(appId, redirect, secret), pasted)
                    }) { Text("Get token") }
                }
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
                Spacer(Modifier.height(10.dp))
                Text("Paper trading", fontWeight = FontWeight.SemiBold)
                NumField("Minimum setup score to trade (60 to 100)", minScore, { minScore = it.filter(Char::isDigit) }, Modifier.fillMaxWidth())
                NumField("Minimum reward:risk after costs", minRR, { minRR = it }, Modifier.fillMaxWidth())
                NumField("Max open positions per account", maxOpen, { maxOpen = it.filter(Char::isDigit) }, Modifier.fillMaxWidth())
                NumField("Daily profit target % (0 = off)", dayTarget, { dayTarget = it }, Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Separate futures and options account", Modifier.weight(1f), fontSize = 14.sp)
                    Switch(checked = s.fnoAccount, onCheckedChange = { vm.saveSettings(s.copy(fnoAccount = it)) })
                }
                NumField("Futures and options virtual capital (₹)", fnoCap, { fnoCap = it }, Modifier.fillMaxWidth())
                Hint("A new capital amount applies after you reset that paper account. A higher minimum score means fewer trades. At 90 there may be none for days.")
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
                            minScore = minScore.toIntOrNull()?.coerceIn(60, 100) ?: s.minScore,
                            minRR = minRR.num()?.takeIf { it > 0 } ?: s.minRR,
                            maxOpen = maxOpen.toIntOrNull()?.takeIf { it > 0 } ?: s.maxOpen,
                            profitTargetPct = dayTarget.num()?.takeIf { it >= 0 } ?: s.profitTargetPct,
                            fnoCapital = fnoCap.num()?.takeIf { it > 0 } ?: s.fnoCapital,
                        ),
                    )
                }) { Text("Save") }
                Hint("The rules are advisory warnings. Only you can stop yourself from taking another trade.")
            }
        }
        item {
            SectionCard("Backup", "Keep a copy of your journal, alerts, watchlist, settings and paper trades") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { saver.launch("MarketMindAI backup ${java.time.LocalDate.now(IST)}.json") }) { Text("Save backup") }
                    OutlinedButton(onClick = { opener.launch(arrayOf("*/*")) }) { Text("Restore") }
                }
                Hint("The file does not contain your broker login or App Secret. Restoring adds to what is here and deletes nothing.")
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
                        Text("Alert me to strong setups", fontWeight = FontWeight.SemiBold)
                        Text("Scans every minute from 9:30 to 15:00 and, at your minimum score or above, sends entry, stop, target and size", fontSize = 12.sp, color = TextDim)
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
                Hint("For reliable alerts set the app's battery use to Unrestricted. On Xiaomi, Oppo, Vivo, Realme and Samsung phones also allow auto-start and remove the app from any sleeping or battery-saver list. Android may still pause apps in deep sleep, and alerts need an internet connection and a valid FYERS or Upstox login.")
                Hint("Alerts only tell you to look. They never place orders. You decide and trade in your broker app.")
            }
        }
        item {
            Hint("Market Mind AI is an educational decision-support tool. Signals, plans and simulations are rule-based maths on recent prices, not predictions or advice. Trading, especially intraday and options, can lose money quickly.")
        }
    }
}
