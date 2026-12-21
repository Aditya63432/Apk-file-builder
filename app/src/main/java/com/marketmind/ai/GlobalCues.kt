package com.marketmind.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class Cue(val name: String, val symbol: String, val price: Double, val changePct: Double, val note: String)

data class Morning(val cues: List<Cue>, val score: Int, val headline: String)

/** World market cues from Yahoo Finance's public chart feed. These can be delayed and the feed is unofficial. */
object GlobalCues {
    private data class Def(val name: String, val sym: String, val up: String, val down: String)
    private val defs = listOf(
        Def("S&P 500 futures", "ES=F", "Good for Indian IT and broad market", "Negative for Indian markets"),
        Def("Nasdaq futures", "NQ=F", "Supports IT stocks", "Weighs on IT stocks"),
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
            Cue(d.name, d.sym, p, pct, if (pct >= 0) d.up else d.down)
        } catch (e: Exception) { null }
    }

    suspend fun fetch(): Morning = coroutineScope {
        val cues = defs.map { async { one(it) } }.mapNotNull { it.await() }
        // Score: equities up = +1 each, crude/yield/VIX/dollar up = -1 each (bad for India), threshold 0.3%.
        var s = 0
        for (c in cues) {
            val big = kotlin.math.abs(c.changePct) >= 0.3
            if (!big) continue
            val up = c.changePct > 0
            s += when (c.symbol) {
                "ES=F", "NQ=F", "^N225", "^HSI" -> if (up) 1 else -1
                "BZ=F", "^TNX", "^INDIAVIX", "INR=X" -> if (up) -1 else 1
                else -> 0
            }
        }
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
