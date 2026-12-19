package com.marketmind.ai

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.Random
import kotlin.math.exp

data class UiState(
    val settings: Settings,
    val watchlist: List<Instrument>,
    val journal: List<JournalEntry>,
    val alerts: List<PriceAlert>,
    val quotes: Map<String, Quote> = emptyMap(),
    val live: Boolean = false,
    val status: String = "Demo mode: add your Upstox token in More > Settings for live prices",
    val lastUpdate: String = "",
    val selected: Instrument = INDICES[0],
    val candles: List<Candle> = emptyList(),
    val tech: Tech? = null,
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
        ),
    )
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            while (true) {
                pollQuotes()
                delay(5_000)
            }
        }
        viewModelScope.launch {
            while (true) {
                refreshCandlesNow()
                delay(20_000)
            }
        }
        refreshNews()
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
            val m = Upstox.ltp(all.map { it.key }, s.settings.token)
            val now = ZonedDateTime.now(IST)
            _state.update { st ->
                val merged = HashMap<String, Quote>()
                for (i in all) {
                    val q = m[i.key] ?: continue
                    val prev = q.prevClose ?: st.quotes[i.key]?.prevClose
                    merged[i.key] = Quote(q.ltp, prev)
                }
                st.copy(
                    quotes = merged, live = true,
                    status = if (merged.isEmpty()) "Connected, but no prices returned. Check instrument keys." else "LIVE from Upstox",
                    lastUpdate = "%02d:%02d:%02d".format(now.hour, now.minute, now.second),
                )
            }
            checkAlerts()
        } catch (e: Exception) {
            _state.update { it.copy(live = false, status = "Upstox error: ${e.message ?: "unknown"}") }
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
                status = "Demo mode: simulated prices. Add your Upstox token in More > Settings for live data",
                lastUpdate = "%02d:%02d:%02d".format(now.hour, now.minute, now.second),
            )
        }
        viewModelScope.launch { checkAlerts() }
    }

    // ---------------- candles + analysis ----------------
    fun select(i: Instrument) {
        _state.update { it.copy(selected = i, candles = emptyList(), tech = null) }
        viewModelScope.launch { refreshCandlesNow() }
    }

    private suspend fun refreshCandlesNow() {
        val s = _state.value
        val inst = s.selected
        try {
            val candles = if (s.settings.token.isBlank()) demoCandles(inst) else Upstox.intraday(inst.key, s.settings.token)
            if (_state.value.selected.key == inst.key) {
                _state.update { it.copy(candles = candles, tech = Analysis.analyze(candles)) }
            }
        } catch (e: Exception) {
            if (_state.value.selected.key == inst.key) {
                _state.update { it.copy(toast = "Candles: ${e.message ?: "failed"}") }
            }
        }
    }

    fun refreshCandles() {
        viewModelScope.launch { refreshCandlesNow() }
    }

    private fun demoCandles(i: Instrument): List<Candle> {
        val end = demoPrices[i.key] ?: baseFor(i)
        val n = 90
        val closes = DoubleArray(n)
        var p = end
        for (k in n - 1 downTo 0) {
            closes[k] = p
            p /= exp(rnd.nextGaussian() * 0.0006)
        }
        val now = System.currentTimeMillis()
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
        if (sym.isBlank() || !k.contains("|")) {
            toast("Enter a symbol and an instrument key like NSE_EQ|INE002A01018")
            return
        }
        _state.update {
            val list = it.watchlist.filter { w -> w.key != k } + Instrument(sym, name.trim().ifBlank { sym }, k)
            store.saveWatchlist(list)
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
    fun saveSettings(s: Settings) {
        store.saveSettings(s)
        _state.update { it.copy(settings = s, toast = "Settings saved") }
        viewModelScope.launch { pollQuotes(); refreshCandlesNow() }
    }

    // ---------------- journal ----------------
    fun addTrade(symbol: String, side: String, qty: Int, entry: Double, exit: Double, emotion: String, note: String) {
        if (symbol.isBlank() || qty <= 0 || entry <= 0 || exit <= 0) {
            toast("Fill symbol, quantity, entry and exit")
            return
        }
        val e = JournalEntry(System.currentTimeMillis(), System.currentTimeMillis(), symbol.trim().uppercase(), side, qty, entry, exit, emotion, note.trim())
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

    fun todayPnl(): Double {
        val today = LocalDate.now(IST)
        return _state.value.journal
            .filter { ZonedDateTime.ofInstant(Instant.ofEpochMilli(it.time), IST).toLocalDate() == today }
            .sumOf { it.pnl }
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
                val items = News.fetch()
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
