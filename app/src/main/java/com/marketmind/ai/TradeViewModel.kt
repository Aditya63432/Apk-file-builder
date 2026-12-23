package com.marketmind.ai

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.Random
import kotlin.math.abs
import kotlin.math.exp

data class UiState(
    val settings: Settings,
    val watchlist: List<Instrument>,
    val journal: List<JournalEntry>,
    val alerts: List<PriceAlert>,
    val positions: List<Position>,
    val quotes: Map<String, Quote> = emptyMap(),
    val live: Boolean = false,
    val status: String = "Demo mode: add your Upstox or FYERS token in More > Settings for live prices",
    val lastUpdate: String = "",
    val selected: Instrument = INDICES[0],
    val candles: List<Candle> = emptyList(),
    val tech: Tech? = null,
    val scan: List<ScanItem> = emptyList(),
    val scanTime: String = "",
    val scanning: Boolean = false,
    val screen: List<CrossResult> = emptyList(),
    val screenTime: String = "",
    val screening: Boolean = false,
    val paper: PaperBook = PaperBook(100000.0),
    val paperFno: PaperBook = PaperBook(1_000_000.0),
    val brain: BrainResult? = null,
    val closed: List<ClosedTrade> = emptyList(), // every finished paper trade ever, both accounts
    val rejects: List<Reject> = emptyList(),
    val versions: List<StrategyVersion> = emptyList(),
    val usage: String = "",
    val pivots: Pivots? = null,
    val news: List<NewsItem> = emptyList(),
    val newsLoading: Boolean = false,
    val newsError: String? = null,
    val prefill: Prefill? = null,
    val toast: String? = null,
)

class TradeViewModel(app: Application) : AndroidViewModel(app) {
    private val store = Store(app)
    private val rnd = Random()
    private val demoPrices = HashMap<String, Double>()
    private val demoBase = HashMap<String, Double>()

    private val _state = MutableStateFlow(
        UiState(
            settings = store.loadSettings(),
            watchlist = store.loadWatchlist(),
            journal = store.loadJournal(),
            alerts = store.loadAlerts(),
            positions = store.loadPositions(),
            paper = store.loadPaper(store.loadSettings().capital),
            paperFno = store.loadPaper(store.loadSettings().fnoCapital, FNO),
        ),
    )
    val state: StateFlow<UiState> = _state.asStateFlow()

    private fun minutesLeft(): Int { val n = ZonedDateTime.now(IST); return (15 * 60 + 30 - n.hour * 60 - n.minute).coerceIn(0, 375) }

    /** 5 seconds while the daily request budget allows it, otherwise 15. */
    private fun pollGap(): Long {
        val t = _state.value.settings.token
        return when {
            t.isBlank() -> 5_000
            !marketOpenNow() -> 30_000
            Market.isFyers(t) && !Gates.fyers.roomForFastPrices(minutesLeft()) -> 15_000
            else -> 5_000
        }
    }

    init {
        viewModelScope.launch {
            while (true) {
                pollQuotes()
                refreshPaper()
                delay(pollGap())
            }
        }
        viewModelScope.launch {
            while (true) {
                refreshCandlesNow()
                delay(20_000)
            }
        }
        viewModelScope.launch {
            while (true) {
                refreshLevelsNow()
                delay(600_000)
            }
        }
        viewModelScope.launch {
            delay(3_000)
            while (true) {
                val s = _state.value.settings
                if (s.token.isBlank() || marketOpenNow()) runScan()
                loadHistory()
                delay(60_000)
            }
        }
        viewModelScope.launch {
            delay(6_000)
            while (true) {
                runScreen()
                delay(1_800_000)
            }
        }
        refreshNews()
        applyBackground()
    }

    private fun marketOpenNow(): Boolean {
        val now = ZonedDateTime.now(IST)
        if (now.dayOfWeek.value >= 6) return false
        val m = now.hour * 60 + now.minute
        return m >= 9 * 60 + 15 && m < 15 * 60 + 30
    }

    private var screeningNow = false
    private var lastScreenMs = 0L

    fun screenNow(force: Boolean = false) {
        if (!force && System.currentTimeMillis() - lastScreenMs < 300_000) return
        viewModelScope.launch { runScreen() }
    }

