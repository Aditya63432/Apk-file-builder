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

    private fun get(url: String, token: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 15_000
        c.setRequestProperty("Accept", "application/json")
        c.setRequestProperty("Authorization", "Bearer $token")
        val code = c.responseCode
        val stream = if (code in 200..299) c.inputStream else c.errorStream
        val body = stream?.bufferedReader()?.use { it.readText() } ?: ""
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
            get("$BASE/v3/market-quote/ltp?instrument_key=$q", token)
        } catch (e: IOException) {
            if (e.message?.contains("HTTP 401") == true) throw e
            get("$BASE/v2/market-quote/ltp?instrument_key=$q", token)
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
}
