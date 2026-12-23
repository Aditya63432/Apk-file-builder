package com.marketmind.ai

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap

/** Remembers a result for a while, and lets two callers who want the same thing share one request. */
class TimedCache<V : Any>(private val clock: () -> Long = { System.currentTimeMillis() }) {
    private val data = ConcurrentHashMap<String, Pair<Long, V>>()
    private val locks = ConcurrentHashMap<String, Mutex>()

    private fun fresh(key: String, maxAgeMs: Long): V? = data[key]?.takeIf { clock() - it.first < maxAgeMs }?.second

    suspend fun get(key: String, maxAgeMs: Long, load: suspend () -> V): V {
        fresh(key, maxAgeMs)?.let { return it }
        return locks.getOrPut(key) { Mutex() }.withLock {
            fresh(key, maxAgeMs) ?: load().also {
                if (data.size > 400) data.entries.removeAll { e -> clock() - e.value.first > 24 * 3600_000L }
                data[key] = clock() to it
            }
        }
    }

    fun clear() = data.clear()
}

/**
 * FYERS can refuse a whole price request because of one bad name. This finds the bad one by splitting the list, remembers
 * it in [bad], and still returns every other price, so a typing mistake can never stop the stop-loss checks.
 */
suspend fun <V> fetchSkippingBad(names: List<String>, bad: MutableSet<String>, load: suspend (List<String>) -> Map<String, V>): Map<String, V> {
    val l = names.filter { it !in bad }
    if (l.isEmpty()) return emptyMap()
    return try {
        load(l)
    } catch (e: IOException) {
        if (e.message?.contains("invalid symbol", true) != true && e.message?.contains("valid symbol", true) != true) throw e
        if (l.size == 1) { bad.add(l[0]); return emptyMap() }
        fetchSkippingBad(l.take(l.size / 2), bad, load) + fetchSkippingBad(l.drop(l.size / 2), bad, load)
    }
}

/**
 * One entry point for market data. The provider is chosen from the token text:
 * a FYERS token looks like "APPID-100:ACCESS_TOKEN" (it contains a colon); an Upstox token never does.
 * The app screen and the background service share these caches, so they do not ask for the same data twice.
 */
object Market {
    private val fyersSymbols = ConcurrentHashMap<String, String>()
    private val candleCache = TimedCache<List<Candle>>()
    private val chainCache = TimedCache<OptChain>()
    private val quoteLock = Mutex()
    private val quotes = ConcurrentHashMap<String, Quote>()
    private val wanted = ConcurrentHashMap<String, Long>()
    private val tried = ConcurrentHashMap<String, Long>()
    private val badNames: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private var quoteToken = ""

    fun isFyers(token: String) = token.contains(':')
    fun providerName(token: String) = if (isFyers(token)) "FYERS" else "Upstox"
    fun clearCaches() { candleCache.clear(); chainCache.clear(); quotes.clear(); tried.clear() }

    /** Remembers how to name each instrument at FYERS. Called whenever the watchlist is loaded. */
    fun register(list: List<Instrument>) {
        for (i in list) runCatching { fyersSymbols[i.key] = fyersSymbolFor(i) }
    }

    private fun isTicker(key: String) = key.contains(':') && !key.contains('|')

    fun fyersSymbolFor(i: Instrument): String = when {
        isTicker(i.key) -> i.key // a FYERS name typed by the user, such as BSE:SBIN-A
        i.key == VIX_KEY -> "NSE:INDIAVIX-INDEX"
        i.key.contains("Nifty Bank", true) || i.symbol.equals("BANKNIFTY", true) -> "NSE:NIFTYBANK-INDEX"
        i.key.contains("Nifty 50", true) || i.symbol.equals("NIFTY 50", true) -> "NSE:NIFTY50-INDEX"
        i.key.startsWith("BSE_INDEX") -> "BSE:${i.symbol.replace(" ", "")}-INDEX"
        i.key.startsWith("BSE_EQ") -> throw IOException("${i.symbol}: for BSE stocks with FYERS, add the FYERS name, for example BSE:SBIN-A")
        i.isIndex -> "NSE:${i.symbol.replace(" ", "")}-INDEX"
        else -> "NSE:${i.symbol.uppercase()}-EQ"
    }