    /** Daily fast/slow SMA crossover screen over the indices and watchlist. */
    private suspend fun runScreen() {
        if (screeningNow) return
        screeningNow = true
        _state.update { it.copy(screening = true) }
        try {
            val s = _state.value
            val demo = s.settings.token.isBlank()
            val today = LocalDate.now(IST)
            val res = Screener.screen(INDICES + s.watchlist, s.settings.smaFast, s.settings.smaSlow, 3, false) { inst ->
                try {
                    if (demo) demoDaily(inst) else {
                        Market.daily(inst.key, s.settings.token, today.minusDays(420), today)
                    }
                } catch (e: Exception) {
                    null
                }
            }
            val now = ZonedDateTime.now(IST)
            lastScreenMs = System.currentTimeMillis()
            _state.update { it.copy(screen = res, screenTime = "%02d:%02d".format(now.hour, now.minute)) }
        } finally {
            screeningNow = false
            _state.update { it.copy(screening = false) }
        }
    }

    private fun demoDaily(i: Instrument): List<Candle> {
        val n = 300
        val r = Random(i.key.hashCode().toLong())
        var p = baseFor(i)
        var drift = 0.0
        val day = 86_400_000L
        val now = System.currentTimeMillis()
        return (0 until n).map { k ->
            if (k % 40 == 0) drift = (r.nextGaussian()) * 0.0015
            val o = p
            p *= 1 + drift + r.nextGaussian() * 0.011
            Candle(now - (n - k + 1) * day, o, maxOf(o, p) * 1.003, minOf(o, p) * 0.997, p, 100000.0)
        }
    }

    private var scanning = false
    private var lastScanMs = 0L

    fun scanNow(force: Boolean = false) {
        if (!force && System.currentTimeMillis() - lastScanMs < 30_000) return
        viewModelScope.launch { runScan() }
    }

    /** Analyses the indices and every watchlist stock so the Advisor tab can rank them. */
    private suspend fun runScan() {
        if (scanning) return
        scanning = true
        _state.update { it.copy(scanning = true) }
        try {
            val s = _state.value
            val ses = Indicators.session(ZonedDateTime.now(IST))
            val disc = Analysis.discipline(s.journal, s.settings)
            if (s.settings.token.isNotBlank()) {
                val b = Brain.scan(s.settings, s.watchlist, ZonedDateTime.now(IST))
                lastScanMs = System.currentTimeMillis()
                val t = Instant.ofEpochMilli(b.at).atZone(IST)
                _state.update { it.copy(scan = b.items, brain = b, scanTime = "%02d:%02d".format(t.hour, t.minute)) }
                return
            }
            val out = ArrayList<ScanItem>()
            for (inst in INDICES + s.watchlist) {
                val candles = demoCandles(inst)
                val tech = Analysis.analyze(candles)
                if (tech != null) {
                    val ltp = _state.value.quotes[inst.key]?.ltp ?: tech.last
                    val long = tech.score >= 0
                    val plan = Analysis.buildPlan(tech, candles, ltp, long, s.settings.rr, null)
                    val risk = Analysis.plan(s.settings.capital, s.settings.riskPct, ltp, plan.stop, s.settings.rr, long)
                    val checks = Analysis.checklist(tech, plan, if (inst.isIndex) 1 else risk.qty, ses, disc)
                    val (grade, _) = Analysis.grade(checks)
                    val setup = ScoreEngine.score(ScoreInput(inst, long, tech, candles, _state.value.quotes[inst.key], System.currentTimeMillis(), if (inst.isIndex) null else candles, sessionQuality = ses.quality, demo = true))
                    out.add(ScanItem(inst, tech, plan, long, risk.qty, risk.riskAmount, grade, checks, setup))
                }
            }
            val now = ZonedDateTime.now(IST)
            lastScanMs = System.currentTimeMillis()
            _state.update { it.copy(scan = out, brain = null, scanTime = "%02d:%02d".format(now.hour, now.minute)) }
        } finally {
            scanning = false
            _state.update { it.copy(scanning = false) }
        }
    }

    fun applyBackground() {
        val ctx = getApplication<Application>()
        val st = _state.value.settings
        if (st.bgAlerts || st.paperAuto) MonitorService.start(ctx) else MonitorService.stop(ctx)
    }

