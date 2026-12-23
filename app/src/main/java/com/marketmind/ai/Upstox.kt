package com.marketmind.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.OffsetDateTime

/** Minimal read-only client for Upstox market data. Never places orders. */
object Upstox {
    private const val BASE = "https://api.upstox.com"

    private suspend fun get(url: String, token: String, pri: Pri = Pri.NORMAL): String {
        Gates.upstox.take(pri)
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 15_000
        c.setRequestProperty("Accept", "application/json")
        c.setRequestProperty("Authorization", "Bearer $token")
        val code = c.responseCode
        val stream = if (code in 200..299) c.inputStream else c.errorStream
        val body = stream?.bufferedReader()?.use { it.readText() } ?: ""
        if (code == 429) Gates.upstox.pause(65_000)
        if (code !in 200..299) {
            val hint = if (code == 401) " (token invalid or expired)" else ""
            throw IOException("HTTP $code$hint ${body.take(120)}")
        }
        return body
    }

    /** Returns quotes keyed by instrument key (e.g. "NSE_EQ|INE002A01018"). */
    suspend fun ltp(keys: List<String>, token: String): Map<String, Quote> = withContext(Dispatchers.IO) {
        val q = keys.joinToString(",") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
        val body = try {
            get("$BASE/v3/market-quote/ltp?instrument_key=$q", token, Pri.EXIT)
        } catch (e: IOException) {
            if (e.message?.contains("HTTP 401") == true) throw e
            get("$BASE/v2/market-quote/ltp?instrument_key=$q", token, Pri.EXIT)
        }
        val data = JSONObject(body).getJSONObject("data")
        val out = HashMap<String, Quote>()
        for (k in data.keys()) {
            val o = data.getJSONObject(k)
            val tokenKey = o.optString("instrument_token", "").ifBlank { k.replace(":", "|") }
            val last = o.optDouble("last_price", Double.NaN)
            if (last.isNaN()) continue
            val cp = if (o.has("cp")) o.optDouble("cp", Double.NaN).takeIf { !it.isNaN() && it > 0 } else null
            out[tokenKey] = Quote(last, cp)
        }
        out
    }

    /** Today's 1-minute (or n-minute) candles, oldest first. */
    suspend fun intraday(key: String, token: String, minutes: Int = 1): List<Candle> = withContext(Dispatchers.IO) {
        val k = URLEncoder.encode(key, "UTF-8").replace("+", "%20")
        val body = get("$BASE/v3/historical-candle/intraday/$k/minutes/$minutes", token)
        val arr = JSONObject(body).getJSONObject("data").getJSONArray("candles")
        val list = ArrayList<Candle>(arr.length())
        for (i in 0 until arr.length()) {
            val a = arr.getJSONArray(i)
            val t = try {
                OffsetDateTime.parse(a.getString(0)).toInstant().toEpochMilli()
            } catch (e: Exception) {
                0L
            }
            list.add(Candle(t, a.getDouble(1), a.getDouble(2), a.getDouble(3), a.getDouble(4), a.optDouble(5, 0.0)))
        }
        list.sortedBy { it.t }
    }

    /** 5-minute candles for the days before today, oldest first. */
    suspend fun past5(key: String, token: String, from: java.time.LocalDate, to: java.time.LocalDate): List<Candle> = withContext(Dispatchers.IO) {
        candles(get("$BASE/v3/historical-candle/${enc(key)}/minutes/5/$to/$from", token, Pri.SCAN))
    }

    private fun candles(body: String): List<Candle> {
        val arr = JSONObject(body).getJSONObject("data").getJSONArray("candles")
        return (0 until arr.length()).mapNotNull { i ->
            val a = arr.getJSONArray(i)
            val t = try { OffsetDateTime.parse(a.getString(0)).toInstant().toEpochMilli() } catch (e: Exception) { return@mapNotNull null }
            Candle(t, a.getDouble(1), a.getDouble(2), a.getDouble(3), a.getDouble(4), a.optDouble(5, 0.0), a.optDouble(6, 0.0))
        }.sortedBy { it.t }
    }

