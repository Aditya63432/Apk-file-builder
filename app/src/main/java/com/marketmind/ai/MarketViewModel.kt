package com.marketmind.ai

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.random.Random

data class Stock(
    val symbol: String,
    val name: String,
    val price: Double,
    val prevClose: Double,
    val history: List<Double>,
) {
    val change get() = price - prevClose
    val changePct get() = if (prevClose == 0.0) 0.0 else change / prevClose * 100
}

data class Holding(val symbol: String, val qty: Int, val avgPrice: Double)

data class Order(val id: Int, val symbol: String, val side: String, val qty: Int, val price: Double)

data class Insight(
    val symbol: String,
    val signal: String, // BUY / HOLD / SELL
    val score: Int,     // -100..100
    val reasons: List<String>,
)

data class AppState(
    val stocks: List<Stock> = emptyList(),
    val holdings: Map<String, Holding> = emptyMap(),
    val orders: List<Order> = emptyList(),
    val cash: Double = 1_000_000.0,
    val message: String? = null,
)

/**
 * PAPER-TRADING engine with simulated prices.
 * Replace [tick] with a real market-data feed and [buy]/[sell] with a SEBI-registered
 * broker API (e.g. Zerodha Kite Connect, Upstox, Angel One SmartAPI) to go live.
 */
class MarketViewModel : ViewModel() {
    private val seeds = listOf(
        Triple("RELIANCE", "Reliance Industries", 2900.0),
        Triple("TCS", "Tata Consultancy Services", 4100.0),
        Triple("HDFCBANK", "HDFC Bank", 1650.0),
        Triple("INFY", "Infosys", 1850.0),
        Triple("ICICIBANK", "ICICI Bank", 1250.0),
        Triple("SBIN", "State Bank of India", 820.0),
        Triple("ITC", "ITC Ltd", 470.0),
        Triple("BHARTIARTL", "Bharti Airtel", 1600.0),
        Triple("LT", "Larsen & Toubro", 3600.0),
        Triple("TATAMOTORS", "Tata Motors", 980.0),
    )

    private val _state = MutableStateFlow(AppState(stocks = seeds.map(::seed)))
    val state: StateFlow<AppState> = _state.asStateFlow()
    private var orderId = 1

    init {
        viewModelScope.launch {
            while (true) {
                delay(1500)
                tick()
            }
        }
    }

    private fun seed(t: Triple<String, String, Double>): Stock {
        val rnd = Random(t.first.hashCode())
        var p = t.third
        val hist = MutableList(60) { p = (p * (1 + (rnd.nextDouble() - 0.5) * 0.012)); p }
        return Stock(t.first, t.second, p, hist.first(), hist)
    }

    private fun tick() = _state.update { s ->
        s.copy(stocks = s.stocks.map {
            val np = (it.price * (1 + (Random.nextDouble() - 0.5) * 0.008)).coerceAtLeast(1.0)
            it.copy(price = np, history = (it.history + np).takeLast(120))
        })
    }

    fun price(symbol: String) = _state.value.stocks.first { it.symbol == symbol }.price

    fun buy(symbol: String, qty: Int) {
        if (qty <= 0) return
        val p = price(symbol)
        val cost = p * qty
        _state.update { s ->
            if (cost > s.cash) return@update s.copy(message = "Insufficient funds")
            val old = s.holdings[symbol]
            val newQty = (old?.qty ?: 0) + qty
            val avg = ((old?.avgPrice ?: 0.0) * (old?.qty ?: 0) + cost) / newQty
            s.copy(
                cash = s.cash - cost,
                holdings = s.holdings + (symbol to Holding(symbol, newQty, avg)),
                orders = listOf(Order(orderId++, symbol, "BUY", qty, p)) + s.orders,
                message = "Bought $qty $symbol @ ₹%.2f".format(p),
            )
        }
    }

    fun sell(symbol: String, qty: Int) {
        if (qty <= 0) return
        val p = price(symbol)
        _state.update { s ->
            val h = s.holdings[symbol]
            if (h == null || h.qty < qty) return@update s.copy(message = "Not enough shares to sell")
            val rest = h.qty - qty
            s.copy(
                cash = s.cash + p * qty,
                holdings = if (rest == 0) s.holdings - symbol else s.holdings + (symbol to h.copy(qty = rest)),
                orders = listOf(Order(orderId++, symbol, "SELL", qty, p)) + s.orders,
                message = "Sold $qty $symbol @ ₹%.2f".format(p),
            )
        }
    }

    fun clearMessage() = _state.update { it.copy(message = null) }

    // ---- "AI" insights: transparent technical-analysis scoring (SMA cross, RSI, momentum) ----
    fun insightFor(s: Stock): Insight {
        val h = s.history
        val reasons = mutableListOf<String>()
        var score = 0
        if (h.size >= 21) {
            val fast = h.takeLast(5).average()
            val slow = h.takeLast(20).average()
            if (fast > slow) { score += 30; reasons += "Short-term average is above the 20-period average (uptrend)" }
            else { score -= 30; reasons += "Short-term average is below the 20-period average (downtrend)" }
        }
        val rsi = rsi(h, 14)
        if (rsi != null) {
            when {
                rsi < 30 -> { score += 35; reasons += "RSI %.0f: oversold, bounce possible".format(rsi) }
                rsi > 70 -> { score -= 35; reasons += "RSI %.0f: overbought, pullback risk".format(rsi) }
                else -> reasons += "RSI %.0f: neutral zone".format(rsi)
            }
        }
        if (h.size >= 10) {
            val mom = (h.last() / h[h.size - 10] - 1) * 100
            score += (mom * 8).toInt().coerceIn(-35, 35)
            reasons += "10-tick momentum %+.2f%%".format(mom)
        }
        score = score.coerceIn(-100, 100)
        val signal = when {
            score >= 30 -> "BUY"
            score <= -30 -> "SELL"
            else -> "HOLD"
        }
        return Insight(s.symbol, signal, score, reasons)
    }

    private fun rsi(h: List<Double>, n: Int): Double? {
        if (h.size <= n) return null
        var gain = 0.0; var loss = 0.0
        for (i in h.size - n until h.size) {
            val d = h[i] - h[i - 1]
            if (d >= 0) gain += d else loss += abs(d)
        }
        if (loss == 0.0) return 100.0
        val rs = (gain / n) / (loss / n)
        return 100 - 100 / (1 + rs)
    }
}
