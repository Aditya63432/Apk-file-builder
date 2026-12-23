package com.marketmind.ai

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/** Writes a whole file so that a crash or power loss leaves either the old or the new version, never half of one. */
object SafeFile {
    fun write(f: File, text: String) {
        f.parentFile?.mkdirs()
        val tmp = File(f.path + ".tmp")
        FileOutputStream(tmp).use { it.write(text.toByteArray()); it.fd.sync() }
        if (!tmp.renameTo(f)) { tmp.copyTo(f, overwrite = true); tmp.delete() }
    }
}

/**
 * Append-only file with one JSON record per line. Records are never edited or removed. A line that was cut off by
 * a crash is skipped when reading and does not affect any other line.
 */
class FileLog(private val file: File) {
    private val ids = HashSet<Long>()
    private var loaded = false

    private fun parse(line: String): JSONObject? = try { JSONObject(line) } catch (e: Exception) { null }

    @Synchronized fun readAll(): List<JSONObject> =
        if (!file.exists()) emptyList() else file.readLines().filter { it.isNotBlank() }.mapNotNull(::parse)

    private fun load() {
        if (loaded) return
        readAll().forEach { ids.add(it.optLong("id", 0L)) }
        loaded = true
    }

    /** Adds records whose "id" is not in the file yet. Returns how many were added. */
    @Synchronized fun append(records: List<JSONObject>): Int {
        load()
        val fresh = records.filter { it.optLong("id", 0L) !in ids }
        if (fresh.isEmpty()) return 0
        file.parentFile?.mkdirs()
        val needsBreak = file.exists() && file.length() > 0 && file.inputStream().use { s -> s.skip(file.length() - 1); s.read() != '\n'.code }
        FileOutputStream(file, true).use { o ->
            if (needsBreak) o.write('\n'.code)
            fresh.forEach { o.write((it.toString() + "\n").toByteArray()) }
            o.fd.sync()
        }
        fresh.forEach { ids.add(it.optLong("id", 0L)) }
        return fresh.size
    }
}

/** Turns the paper book into text and back. Old saved books without the newer fields still load. */
object PaperCodec {
    fun trade(it: PaperTrade): JSONObject = JSONObject().put("id", it.id).put("pid", it.posId).put("sym", it.symbol).put("long", it.long).put("q", it.qty)
        .put("en", it.entry).put("ex", it.exit).put("ot", it.openedAt).put("ct", it.closedAt).put("pnl", it.pnl)
        .put("cost", it.cost).put("risk", it.risk).put("why", it.reason).put("gr", it.grade).put("sc", it.score).put("kind", it.kind).put("lbl", it.label)
        .put("strat", it.strategy).put("reg", it.regime).put("tot", it.total).put("ver", it.version).put("rr", it.rr).put("acct", it.account)

    fun trade(t: JSONObject) = PaperTrade(
        t.getLong("id"), t.getLong("pid"), t.getString("sym"), t.getBoolean("long"), t.getInt("q"),
        t.getDouble("en"), t.getDouble("ex"), t.getLong("ot"), t.getLong("ct"), t.getDouble("pnl"),
        t.getDouble("cost"), t.getDouble("risk"), t.getString("why"), t.optString("gr", ""), t.optInt("sc", 0), t.optString("kind", "EQ"), t.optString("lbl", ""),
        t.optString("strat", ""), t.optString("reg", ""), t.optInt("tot", 0), t.optInt("ver", 1), t.optDouble("rr", 0.0), t.optString("acct", MAIN),
    )

    private fun pos(it: PaperPos) = JSONObject().put("id", it.id).put("sym", it.symbol).put("key", it.key).put("long", it.long)
        .put("q", it.qty).put("iq", it.initQty).put("en", it.entry).put("sl", it.stop).put("tg", it.target)
        .put("t", it.openedAt).put("pu", it.perUnit).put("part", it.partial).put("gr", it.grade).put("sc", it.score)
        .put("kind", it.kind).put("lbl", it.label).put("lot", it.lot).put("uk", it.underKey).put("bull", it.bullish)
        .put("strat", it.strategy).put("reg", it.regime).put("tot", it.total).put("ver", it.version).put("rr", it.rr)
        .put("note", it.note).put("inv", it.invalidIf).put("lp", it.lastPrice).put("la", it.lastAt)

    private fun pos(p: JSONObject) = PaperPos(
        p.getLong("id"), p.getString("sym"), p.getString("key"), p.getBoolean("long"),
        p.getInt("q"), p.getInt("iq"), p.getDouble("en"), p.getDouble("sl"), p.getDouble("tg"),
        p.getLong("t"), p.getDouble("pu"), p.getBoolean("part"), p.optString("gr", ""), p.optInt("sc", 0),
        p.optString("kind", "EQ"), p.optString("lbl", ""), p.optInt("lot", 1), p.optString("uk", ""), p.optBoolean("bull", true),
        p.optString("strat", ""), p.optString("reg", ""), p.optInt("tot", 0), p.optInt("ver", 1), p.optDouble("rr", 0.0),
        p.optString("note", ""), p.optString("inv", ""), p.optDouble("lp", 0.0), p.optLong("la", 0L),
    )

    fun encode(b: PaperBook): String {
        val p = JSONArray(); b.positions.forEach { p.put(pos(it)) }
        val t = JSONArray(); b.trades.forEach { t.put(trade(it)) }
        val l = JSONArray(); b.log.forEach { l.put(it) }
        val cd = JSONObject(); b.cooldown.forEach { (k, v) -> cd.put(k, v) }
        return JSONObject().put("start", b.startCapital).put("real", b.realized).put("pos", p).put("tr", t).put("log", l).put("cd", cd).toString()
    }

    /** Null means the text is damaged. The caller must not treat that as an empty account. */
    fun decode(raw: String): PaperBook? = try {
        val o = JSONObject(raw)
        val p = o.getJSONArray("pos"); val t = o.getJSONArray("tr"); val l = o.getJSONArray("log")
        val cd = o.optJSONObject("cd")
        PaperBook(
            o.getDouble("start"), o.getDouble("real"),
            (0 until p.length()).map { pos(p.getJSONObject(it)) },
            (0 until t.length()).map { trade(t.getJSONObject(it)) },
            (0 until l.length()).map { l.getString(it) },
            cd?.keys()?.asSequence()?.associateWith { k -> cd.getLong(k) } ?: emptyMap(),
        )
    } catch (e: Exception) { null }

    /**
     * Picks the best available copy: the current one, then the last good copy, then a book rebuilt from the permanent
     * trade history. Open positions can only come from the first two.
     */
    fun recover(raw: String?, good: String?, history: List<PaperTrade>, capital: Double): Pair<PaperBook, String?> {
        if (raw == null && good == null) return PaperBook(capital) to null
        raw?.let(::decode)?.let { return it to null }
        good?.let(::decode)?.let { return it to "The saved paper account was damaged. The last good copy was restored." }
        return PaperBook(capital, history.sumOf { it.pnl }, trades = history.takeLast(1000)) to
            "The saved paper account was damaged. It was rebuilt from the trade history."
    }
}

/** Joins two JSON lists by "id" (or another field). Entries already present win. */
fun mergeById(current: JSONArray, incoming: JSONArray, field: String = "id"): JSONArray {
    val seen = HashSet<String>()
    val out = JSONArray()
    for (a in listOf(current, incoming)) for (i in 0 until a.length()) {
        val o = a.getJSONObject(i)
        if (seen.add(o.opt(field).toString())) out.put(o)
    }
    return out
}