    /** Daily candles between two dates (inclusive), oldest first. */
    suspend fun daily(key: String, token: String, from: java.time.LocalDate, to: java.time.LocalDate): List<Candle> = withContext(Dispatchers.IO) {
        val k = URLEncoder.encode(key, "UTF-8").replace("+", "%20")
        val body = get("$BASE/v3/historical-candle/$k/days/1/$to/$from", token)
        val arr = JSONObject(body).getJSONObject("data").getJSONArray("candles")
        val list = ArrayList<Candle>(arr.length())
        for (i in 0 until arr.length()) {
            val a = arr.getJSONArray(i)
            val t = try {
                OffsetDateTime.parse(a.getString(0)).toInstant().toEpochMilli()
            } catch (e: Exception) {
                0L
            }
            list.add(Candle(t, a.getDouble(1), a.getDouble(2), a.getDouble(3), a.getDouble(4), a.optDouble(5, 0.0)))
        }
        list.sortedBy { it.t }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    /** Live option chain. [expiry] is YYYY-MM-DD or a keyword such as current_week, next_week, current_month, next_month. */
    suspend fun optionChain(underKey: String, expiry: String, token: String): OptChain = withContext(Dispatchers.IO) {
        val body = get("$BASE/v2/option/chain?instrument_key=${enc(underKey)}&expiry_date=$expiry", token)
        val arr = JSONObject(body).getJSONArray("data")
        val out = ArrayList<OptStrike>()
        var exp = ""
        var spot = 0.0
        var pcr = 0.0
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            if (exp.isEmpty()) exp = o.optString("expiry", "")
            if (spot == 0.0) spot = o.optDouble("underlying_spot_price", 0.0)
            if (pcr == 0.0) pcr = o.optDouble("pcr", 0.0)
            val c = o.optJSONObject("call_options")
            val p = o.optJSONObject("put_options")
            fun md(x: JSONObject?, f: String) = x?.optJSONObject("market_data")?.optDouble(f, 0.0) ?: 0.0
            fun gk(x: JSONObject?, f: String) = x?.optJSONObject("option_greeks")?.optDouble(f, 0.0) ?: 0.0
            out.add(
                OptStrike(
                    o.getDouble("strike_price"),
                    c?.optString("instrument_key", "")?.takeIf { it.isNotBlank() },
                    p?.optString("instrument_key", "")?.takeIf { it.isNotBlank() },
                    md(c, "ltp"), md(p, "ltp"), md(c, "ask_price"), md(p, "ask_price"),
                    gk(c, "delta"), gk(p, "delta"), gk(c, "iv"), gk(p, "iv"),
                    md(c, "oi"), md(p, "oi"),
                    md(c, "oi") - md(c, "prev_oi"), md(p, "oi") - md(p, "prev_oi"),
                    md(c, "volume"), md(p, "volume"), md(c, "bid_price"), md(p, "bid_price"),
                ),
            )
        }
        OptChain(exp, spot, pcr, out.sortedBy { it.strike })
    }

    /** Lot size for an underlying's options expiring on [expiry] (YYYY-MM-DD). Returns 0 if unknown. */
    suspend fun optionLot(underKey: String, expiry: String, token: String): Int = withContext(Dispatchers.IO) {
        val body = get("$BASE/v2/option/contract?instrument_key=${enc(underKey)}&expiry_date=$expiry", token)
        val arr = JSONObject(body).getJSONArray("data")
        if (arr.length() == 0) 0 else arr.getJSONObject(0).optDouble("lot_size", 0.0).toInt()
    }

    /**
     * Chain for the nearest expiry that is still at least one day away (expiry-day options decay too fast to paper trade
     * sensibly). Tries weekly expiries first and falls back to monthly ones, since not every index has weeklies.
     */
    suspend fun bestChain(underKey: String, token: String, today: java.time.LocalDate): OptChain? {
        val tries = listOf("current_week", "next_week", "current_month", "next_month")
        for (kw in tries) {
            val ch = try {
                optionChain(underKey, kw, token)
            } catch (e: Exception) {
                if (e.message?.contains("HTTP 401") == true) throw e
                continue
            }
            val exp = try {
                java.time.LocalDate.parse(ch.expiry.take(10))
            } catch (e: Exception) {
                continue
            }
            if (!exp.isAfter(today) || ch.strikes.isEmpty()) continue
            val lot = try {
                optionLot(underKey, ch.expiry.take(10), token)
            } catch (e: Exception) {
                0
            }
            return ch.copy(expiry = ch.expiry.take(10), lot = lot)
        }
        return null
    }
}
