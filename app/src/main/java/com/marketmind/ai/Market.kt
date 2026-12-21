package com.marketmind.ai

import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap

/**
 * One entry point for market data. The provider is chosen from the token text:
 * a FYERS token looks like "APPID-100:ACCESS_TOKEN" (it contains a colon); an Upstox token never does.
 */
object Market {
    private val fyersSymbols = ConcurrentHashMap<String, String>()

    fun isFyers(token: String) = token.contains(':')
    fun providerName(token: String) = if (isFyers(token)) "FYERS" else "Upstox"

    /** Remembers how to name each instrument at FYERS. Called whenever the watchlist is loaded. */
    fun register(list: List<Instrument>) {
        for (i in list) fyersSymbols[i.key] = fyersSymbolFor(i)
    }

    fun fyersSymbolFor(i: Instrument): String = when {
        i.key.contains("Nifty Bank", true) || i.symbol.equals("BANKNIFTY", true) -> "NSE:NIFTYBANK-INDEX"
        i.key.contains("Nifty 50", true) || i.symbol.equals("NIFTY 50", true) -> "NSE:NIFTY50-INDEX"
        i.isIndex -> "NSE:${i.symbol.replace(" ", "")}-INDEX"
        else -> "NSE:${i.symbol.uppercase()}-EQ"
    }

    private fun sym(key: String): String = fyersSymbols[key] ?: if (key.contains(':') && !key.contains('|')) key else {
        INDICES.firstOrNull { it.key == key }?.let(::fyersSymbolFor)
            ?: DEFAULT_WATCHLIST.firstOrNull { it.key == key }?.let(::fyersSymbolFor)
            ?: throw java.io.IOException("Unknown instrument $key for FYERS")
    }

    suspend fun ltp(keys: List<String>, token: String): Map<String, Quote> {
        if (!isFyers(token)) return Upstox.ltp(keys, token)
        val bySym = HashMap<String, String>() // fyers symbol -> app key
        for (k in keys) bySym[runCatching { sym(k) }.getOrNull() ?: continue] = k
        val res = Fyers.quotes(bySym.keys.toList(), token)
        val out = HashMap<String, Quote>()
        for ((s, q) in res) bySym[s]?.let { out[it] = q }
        return out
    }

    suspend fun intraday(key: String, token: String, minutes: Int = 1): List<Candle> =
        if (isFyers(token)) Fyers.intraday(sym(key), token, minutes) else Upstox.intraday(key, token, minutes)

    suspend fun daily(key: String, token: String, from: LocalDate, to: LocalDate): List<Candle> =
        if (isFyers(token)) Fyers.daily(sym(key), token, from, to) else Upstox.daily(key, token, from, to)

    suspend fun bestChain(underKey: String, token: String, today: LocalDate): OptChain? =
        if (isFyers(token)) Fyers.bestChain(sym(underKey), token, today) else Upstox.bestChain(underKey, token, today)
}
