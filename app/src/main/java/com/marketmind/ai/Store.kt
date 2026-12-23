package com.marketmind.ai

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Everything is stored privately on this phone only (app-private SharedPreferences). */
class Store(ctx: Context) {
    internal val sp = ctx.getSharedPreferences("marketmind", Context.MODE_PRIVATE)
    // The broker token lives in its own file, which is left out of Android's cloud backup.
    private val auth = ctx.getSharedPreferences("auth", Context.MODE_PRIVATE)

    init {
        Archive.init(ctx)
        Contracts.dir = ctx.filesDir
        val old = sp.getString("token", null)
        if (old != null) {
            auth.edit().putString("token", old).commit()
            sp.edit().remove("token").apply()
        }
        val day = sp.getString("gate_day", "") ?: ""
        Gates.fyers.restore(day, sp.getInt("gate_used", 0))
        Gates.fyers.onCount = { d, n -> if (n % 5 == 0) sp.edit().putString("gate_day", d).putInt("gate_used", n).apply() }
        migrateHistory()
    }

    /** When the current token was saved. FYERS tokens stop working at 6:30 the next morning. */
    fun tokenSavedAt(): Long = auth.getLong("token_at", 0L)

    fun loadSettings(): Settings {
        val d = Settings()
        return Settings(
            token = auth.getString("token", "") ?: "",
            capital = sp.getFloat("capital", d.capital.toFloat()).toDouble(),
            riskPct = sp.getFloat("riskPct", d.riskPct.toFloat()).toDouble(),
            dailyLossPct = sp.getFloat("dailyLossPct", d.dailyLossPct.toFloat()).toDouble(),
            rr = sp.getFloat("rr", d.rr.toFloat()).toDouble(),
            maxTrades = sp.getInt("maxTrades", d.maxTrades),
            maxLosses = sp.getInt("maxLosses", d.maxLosses),
            bgAlerts = sp.getBoolean("bgAlerts", d.bgAlerts),
            setupAlerts = sp.getBoolean("setupAlerts", d.setupAlerts),
            smaFast = sp.getInt("smaFast", d.smaFast),
            smaSlow = sp.getInt("smaSlow", d.smaSlow),
            paperAuto = sp.getBoolean("paperAuto", d.paperAuto),
            minScore = sp.getInt("minScore", d.minScore),
            minRR = sp.getFloat("minRR", d.minRR.toFloat()).toDouble(),
            maxOpen = sp.getInt("maxOpen", d.maxOpen),
            profitTargetPct = sp.getFloat("profitTargetPct", d.profitTargetPct.toFloat()).toDouble(),
            fnoAccount = sp.getBoolean("fnoAccount", d.fnoAccount),
            fnoCapital = sp.getFloat("fnoCapital", d.fnoCapital.toFloat()).toDouble(),
            pausedStrategies = HashSet(sp.getStringSet("paused", emptySet()) ?: emptySet()),
            strategyVersion = sp.getInt("strategyVersion", d.strategyVersion),
        )
    }

    fun saveSettings(s: Settings) {
        if ((auth.getString("token", "") ?: "") != s.token) auth.edit().putString("token", s.token).putLong("token_at", System.currentTimeMillis()).apply()
        sp.edit()
            .putFloat("capital", s.capital.toFloat())
            .putFloat("riskPct", s.riskPct.toFloat())
            .putFloat("dailyLossPct", s.dailyLossPct.toFloat())
            .putFloat("rr", s.rr.toFloat())
            .putInt("maxTrades", s.maxTrades)
            .putInt("maxLosses", s.maxLosses)
            .putBoolean("bgAlerts", s.bgAlerts)
            .putBoolean("setupAlerts", s.setupAlerts)
            .putInt("smaFast", s.smaFast)
            .putInt("smaSlow", s.smaSlow)
            .putBoolean("paperAuto", s.paperAuto)
            .putInt("minScore", s.minScore)
            .putFloat("minRR", s.minRR.toFloat())
            .putInt("maxOpen", s.maxOpen)
            .putFloat("profitTargetPct", s.profitTargetPct.toFloat())
            .putBoolean("fnoAccount", s.fnoAccount)
            .putFloat("fnoCapital", s.fnoCapital.toFloat())
            .putStringSet("paused", s.pausedStrategies)
            .putInt("strategyVersion", s.strategyVersion)
            .apply()
    }

