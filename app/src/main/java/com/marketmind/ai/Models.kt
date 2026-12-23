package com.marketmind.ai

data class Instrument(val symbol: String, val name: String, val key: String, val isIndex: Boolean = false)

data class Candle(val t: Long, val o: Double, val h: Double, val l: Double, val c: Double, val v: Double, val oi: Double = 0.0)

/** [at] is when this price was received, so old prices can be recognised. Bid, ask and volume are 0 when not supplied. */
data class Quote(
    val ltp: Double, val prevClose: Double?, val at: Long = System.currentTimeMillis(),
    val bid: Double = 0.0, val ask: Double = 0.0, val vol: Double = 0.0,
) {
    fun changePct(): Double? = prevClose?.takeIf { it > 0 }?.let { (ltp - it) / it * 100 }
}

data class Settings(
    val token: String = "",
    val capital: Double = 100000.0,
    val riskPct: Double = 1.0,
    val dailyLossPct: Double = 3.0,
    val rr: Double = 2.0,
    val maxTrades: Int = 5,
    val maxLosses: Int = 3,
    val bgAlerts: Boolean = false,
    val setupAlerts: Boolean = true,
    val smaFast: Int = 6,
    val smaSlow: Int = 30,
    val paperAuto: Boolean = false,
    val minScore: Int = 80,             // lowest setup score the paper account may trade
    val minRR: Double = 1.3,            // lowest reward to risk after costs
    val maxOpen: Int = 3,               // open positions per paper account
    val profitTargetPct: Double = 0.0,  // stop for the day after this gain, 0 = off
    val fnoAccount: Boolean = true,     // separate virtual account for futures and options
    val fnoCapital: Double = 1_000_000.0,
    val pausedStrategies: Set<String> = emptySet(),
    val strategyVersion: Int = 2,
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
    val risk: Double = 0.0, // planned max loss in rupees, 0 if unknown
) {
    val pnl: Double get() = (exit - entry) * qty * (if (side == "LONG") 1 else -1)
    val rMultiple: Double? get() = if (risk > 0) pnl / risk else null
}

data class Position(
    val id: Long,
    val symbol: String,
    val key: String,
    val side: String,
    val qty: Int,
    val entry: Double,
    val stop: Double,
    val target: Double,
    val openedAt: Long,
    val risk: Double,
    val alerted: String = "", // comma list of stages already notified: 1r,stop,target
) {
    val long get() = side == "LONG"
    fun pnl(ltp: Double) = (ltp - entry) * qty * (if (long) 1 else -1)
    fun rNow(ltp: Double): Double {
        val perUnit = kotlin.math.abs(entry - stop)
        return if (perUnit <= 0) 0.0 else (ltp - entry) * (if (long) 1 else -1) / perUnit
    }
}

data class PriceAlert(val id: Long, val symbol: String, val key: String, val above: Boolean, val price: Double, val triggered: Boolean = false)

data class NewsItem(val title: String, val link: String, val source: String, val time: String, val tone: String, val impact: String = "", val severity: Int = 0)

/** Previous-session levels. */
data class Pivots(
    val prevHigh: Double, val prevLow: Double, val prevClose: Double,
    val pp: Double, val r1: Double, val r2: Double, val r3: Double,
    val s1: Double, val s2: Double, val s3: Double,
    val bc: Double, val tc: Double,
) {
    val cprWidthPct: Double get() = kotlin.math.abs(tc - bc) / pp * 100
}

data class PatternHit(val name: String, val bullish: Boolean?)

data class Regime(val trend: String, val er: Double, val volatility: String)

data class Pro(
    val t1: Int, val t5: Int, val t15: Int, // +1 up, -1 down, 0 flat/unknown
    val regime: Regime,
    val macdHist: Double?,
    val bbUpper: Double?, val bbLower: Double?, val bbPos: Double?, // %b 0..1
    val supertrendUp: Boolean?,
    val patterns: List<PatternHit>,
)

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
    val pro: Pro,
    val volRatio: Double? = null, // last candle volume vs recent average; null for indices
)

data class TradePlan(
    val long: Boolean,
    val entry: Double,
    val stop: Double,
    val t1: Double,
    val t2: Double,
    val riskPerUnit: Double,
    val nextLevel: Double?,
    val roomR: Double?,
    val stopWhy: String,
    val trail: String,
)

/** [known] is false when the data for this check is missing. A missing check never counts as passed. */
data class CheckItem(val label: String, val ok: Boolean, val detail: String, val known: Boolean = true)

data class Session(val label: String, val advice: String, val quality: Int) // 0 avoid, 1 ok, 2 prime

data class Discipline(
    val tradesToday: Int,
    val maxTrades: Int,
    val lossStreak: Int,
    val maxLosses: Int,
    val pnlToday: Double,
    val limit: Double,
    val blocked: Boolean,
    val reason: String?,
)

data class Prefill(val entry: Double, val stop: Double, val long: Boolean)

val INDICES = listOf(
    Instrument("NIFTY 50", "Nifty 50", "NSE_INDEX|Nifty 50", true),
    Instrument("BANKNIFTY", "Nifty Bank", "NSE_INDEX|Nifty Bank", true),
    Instrument("SENSEX", "BSE Sensex", "BSE_INDEX|SENSEX", true),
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

// Paper account names.
const val MAIN = "main"
const val FNO = "fno"

const val VIX_KEY = "NSE_INDEX|India VIX"

/** One instrument's result from the watchlist scan. */
data class ScanItem(
    val inst: Instrument,
    val tech: Tech,
    val plan: TradePlan,
    val long: Boolean,
    val qty: Int,
    val risk: Double,
    val grade: String,
    val checks: List<CheckItem>,
    val setup: SetupScore? = null,
)

/** One strike of the live option chain. Keys are null when the contract does not exist. */
data class OptStrike(
    val strike: Double,
    val callKey: String?, val putKey: String?,
    val callLtp: Double, val putLtp: Double,
    val callAsk: Double, val putAsk: Double,
    val callDelta: Double, val putDelta: Double,
    val callIv: Double, val putIv: Double,
    val callOi: Double, val putOi: Double,
    val callOiCh: Double = 0.0, val putOiCh: Double = 0.0, // change since the previous session
    val callVol: Double = 0.0, val putVol: Double = 0.0,
    val callBid: Double = 0.0, val putBid: Double = 0.0,
)

data class OptChain(
    val expiry: String,
    val spot: Double,
    val pcr: Double,
    val strikes: List<OptStrike>,
    val lot: Int = 0,
    val at: Long = System.currentTimeMillis(),
)