    // ---------------- paper trading ----------------
    fun refreshPaper() {
        val cap = _state.value.settings.capital
        val b = store.loadPaper(cap)
        val f = store.loadPaper(_state.value.settings.fnoCapital, FNO)
        val usage = _state.value.settings.token.let { if (it.isBlank()) "" else Gates.of(it).let { g -> "%,d of %,d data requests used today".format(g.usedToday(), g.dailyLimit()) } }
        val before = _state.value
        if (b != before.paper || f != before.paperFno || usage != before.usage) _state.update { it.copy(paper = b, paperFno = f, usage = usage) }
        if (b.trades.size != before.paper.trades.size || f.trades.size != before.paperFno.trades.size) viewModelScope.launch { loadHistory() }
    }

    private suspend fun loadHistory() {
        val s = _state.value
        val open = (s.paper.positions + s.paperFno.positions).map { it.id }.toSet()
        val (closed, rejects, versions) = withContext(Dispatchers.IO) { Triple(Learning.closed(store.allPaperTrades(), open), store.loadRejects(), store.versions()) }
        _state.update { it.copy(closed = closed, rejects = rejects, versions = versions) }
    }

    fun ask(question: String): String {
        val s = _state.value
        return Assistant.answer(question, AssistantFacts(s.brain, s.settings, s.closed, s.paper.positions + s.paperFno.positions, s.rejects, s.live, System.currentTimeMillis()))
    }

    /** Applies an approved change and records it as a new strategy version, so results before and after are kept apart. */
    fun setPaused(strategy: String, paused: Boolean) {
        val s = _state.value.settings
        val v = maxOf(s.strategyVersion, _state.value.versions.maxOfOrNull { it.version } ?: 0) + 1
        store.addVersion(v, (if (paused) "Paused" else "Resumed") + " \"$strategy\"")
        saveSettings(s.copy(pausedStrategies = if (paused) s.pausedStrategies + strategy else s.pausedStrategies - strategy, strategyVersion = v))
        viewModelScope.launch { loadHistory() }
    }

    fun exportBackup(write: (String) -> Unit) {
        viewModelScope.launch {
            try { withContext(Dispatchers.IO) { write(store.exportBackup()) }; toast("Backup saved") } catch (e: Exception) { toast("Backup failed: ${e.message}") }
        }
    }

    fun importBackup(read: () -> String) {
        viewModelScope.launch {
            try {
                val m = withContext(Dispatchers.IO) { store.importBackup(read()) }
                _state.update {
                    it.copy(settings = store.loadSettings(), watchlist = store.loadWatchlist(), journal = store.loadJournal(), alerts = store.loadAlerts(), positions = store.loadPositions(), toast = m)
                }
                refreshPaper(); loadHistory(); applyBackground()
            } catch (e: Exception) { toast("Restore failed: ${e.message}") }
        }
    }

    /** Starts the account again. Finished trades stay in the permanent history and in the learning reports. */
    fun resetPaper(acct: String = MAIN) {
        val cap = if (acct == FNO) _state.value.settings.fnoCapital else _state.value.settings.capital
        store.updatePaper(cap, acct) { PaperBook(cap) }
        refreshPaper()
        toast("Paper account reset to ${money(cap)}. Old trades are kept in the history.")
    }

    fun closePaperNow(id: Long, acct: String = MAIN) {
        val s = _state.value
        val pos = (if (acct == FNO) s.paperFno else s.paper).positions.firstOrNull { it.id == id } ?: return
        val ltp = s.quotes[pos.key]?.ltp
        if (ltp == null) {
            toast("No live price for ${pos.symbol} right now")
            return
        }
        store.updatePaper(if (acct == FNO) s.settings.fnoCapital else s.settings.capital, acct) { PaperEngine.closeManual(it, id, ltp, ZonedDateTime.now(IST)) }
        refreshPaper()
    }

    fun sendTestNotification() {
        val ctx = getApplication<Application>()
        Notifier.createChannels(ctx)
        val ok = Notifier.alert(ctx, "Test alert from Market Mind AI", "If you can see this, trade alerts will reach you.")
        toast(if (ok) "Test notification sent" else "Notifications are blocked. Allow them in Android settings.")
    }

    fun allInstruments(): List<Instrument> = INDICES + _state.value.watchlist