    /** Keys of background notifications already sent, so each one fires only once. */
    fun notified(): Set<String> = HashSet(sp.getStringSet("notified", emptySet()) ?: emptySet())

    fun markNotified(key: String) {
        // Kept in order, so trimming drops the oldest keys and never a recent one.
        val order = (sp.getString("notified_order", null)?.split('\n') ?: notified().toList()).filter { it != key && it.isNotBlank() } + key
        val kept = order.takeLast(300)
        sp.edit().putString("notified_order", kept.joinToString("\n")).putStringSet("notified", kept.toSet()).apply()
    }

    fun loadWatchlist(): List<Instrument> {
        val raw = sp.getString("watchlist", null)
        val list = if (raw == null) DEFAULT_WATCHLIST else try {
            val a = JSONArray(raw)
            (0 until a.length()).map {
                val o = a.getJSONObject(it)
                Instrument(o.getString("s"), o.getString("n"), o.getString("k"))
            }
        } catch (e: Exception) {
            DEFAULT_WATCHLIST
        }
        Market.register(INDICES + list)
        return list
    }

    fun saveWatchlist(list: List<Instrument>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("s", it.symbol).put("n", it.name).put("k", it.key)) }
        sp.edit().putString("watchlist", a.toString()).apply()
    }

    fun loadJournal(): List<JournalEntry> {
        val raw = sp.getString("journal", null) ?: return emptyList()
        return try {
            val a = JSONArray(raw)
            (0 until a.length()).map {
                val o = a.getJSONObject(it)
                JournalEntry(
                    o.getLong("id"), o.getLong("t"), o.getString("sym"), o.getString("side"), o.getInt("q"),
                    o.getDouble("en"), o.getDouble("ex"), o.optString("emo", ""), o.optString("note", ""),
                    o.optDouble("risk", 0.0),
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun saveJournal(list: List<JournalEntry>) {
        val a = JSONArray()
        list.forEach {
            a.put(
                JSONObject().put("id", it.id).put("t", it.time).put("sym", it.symbol).put("side", it.side)
                    .put("q", it.qty).put("en", it.entry).put("ex", it.exit).put("emo", it.emotion)
                    .put("note", it.note).put("risk", it.risk),
            )
        }
        sp.edit().putString("journal", a.toString()).apply()
    }

    fun loadPositions(): List<Position> {
        val raw = sp.getString("positions", null) ?: return emptyList()
        return try {
            val a = JSONArray(raw)
            (0 until a.length()).map {
                val o = a.getJSONObject(it)
                Position(
                    o.getLong("id"), o.getString("sym"), o.getString("key"), o.getString("side"), o.getInt("q"),
                    o.getDouble("en"), o.getDouble("sl"), o.getDouble("tg"), o.getLong("t"), o.optDouble("risk", 0.0),
                    o.optString("al", ""),
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun savePositions(list: List<Position>) {
        val a = JSONArray()
        list.forEach {
            a.put(
                JSONObject().put("id", it.id).put("sym", it.symbol).put("key", it.key).put("side", it.side)
                    .put("q", it.qty).put("en", it.entry).put("sl", it.stop).put("tg", it.target)
                    .put("t", it.openedAt).put("risk", it.risk).put("al", it.alerted),
            )
        }
        sp.edit().putString("positions", a.toString()).apply()
    }

    fun loadAlerts(): List<PriceAlert> {
        val raw = sp.getString("alerts", null) ?: return emptyList()
        return try {
            val a = JSONArray(raw)
            (0 until a.length()).map {
                val o = a.getJSONObject(it)
                PriceAlert(o.getLong("id"), o.getString("sym"), o.getString("key"), o.getBoolean("above"), o.getDouble("p"), o.optBoolean("done", false))
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun saveAlerts(list: List<PriceAlert>) {
        val a = JSONArray()
        list.forEach {
            a.put(JSONObject().put("id", it.id).put("sym", it.symbol).put("key", it.key).put("above", it.above).put("p", it.price).put("done", it.triggered))
        }
        sp.edit().putString("alerts", a.toString()).apply()
    }
}
