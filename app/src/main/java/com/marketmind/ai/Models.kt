package com.marketmind.ai

data class Instrument(val symbol: String, val name: String, val key: String, val isIndex: Boolean = false)

data class Candle(val t: Long, val o: Double, val h: Double, val l: Double, val c: Double, val v: Double)

data class Quote(val ltp: Double, val prevClose: Double?) {
    fun changePct(): Double? = prevClose?.takeIf { it > 0 }?.let { (ltp - it) / it * 100 }
}

data class Settings(
    val token: String = "",
    val capital: Double = 100000.0,
    val riskPct: Double = 1.0,
    val dailyLossPct: Double = 3.0,
    val rr: Double = 2.0,
)

data class JournalEntry(
    val id: Long,
    val time: Long,
    val symbol: String,
    val side: String, // LONG / SHORT
    val qty: Int,
    val entry: Double,
    val exit: Double,
    val emotion: String,
    val note: String,
) {
    val pnl: Double get() = (exit - entry) * qty * (if (side == "LONG") 1 else -1)
}

data class PriceAlert(val id: Long, val symbol: String, val key: String, val above: Boolean, val price: Double, val triggered: Boolean = false)

data class NewsItem(val title: String, val link: String, val source: String, val time: String, val tone: String)

data class Tech(
    val last: Double,
    val vwap: Double?,
    val ema9: Double,
    val ema21: Double,
    val rsi: Double?,
    val dayHigh: Double,
    val dayLow: Double,
    val orbHigh: Double?,
    val orbLow: Double?,
    val atr: Double,
    val sigmaPerMin: Double,
    val signal: String, // LONG BIAS / SHORT BIAS / WAIT
    val score: Int,
    val reasons: List<String>,
    val cautions: List<String>,
)

data class Prefill(val entry: Double, val stop: Double, val long: Boolean)

val INDICES = listOf(
    Instrument("NIFTY 50", "Nifty 50", "NSE_INDEX|Nifty 50", true),
    Instrument("BANKNIFTY", "Nifty Bank", "NSE_INDEX|Nifty Bank", true),
)

// Instrument keys for NSE equities are ISIN based. ISINs can change after corporate actions,
// so verify these in the Upstox instrument list and edit/add via the "+" button in the Market tab.
val DEFAULT_WATCHLIST = listOf(
    Instrument("RELIANCE", "Reliance Industries", "NSE_EQ|INE002A01018"),
    Instrument("TCS", "Tata Consultancy Services", "NSE_EQ|INE467B01029"),
    Instrument("HDFCBANK", "HDFC Bank", "NSE_EQ|INE040A01034"),
    Instrument("INFY", "Infosys", "NSE_EQ|INE009A01021"),
    Instrument("ICICIBANK", "ICICI Bank", "NSE_EQ|INE090A01021"),
    Instrument("SBIN", "State Bank of India", "NSE_EQ|INE062A01020"),
    Instrument("ITC", "ITC Ltd", "NSE_EQ|INE154A01025"),
    Instrument("BHARTIARTL", "Bharti Airtel", "NSE_EQ|INE397D01024"),
    Instrument("LT", "Larsen & Toubro", "NSE_EQ|INE018A01030"),
    Instrument("AXISBANK", "Axis Bank", "NSE_EQ|INE238A01034"),
)