    // ---------------- live / demo quotes ----------------
    private suspend fun pollQuotes() {
        val s = _state.value
        val all = INDICES + s.watchlist
        if (s.settings.token.isBlank()) {
            demoTick(all)
            return
        }
        try {
            val optKeys = (s.paper.positions + s.paperFno.positions).map { it.key }.filter { k -> all.none { it.key == k } }
            val m = Market.ltp((all.map { it.key } + optKeys).distinct(), s.settings.token)
            val now = ZonedDateTime.now(IST)
            _state.update { st ->
                val merged = HashMap<String, Quote>()
                for (i in all) {
                    val q = m[i.key] ?: continue
                    val prev = q.prevClose ?: st.quotes[i.key]?.prevClose
                    merged[i.key] = q.copy(prevClose = prev)
                }
                for (k in optKeys) m[k]?.let { merged[k] = it }
                st.copy(
                    quotes = merged, live = true,
                    status = if (merged.isEmpty()) "Connected, but no prices returned. Check instrument keys." else "LIVE from ${Market.providerName(s.settings.token)}",
                    lastUpdate = "%02d:%02d:%02d".format(now.hour, now.minute, now.second),
                )
            }
            checkAlerts()
            checkPositions()
        } catch (e: Exception) {
            _state.update { it.copy(live = false, status = "${Market.providerName(s.settings.token)} error: ${e.message ?: "unknown"}") }
        }
    }

    private fun baseFor(i: Instrument): Double = demoBase.getOrPut(i.key) {
        when (i.symbol) {
            "NIFTY 50" -> 25000.0
            "BANKNIFTY" -> 55000.0
            else -> 300.0 + (Math.abs(i.symbol.hashCode()) % 3000)
        }
    }

    private fun demoTick(all: List<Instrument>) {
        val now = ZonedDateTime.now(IST)
        val q = HashMap<String, Quote>()
        for (i in all) {
            val base = baseFor(i)
            val p = demoPrices.getOrPut(i.key) { base }
            val np = p * (1 + rnd.nextGaussian() * 0.0006)
            demoPrices[i.key] = np
            q[i.key] = Quote(np, base)
        }
        _state.update {
            it.copy(
                quotes = q, live = false,
                status = "Demo mode: simulated prices. Add your Upstox or FYERS token in More > Settings for live data",
                lastUpdate = "%02d:%02d:%02d".format(now.hour, now.minute, now.second),
            )
        }
        checkAlerts()
        checkPositions()
    }

    // ---------------- candles + analysis + levels ----------------
    fun select(i: Instrument) {
        _state.update { it.copy(selected = i, candles = emptyList(), tech = null, pivots = null) }
        viewModelScope.launch { refreshCandlesNow(); refreshLevelsNow() }
    }

    private suspend fun refreshCandlesNow() {
        val s = _state.value
        val inst = s.selected
        try {
            val candles = if (s.settings.token.isBlank()) demoCandles(inst) else Market.intraday(inst.key, s.settings.token)
            if (_state.value.selected.key == inst.key) {
                _state.update { it.copy(candles = candles, tech = Analysis.analyze(candles)) }
            }
        } catch (e: Exception) {
            if (_state.value.selected.key == inst.key) {
                _state.update { it.copy(toast = "Candles: ${e.message ?: "failed"}") }
            }
        }
    }

    private suspend fun refreshLevelsNow() {
        val s = _state.value
        val inst = s.selected
        try {
            val pv = if (s.settings.token.isBlank()) {
                val b = baseFor(inst)
                Indicators.pivots(b * 1.006, b * 0.994, b * 1.0005)
            } else {
                val today = LocalDate.now(IST)
                val days = Market.daily(inst.key, s.settings.token, today.minusDays(12), today)
                val prev = days.lastOrNull { java.time.Instant.ofEpochMilli(it.t).atZone(IST).toLocalDate().isBefore(today) }
                prev?.let { Indicators.pivots(it.h, it.l, it.c) }
            }
            if (_state.value.selected.key == inst.key) _state.update { it.copy(pivots = pv) }
        } catch (e: Exception) {
            // Pivots are optional: the rest of the analysis works without previous-day data.
        }
    }

    fun refreshCandles() {
        viewModelScope.launch { refreshCandlesNow(); refreshLevelsNow() }
    }

    private fun demoCandles(i: Instrument): List<Candle> {
        val end = demoPrices[i.key] ?: baseFor(i)
        val n = 120
        val closes = DoubleArray(n)
        var p = end
        for (k in n - 1 downTo 0) {
            closes[k] = p
            p /= exp(rnd.nextGaussian() * 0.0006)
        }
        val now = System.currentTimeMillis() / 60_000L * 60_000L
        return (0 until n).map { k ->
            val c = closes[k]
            val o = if (k == 0) c else closes[k - 1]
            val spread = c * 0.0004
            Candle(now - (n - k) * 60_000L, o, maxOf(o, c) + spread, minOf(o, c) - spread, c, if (i.isIndex) 0.0 else 1000.0 + rnd.nextInt(5000))
        }
    }

