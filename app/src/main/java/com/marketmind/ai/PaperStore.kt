package com.marketmind.ai

import org.json.JSONArray
import org.json.JSONObject

private val PAPER_LOCK = Any()

fun Store.loadPaper(defaultCapital: Double): PaperBook {
    val raw = sp.getString("paper", null) ?: return PaperBook(defaultCapital)
    return try {
        val o = JSONObject(raw)
        val pos = o.getJSONArray("pos")
        val tr = o.getJSONArray("tr")
        val lg = o.getJSONArray("log")
        val cd = o.optJSONObject("cd")
        PaperBook(
            startCapital = o.getDouble("start"),
            realized = o.getDouble("real"),
            positions = (0 until pos.length()).map {
                val p = pos.getJSONObject(it)
                PaperPos(
                    p.getLong("id"), p.getString("sym"), p.getString("key"), p.getBoolean("long"),
                    p.getInt("q"), p.getInt("iq"), p.getDouble("en"), p.getDouble("sl"), p.getDouble("tg"),
                    p.getLong("t"), p.getDouble("pu"), p.getBoolean("part"), p.optString("gr", ""), p.optInt("sc", 0),
                    p.optString("kind", "EQ"), p.optString("lbl", ""), p.optInt("lot", 1), p.optString("uk", ""), p.optBoolean("bull", true),
                )
            },
            trades = (0 until tr.length()).map {
                val t = tr.getJSONObject(it)
                PaperTrade(
                    t.getLong("id"), t.getLong("pid"), t.getString("sym"), t.getBoolean("long"), t.getInt("q"),
                    t.getDouble("en"), t.getDouble("ex"), t.getLong("ot"), t.getLong("ct"), t.getDouble("pnl"),
                    t.getDouble("cost"), t.getDouble("risk"), t.getString("why"), t.optString("gr", ""), t.optInt("sc", 0), t.optString("kind", "EQ"), t.optString("lbl", ""),
                )
            },
            log = (0 until lg.length()).map { lg.getString(it) },
            cooldown = cd?.keys()?.asSequence()?.associateWith { k -> cd.getLong(k) } ?: emptyMap(),
        )
    } catch (e: Exception) {
        PaperBook(defaultCapital)
    }
}

fun Store.savePaper(b: PaperBook) {
    val pos = JSONArray()
    b.positions.forEach {
        pos.put(
            JSONObject().put("id", it.id).put("sym", it.symbol).put("key", it.key).put("long", it.long)
                .put("q", it.qty).put("iq", it.initQty).put("en", it.entry).put("sl", it.stop).put("tg", it.target)
                .put("t", it.openedAt).put("pu", it.perUnit).put("part", it.partial).put("gr", it.grade).put("sc", it.score)
                .put("kind", it.kind).put("lbl", it.label).put("lot", it.lot).put("uk", it.underKey).put("bull", it.bullish),
        )
    }
    val tr = JSONArray()
    b.trades.forEach {
        tr.put(
            JSONObject().put("id", it.id).put("pid", it.posId).put("sym", it.symbol).put("long", it.long).put("q", it.qty)
                .put("en", it.entry).put("ex", it.exit).put("ot", it.openedAt).put("ct", it.closedAt).put("pnl", it.pnl)
                .put("cost", it.cost).put("risk", it.risk).put("why", it.reason).put("gr", it.grade).put("sc", it.score).put("kind", it.kind).put("lbl", it.label),
        )
    }
    val lg = JSONArray()
    b.log.forEach { lg.put(it) }
    val cd = JSONObject()
    b.cooldown.forEach { (k, v) -> cd.put(k, v) }
    val o = JSONObject().put("start", b.startCapital).put("real", b.realized).put("pos", pos).put("tr", tr).put("log", lg).put("cd", cd)
    sp.edit().putString("paper", o.toString()).apply()
}

/** Read, change and save the paper book as one step, so the app screen and the background service never overwrite each other. */
fun Store.updatePaper(defaultCapital: Double, f: (PaperBook) -> PaperBook): PaperBook = synchronized(PAPER_LOCK) {
    val n = f(loadPaper(defaultCapital))
    savePaper(n)
    n
}
