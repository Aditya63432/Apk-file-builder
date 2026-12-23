package com.marketmind.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class Cue(val name: String, val symbol: String, val price: Double, val changePct: Double, val note: String, val at: Long = 0L)

data class Morning(val cues: List<Cue>, val score: Int, val headline: String, val at: Long = System.currentTimeMillis())

/** World market cues from Yahoo Finance's public chart feed. These can be delayed and the feed is unofficial. */
object GlobalCues {
    private data class Def(val name: String, val sym: String, val up: String, val down: String)
    private val defs = listOf(
        Def("S&P 500 futures", "ES=F", "Good for Indian IT and broad market", "Negative for Indian markets"),
        Def("Nasdaq futures", "NQ=F", "Supports IT stocks", "Weighs on IT stocks"),
        Def("Dow Jones futures", "YM=F", "US mood is firm", "US mood is weak"),
        Def("Nikkei 225", "^N225", "Asia is firm", "Asia is weak"),
        Def("Hang Seng", "^HSI", "Asia is firm", "Asia is weak"),
        Def("Brent crude", "BZ=F", "Rising crude hurts OMCs, airlines, paints and the rupee", "Falling crude helps OMCs, airlines and inflation"),
        Def("Gold", "GC=F", "Risk-off mood if rising fast", "Risk appetite improving"),
        Def("USD/INR", "INR=X", "Weaker rupee: helps IT exporters, hurts importers", "Stronger rupee"),
        Def("US 10-year yield", "^TNX", "Rising US yields pull money out of emerging markets", "Falling yields support emerging markets"),
        Def("India VIX", "^INDIAVIX", "Rising fear: expect bigger swings", "Calmer market"),
    )

    private suspend fun one(d: Def): Cue? = withContext(Dispatchers.IO) {
        try {
            val c = URL("https://query1.finance.yahoo.com/v8/finance/chart/${java.net.URLEncoder.encode(d.sym, "UTF-8")}?interval=1d&range=5d").openConnection() as HttpURLConnection
            c.connectTimeout = 8000; c.readTimeout = 10000
            c.setRequestProperty("User-Agent", "Mozilla/5.0")
            val meta = JSONObject(c.inputStream.bufferedReader().readText())
                .getJSONObject("chart").getJSONArray("result").getJSONObject(0).getJSONObject("meta")
            val p = meta.getDouble("regularMarketPrice")
            val prev = meta.optDouble("chartPreviousClose", meta.optDouble("previousClose", Double.NaN))
            if (prev.isNaN() || prev == 0.0) return@withContext null
            val pct = (p - prev) / prev * 100
            Cue(d.name, d.sym, p, pct, if (pct >= 0) d.up else d.down, meta.optLong("regularMarketTime", 0L) * 1000)
        } catch (e: Exception) { null }
    }

    /**
     * -5 to +5. The three US futures count as one vote and the two Asian indices as one, because they move together.
     * India VIX is left out here because it has its own place in the setup score. Cues older than 30 hours are ignored.
     */
    fun score(cues: List<Cue>, nowMs: Long = System.currentTimeMillis()): Int {
        val ok = cues.filter { nowMs - it.at < 30 * 3600_000L }
        fun vote(sign: Int, vararg syms: String): Int {
            val m = ok.filter { it.symbol in syms }.map { it.changePct }
            if (m.isEmpty() || kotlin.math.abs(m.average()) < 0.3) return 0
            return if (m.average() > 0) sign else -sign
        }
        return vote(1, "ES=F", "NQ=F", "YM=F") + vote(1, "^N225", "^HSI") + vote(-1, "BZ=F") + vote(-1, "^TNX") + vote(-1, "INR=X")
    }

    /** How many of the five votes had recent data. */
    fun coverage(cues: List<Cue>, nowMs: Long = System.currentTimeMillis()): Int {
        val ok = cues.filter { nowMs - it.at < 30 * 3600_000L }.map { it.symbol }.toSet()
        return listOf(setOf("ES=F", "NQ=F", "YM=F"), setOf("^N225", "^HSI"), setOf("BZ=F"), setOf("^TNX"), setOf("INR=X")).count { g -> g.any { it in ok } }
    }

    suspend fun fetch(): Morning = coroutineScope {
        val cues = defs.map { async { one(it) } }.mapNotNull { it.await() }
        val s = score(cues)
        val head = when {
            cues.isEmpty() -> "World data could not be loaded."
            s >= 3 -> "Global mood is positive. Indian markets may open firm."
            s >= 1 -> "Global mood is mildly positive."
            s <= -3 -> "Global mood is weak. Indian markets may open lower. Be careful with fresh longs."
            s <= -1 -> "Global mood is mildly negative."
            else -> "Global cues are mixed. No clear lead for the open."
        }
        Morning(cues, s, head)
    }
}
