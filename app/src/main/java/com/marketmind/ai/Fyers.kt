package com.marketmind.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Minimal read-only client for FYERS API v3 market data. Never places orders.
 * The "token" used everywhere in the app for FYERS is the exact header value FYERS expects: "APPID-100:ACCESS_TOKEN".
 * FYERS access tokens expire every day at 6:30 AM, so a new one is needed each trading day.
 */
object Fyers {
    private const val HOST = "https://api-t1.fyers.in"
    private val IST = ZoneId.of("Asia/Kolkata")

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private suspend fun request(url: String, auth: String?, body: String? = null, pri: Pri = Pri.NORMAL): String {
        if (auth != null) Gates.fyers.take(pri) // the login call is not a data request
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 20_000
        c.setRequestProperty("Accept", "application/json")
        if (auth != null) c.setRequestProperty("Authorization", auth)
        if (body != null) {
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toByteArray()) }
        }
        val code = c.responseCode
        if (code == 429) Gates.fyers.pause(65_000)
        val stream = if (code in 200..299) c.inputStream else c.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
        if (code !in 200..299) throw IOException(describeError(code, text))
        // FYERS can also answer HTTP 200 with s = "error"
        val s = try { JSONObject(text).optString("s", "ok") } catch (e: Exception) { "ok" }
        if (s == "error" && text.contains("-429")) Gates.fyers.pause(65_000)
        if (s == "error") throw IOException(describeError(code, text))
        return text
    }

    private fun describeError(http: Int, body: String): String {
        val j = try { JSONObject(body) } catch (e: Exception) { null }
        val code = j?.optInt("code", 0) ?: 0
        val msg = j?.optString("message", "") ?: body.take(120)
        val expired = http == 401 || http == 403 || code in listOf(-8, -15, -16, -17)
        return "HTTP $http${if (expired) " (token invalid or expired: FYERS tokens expire every day at 6:30 AM)" else ""} ${msg.take(120)}"
    }

    // ---------------- login helper ----------------

    fun loginUrl(appId: String, redirect: String, state: String = "marketmind"): String =
        "$HOST/api/v3/generate-authcode?client_id=${enc(appId)}&redirect_uri=${enc(redirect)}&response_type=code&state=${enc(state)}"

    /** Accepts either the bare auth_code or the whole redirected address that contains auth_code=... */
    fun extractAuthCode(pasted: String): String {
        val t = pasted.trim()
        val m = Regex("[?&]auth_code=([^&#\\s]+)").find(t)
        // An address without auth_code is the plain redirect address: sending it to FYERS only gives "invalid auth code".
        require(m != null || !t.contains("://")) { "That address has no auth_code in it. Log in first, then copy the address of the page you land on." }
        return (m?.groupValues?.get(1) ?: t).trim()
    }

    private fun sha256(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    /** Exchanges the auth code for today's access token. Returns "APPID:TOKEN". */
    suspend fun login(appId: String, secret: String, pasted: String): String = withContext(Dispatchers.IO) {
        val code = extractAuthCode(pasted)
        require(code.isNotBlank()) { "Paste the address you were sent to after logging in (it contains auth_code=...)" }
        val body = JSONObject().put("grant_type", "authorization_code").put("appIdHash", sha256("$appId:$secret")).put("code", code).toString()
        val res = JSONObject(request("$HOST/api/v3/validate-authcode", null, body))
        val tok = res.optString("access_token", "")
        if (tok.isBlank()) throw IOException("FYERS did not return a token: ${res.optString("message", "unknown error")}")
        "$appId:$tok"
    }

    // ---------------- market data ----------------

    /** Quotes for FYERS symbols such as NSE:SBIN-EQ. Returns a map keyed by the same symbol. */
    suspend fun quotes(symbols: List<String>, auth: String): Map<String, Quote> = withContext(Dispatchers.IO) {
        val out = HashMap<String, Quote>()
        for (chunk in symbols.distinct().chunked(50)) {
            val body = request("$HOST/data/quotes?symbols=${enc(chunk.joinToString(","))}", auth, pri = Pri.EXIT)
            val arr = JSONObject(body).optJSONArray("d") ?: continue
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                if (o.optString("s", "ok") != "ok") continue
                val v = o.optJSONObject("v") ?: continue
                val last = v.optDouble("lp", Double.NaN)
                if (last.isNaN() || last <= 0) continue
                val pc = v.optDouble("prev_close_price", Double.NaN).takeIf { !it.isNaN() && it > 0 }
                out[o.optString("n", v.optString("symbol", ""))] = Quote(
                    last, pc, System.currentTimeMillis(),
                    v.optDouble("bid", 0.0), v.optDouble("ask", 0.0), v.optDouble("volume", 0.0),
                )
            }
        }
        out
    }

    private fun parseCandles(body: String): List<Candle> {
        val arr = JSONObject(body).optJSONArray("candles") ?: return emptyList()
        val list = ArrayList<Candle>(arr.length())
        for (i in 0 until arr.length()) {
            val a = arr.getJSONArray(i)
            list.add(Candle(a.getLong(0) * 1000L, a.getDouble(1), a.getDouble(2), a.getDouble(3), a.getDouble(4), a.optDouble(5, 0.0), a.optDouble(6, 0.0)))
        }
        return list
    }

    /** Candles for today, plus [days] calendar days before it, oldest first. [oi] adds open interest for futures. */
    suspend fun intraday(symbol: String, auth: String, minutes: Int = 1, days: Int = 0, oi: Boolean = false, pri: Pri = Pri.NORMAL): List<Candle> = withContext(Dispatchers.IO) {
        val now = ZonedDateTime.now(IST)
        val from = now.toLocalDate().minusDays(days.toLong()).atStartOfDay(IST).toEpochSecond()
        val to = now.toEpochSecond()
        val url = "$HOST/data/history?symbol=${enc(symbol)}&resolution=$minutes&date_format=0&range_from=$from&range_to=$to&cont_flag=1${if (oi) "&oi_flag=1" else ""}"
        parseCandles(request(url, auth, pri = pri)).sortedBy { it.t }
    }

    /** Daily candles between two dates (inclusive), oldest first. A single request covers at most 366 days, so long ranges are split. */
    suspend fun daily(symbol: String, auth: String, from: LocalDate, to: LocalDate): List<Candle> = withContext(Dispatchers.IO) {
        val out = ArrayList<Candle>()
        var end = to
        while (!end.isBefore(from)) {
            val start = maxOf(from, end.minusDays(360))
            val url = "$HOST/data/history?symbol=${enc(symbol)}&resolution=D&date_format=1&range_from=$start&range_to=$end&cont_flag=1"
            out.addAll(parseCandles(request(url, auth, pri = Pri.SCAN)))
            end = start.minusDays(1)
        }
        out.distinctBy { it.t }.sortedBy { it.t }
    }

    // ---------------- option chain ----------------

    private fun expiryDate(s: String): LocalDate? = try {
        LocalDate.parse(s, java.time.format.DateTimeFormatter.ofPattern("dd-MM-yyyy"))
    } catch (e: Exception) { null }

    private fun oiChange(o: JSONObject?): Double = when {
        o == null -> 0.0
        o.has("oich") -> o.optDouble("oich", 0.0)
        o.has("prev_oi") -> o.optDouble("oi", 0.0) - o.optDouble("prev_oi", 0.0)
        else -> 0.0
    }

    /** Parses an option-chain response into rows. Pure function. */
    internal fun parseChain(body: String, expiry: String): OptChain {
        val data = JSONObject(body).optJSONObject("data") ?: return OptChain(expiry, 0.0, 0.0, emptyList())
        val rows = data.optJSONArray("optionsChain")
        val calls = HashMap<Double, JSONObject>()
        val puts = HashMap<Double, JSONObject>()
        var spot = 0.0
        if (rows != null) for (i in 0 until rows.length()) {
            val o = rows.getJSONObject(i)
            val strike = o.optDouble("strike_price", -1.0)
            when (o.optString("option_type", "")) {
                "CE" -> if (strike > 0) calls[strike] = o
                "PE" -> if (strike > 0) puts[strike] = o
                else -> if (spot == 0.0) spot = o.optDouble("ltp", 0.0)
            }
        }
        val strikes = (calls.keys + puts.keys).distinct().sorted().map { k ->
            val c = calls[k]
            val p = puts[k]
            OptStrike(
                k,
                c?.optString("symbol", "")?.takeIf { it.isNotBlank() }, p?.optString("symbol", "")?.takeIf { it.isNotBlank() },
                c?.optDouble("ltp", 0.0) ?: 0.0, p?.optDouble("ltp", 0.0) ?: 0.0,
                c?.optDouble("ask", 0.0) ?: 0.0, p?.optDouble("ask", 0.0) ?: 0.0,
                0.0, 0.0, 0.0, 0.0, // filled in by OptionsAnalytics.withGreeks from the live premium
                c?.optDouble("oi", 0.0) ?: 0.0, p?.optDouble("oi", 0.0) ?: 0.0,
                oiChange(c), oiChange(p),
                c?.optDouble("volume", 0.0) ?: 0.0, p?.optDouble("volume", 0.0) ?: 0.0,
                c?.optDouble("bid", 0.0) ?: 0.0, p?.optDouble("bid", 0.0) ?: 0.0,
            )
        }
        val callOi = data.optDouble("callOi", strikes.sumOf { it.callOi })
        val putOi = data.optDouble("putOi", strikes.sumOf { it.putOi })
        val pcr = if (callOi > 0) putOi / callOi else 0.0
        return OptChain(expiry, spot, pcr, strikes)
    }

    /** Chain for the nearest expiry at least one day away. */
    suspend fun bestChain(underSymbol: String, under: String, auth: String, today: LocalDate): OptChain? = withContext(Dispatchers.IO) {
        val first = request("$HOST/data/options-chain-v3?symbol=${enc(underSymbol)}&strikecount=12&timestamp=", auth, pri = Pri.SCAN)
        val expiries = JSONObject(first).optJSONObject("data")?.optJSONArray("expiryData") ?: return@withContext null
        for (i in 0 until expiries.length()) {
            val e = expiries.getJSONObject(i)
            val d = expiryDate(e.optString("date", "")) ?: continue
            if (!d.isAfter(today)) continue
            val stamp = e.optString("expiry", "")
            // The first reply already holds the nearest expiry, so it is not requested again.
            val body = if (i == 0 || stamp.isBlank()) first else request("$HOST/data/options-chain-v3?symbol=${enc(underSymbol)}&strikecount=12&timestamp=${enc(stamp)}", auth, pri = Pri.SCAN)
            val chain = parseChain(body, d.toString())
            if (chain.strikes.isEmpty()) continue
            val lot = Contracts.ensure(today)?.optionLot(under, d.toString()) ?: 0
            return@withContext chain.copy(lot = lot)
        }
        null
    }
}