    // ---------------- watchlist ----------------
    fun addInstrument(symbol: String, name: String, key: String) {
        val sym = symbol.trim().uppercase()
        val k = key.trim()
        if (sym.isBlank() || !(k.contains("|") || Regex("(NSE|BSE):[A-Z0-9&_-]+-[A-Z]+").matches(k))) {
            toast("Enter a symbol and a key like NSE_EQ|INE002A01018, NSE:WIPRO-EQ or BSE:SBIN-A")
            return
        }
        _state.update {
            val list = it.watchlist.filter { w -> w.key != k } + Instrument(sym, name.trim().ifBlank { sym }, k)
            store.saveWatchlist(list)
            Market.register(list)
            it.copy(watchlist = list)
        }
    }

    fun removeInstrument(i: Instrument) {
        _state.update {
            val list = it.watchlist.filter { w -> w.key != i.key }
            store.saveWatchlist(list)
            it.copy(watchlist = list)
        }
    }

    // ---------------- settings ----------------
    /** FYERS login helper: exchanges the auth code (or the pasted address holding it) for today's token and saves it. */
    fun fyersLogin(appId: String, secret: String, pasted: String, onDone: (String) -> Unit) {
        viewModelScope.launch {
            try {
                val tok = Fyers.login(appId.trim(), secret.trim(), pasted)
                saveSettings(_state.value.settings.copy(token = tok))
                onDone("FYERS token saved. It works until 6:30 AM tomorrow.")
            } catch (e: Exception) {
                onDone("Login failed: ${e.message ?: "unknown error"}")
            }
        }
    }

    fun saveSettings(s: Settings) {
        if (s.token != _state.value.settings.token) Brain.clear()
        store.saveSettings(s)
        _state.update { it.copy(settings = s, toast = "Settings saved") }
        applyBackground()
        viewModelScope.launch { pollQuotes(); refreshCandlesNow(); refreshLevelsNow() }
    }

    // ---------------- journal ----------------
    fun addTrade(symbol: String, side: String, qty: Int, entry: Double, exit: Double, emotion: String, note: String, risk: Double = 0.0) {
        if (symbol.isBlank() || qty <= 0 || entry <= 0 || exit <= 0) {
            toast("Fill symbol, quantity, entry and exit")
            return
        }
        val now = System.currentTimeMillis()
        val e = JournalEntry(now, now, symbol.trim().uppercase(), side, qty, entry, exit, emotion, note.trim(), risk)
        _state.update {
            val list = listOf(e) + it.journal
            store.saveJournal(list)
            it.copy(journal = list, toast = "Trade saved: P&L %+.2f".format(e.pnl))
        }
    }

    fun deleteTrade(id: Long) {
        _state.update {
            val list = it.journal.filter { j -> j.id != id }
            store.saveJournal(list)
            it.copy(journal = list)
        }
    }

    private fun isToday(t: Long): Boolean =
        ZonedDateTime.ofInstant(Instant.ofEpochMilli(t), IST).toLocalDate() == LocalDate.now(IST)

    fun todayPnl(): Double = _state.value.journal.filter { isToday(it.time) }.sumOf { it.pnl }

    /** Trading-discipline status from today's journal entries and your rules. Advisory only. */
    fun discipline(): Discipline = Analysis.discipline(_state.value.journal, _state.value.settings)

    // ---------------- positions ----------------
    fun openPosition(inst: Instrument, long: Boolean, qty: Int, entry: Double, stop: Double, target: Double) {
        if (qty <= 0 || entry <= 0 || stop <= 0) {
            toast("Enter quantity, entry and stop-loss")
            return
        }
        if ((long && stop >= entry) || (!long && stop <= entry)) {
            toast(if (long) "For a long trade the stop must be below entry" else "For a short trade the stop must be above entry")
            return
        }
        val now = System.currentTimeMillis()
        val p = Position(now, inst.symbol, inst.key, if (long) "LONG" else "SHORT", qty, entry, stop, target, now, abs(entry - stop) * qty)
        _state.update {
            val list = listOf(p) + it.positions
            store.savePositions(list)
            it.copy(positions = list, toast = "Tracking ${inst.symbol}. You will get alerts at stop, +1R and target.")
        }
    }

