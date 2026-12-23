package com.marketmind.ai

import org.json.JSONObject

/** Settings as text for the backup file. The broker token is never included. */
object SettingsCodec {
    fun encode(s: Settings): JSONObject = JSONObject()
        .put("capital", s.capital).put("riskPct", s.riskPct).put("dailyLossPct", s.dailyLossPct).put("rr", s.rr)
        .put("maxTrades", s.maxTrades).put("maxLosses", s.maxLosses).put("smaFast", s.smaFast).put("smaSlow", s.smaSlow)
        .put("minScore", s.minScore).put("minRR", s.minRR).put("maxOpen", s.maxOpen).put("profitTargetPct", s.profitTargetPct)
        .put("fnoAccount", s.fnoAccount).put("fnoCapital", s.fnoCapital)
        .put("paused", s.pausedStrategies.joinToString("|")).put("ver", s.strategyVersion)

    fun decode(o: JSONObject, base: Settings) = base.copy(
        capital = o.optDouble("capital", base.capital), riskPct = o.optDouble("riskPct", base.riskPct),
        dailyLossPct = o.optDouble("dailyLossPct", base.dailyLossPct), rr = o.optDouble("rr", base.rr),
        maxTrades = o.optInt("maxTrades", base.maxTrades), maxLosses = o.optInt("maxLosses", base.maxLosses),
        smaFast = o.optInt("smaFast", base.smaFast), smaSlow = o.optInt("smaSlow", base.smaSlow),
        minScore = o.optInt("minScore", base.minScore), minRR = o.optDouble("minRR", base.minRR), maxOpen = o.optInt("maxOpen", base.maxOpen),
        profitTargetPct = o.optDouble("profitTargetPct", base.profitTargetPct),
        fnoAccount = o.optBoolean("fnoAccount", base.fnoAccount), fnoCapital = o.optDouble("fnoCapital", base.fnoCapital),
        pausedStrategies = o.optString("paused", "").split('|').filter { it.isNotBlank() }.toSet(), strategyVersion = o.optInt("ver", base.strategyVersion),
    )
}