    private fun sym(key: String): String = fyersSymbols[key] ?: when {
        isTicker(key) -> key
        key == VIX_KEY -> "NSE:INDIAVIX-INDEX"
        else -> (INDICES + DEFAULT_WATCHLIST).firstOrNull { it.key == key }?.let(::fyersSymbolFor)
            ?: throw IOException("Unknown instrument $key for FYERS")
    }

    private suspend fun fetchQuotes(keys: List<String>, token: String): Map<String, Quote> {
        if (!isFyers(token)) return Upstox.ltp(keys.filter { !isTicker(it) }, token)
        val bySym = HashMap<String, String>() // fyers symbol -> app key
        for (k in keys) bySym[runCatching { sym(k) }.getOrNull() ?: continue] = k
        val res = fetchSkippingBad(bySym.keys.toList(), badNames) { Fyers.quotes(it, token) }
        val out = HashMap<String, Quote>()
        for ((s, q) in res) bySym[s]?.let { out[it] = q }
        return out
    }

    /**
     * Prices no older than [maxAgeMs]. One request also refreshes everything else asked for in the last minute.
     * A key is missing from the result when no recent price exists. It is never filled with an old one.
     */
    suspend fun ltp(keys: List<String>, token: String, maxAgeMs: Long = 4_000): Map<String, Quote> = quoteLock.withLock {
        val now = System.currentTimeMillis()
        if (token != quoteToken) { quotes.clear(); tried.clear(); badNames.clear(); quoteToken = token }
        keys.forEach { wanted[it] = now }
        wanted.entries.removeAll { now - it.value > 60_000 }
        if (keys.any { k -> (tried[k] ?: 0L) < now - maxAgeMs }) {
            val ask = wanted.keys.toList()
            quotes.putAll(fetchQuotes(ask, token))
            ask.forEach { tried[it] = now }
        }
        val limit = System.currentTimeMillis() - maxOf(maxAgeMs, 20_000L)
        keys.mapNotNull { k -> quotes[k]?.takeIf { it.at >= limit }?.let { k to it } }.toMap()
    }

    suspend fun intraday(key: String, token: String, minutes: Int = 1, maxAgeMs: Long = 50_000, pri: Pri = Pri.NORMAL, oi: Boolean = false): List<Candle> =
        candleCache.get("$token|$key|$minutes|${LocalDate.now(IST)}", maxAgeMs) {
            if (isFyers(token)) Fyers.intraday(sym(key), token, minutes, 0, oi, pri) else Upstox.intraday(key, token, minutes)
        }

    /** 5-minute candles of the last few sessions before today, used to judge whether today's volume is unusual. Loaded once a day. */
    suspend fun past5(key: String, token: String, today: LocalDate): List<Candle> = candleCache.get("$token|$key|past5|$today", 20 * 3600_000L) {
        val start = today.atStartOfDay(IST).toInstant().toEpochMilli()
        val c = if (isFyers(token)) Fyers.intraday(sym(key), token, 5, 9, false, Pri.SCAN) else Upstox.past5(key, token, today.minusDays(9), today.minusDays(1))
        c.filter { it.t < start }
    }

    suspend fun daily(key: String, token: String, from: LocalDate, to: LocalDate): List<Candle> =
        candleCache.get("$token|$key|D|$from|$to", 6 * 3600_000L) {
            if (isFyers(token)) Fyers.daily(sym(key), token, from, to) else Upstox.daily(key, token, from, to)
        }

    /** Option chain for the nearest expiry at least a day away, with volatility and delta worked out from live premiums. */
    suspend fun bestChain(underKey: String, token: String, today: LocalDate, maxAgeMs: Long = 60_000): OptChain? = try {
        chainCache.get("$token|$underKey|$today", maxAgeMs) {
            val ch = if (isFyers(token)) {
                val s = sym(underKey)
                val inst = INDICES.firstOrNull { it.key == underKey }
                Fyers.bestChain(s, inst?.let(Contracts::underlying) ?: s.substringAfter(':').substringBefore('-'), token, today)
            } else Upstox.bestChain(underKey, token, today)
            OptionsAnalytics.withGreeks(ch ?: throw NoChain(), today)
        }
    } catch (e: NoChain) { null }

    private class NoChain : IOException("no chain")
}