    fun closePosition(id: Long, exit: Double, emotion: String, note: String) {
        val p = _state.value.positions.firstOrNull { it.id == id } ?: return
        _state.update {
            val list = it.positions.filter { x -> x.id != id }
            store.savePositions(list)
            it.copy(positions = list)
        }
        addTrade(p.symbol, p.side, p.qty, p.entry, exit, emotion, note, p.risk)
    }

    fun moveStopToBreakeven(id: Long) {
        _state.update {
            val list = it.positions.map { p -> if (p.id == id) p.copy(stop = p.entry, alerted = p.alerted) else p }
            store.savePositions(list)
            it.copy(positions = list, toast = "Stop moved to entry (breakeven)")
        }
    }

    fun removePosition(id: Long) {
        _state.update {
            val list = it.positions.filter { p -> p.id != id }
            store.savePositions(list)
            it.copy(positions = list)
        }
    }

    private fun checkPositions() {
        val s = _state.value
        if (s.positions.isEmpty()) return
        var msg: String? = null
        var changed = false
        val updated = s.positions.map { p ->
            val ltp = s.quotes[p.key]?.ltp ?: return@map p
            val r = p.rNow(ltp)
            val hitStop = if (p.long) ltp <= p.stop else ltp >= p.stop
            val hitTarget = if (p.long) ltp >= p.target else ltp <= p.target
            when {
                hitStop && !p.alerted.contains("stop") -> {
                    msg = "STOP HIT: ${p.symbol} at %.2f. Exit as planned.".format(ltp)
                    changed = true
                    p.copy(alerted = p.alerted + ",stop")
                }
                hitTarget && !p.alerted.contains("target") -> {
                    msg = "TARGET HIT: ${p.symbol} at %.2f. Book profit or trail the stop.".format(ltp)
                    changed = true
                    p.copy(alerted = p.alerted + ",target")
                }
                r >= 1.0 && !p.alerted.contains("1r") -> {
                    msg = "${p.symbol} is +1R. Consider booking half and moving the stop to breakeven."
                    changed = true
                    p.copy(alerted = p.alerted + ",1r")
                }
                else -> p
            }
        }
        if (changed) {
            store.savePositions(updated)
            _state.update { it.copy(positions = updated, toast = msg) }
        }
    }

    // ---------------- alerts ----------------
    fun addAlert(inst: Instrument, above: Boolean, price: Double) {
        if (price <= 0) {
            toast("Enter a valid price")
            return
        }
        _state.update {
            val list = it.alerts + PriceAlert(System.currentTimeMillis(), inst.symbol, inst.key, above, price)
            store.saveAlerts(list)
            it.copy(alerts = list)
        }
    }

    fun deleteAlert(id: Long) {
        _state.update {
            val list = it.alerts.filter { a -> a.id != id }
            store.saveAlerts(list)
            it.copy(alerts = list)
        }
    }

    private fun checkAlerts() {
        val s = _state.value
        var fired: String? = null
        val updated = s.alerts.map { a ->
            if (a.triggered) return@map a
            val ltp = s.quotes[a.key]?.ltp ?: return@map a
            val hit = if (a.above) ltp >= a.price else ltp <= a.price
            if (hit) {
                fired = "ALERT: ${a.symbol} is ${if (a.above) "above" else "below"} %.2f (now %.2f)".format(a.price, ltp)
                a.copy(triggered = true)
            } else a
        }
        if (fired != null) {
            store.saveAlerts(updated)
            _state.update { it.copy(alerts = updated, toast = fired) }
        }
    }

    // ---------------- news ----------------
    fun refreshNews() {
        _state.update { it.copy(newsLoading = true, newsError = null) }
        viewModelScope.launch {
            try {
                val items = (News.fetch() + runCatching { News.fetch(News.WORLD_QUERY) }.getOrDefault(emptyList()))
                    .distinctBy { it.title }.sortedByDescending { it.severity }.take(40)
                _state.update { it.copy(news = items, newsLoading = false) }
            } catch (e: Exception) {
                _state.update { it.copy(newsLoading = false, newsError = e.message ?: "Could not load news") }
            }
        }
    }

    // ---------------- misc ----------------
    fun setPrefill(p: Prefill?) = _state.update { it.copy(prefill = p) }
    fun toast(m: String) = _state.update { it.copy(toast = m) }
    fun clearToast() = _state.update { it.copy(toast = null) }
}
