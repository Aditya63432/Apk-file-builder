package com.marketmind.ai

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

private val PAPER_LOCK = Any()

/** Permanent history files, shared by the screen and the background service. */
object Archive {
    private var root: File? = null
    private val logs = HashMap<String, FileLog>()
    @Synchronized fun init(ctx: Context) { if (root == null) root = File(ctx.filesDir, "history") }
    @Synchronized fun log(name: String): FileLog = logs.getOrPut(name) { FileLog(File(root, "$name.jsonl")) }
    val trades get() = log("trades")
    val versions get() = log("versions")
}

// The first account keeps its original storage name, so existing data loads unchanged.
private fun paperKey(acct: String) = if (acct == MAIN) "paper" else "paper_$acct"

fun Store.allPaperTrades(): List<PaperTrade> =
    Archive.trades.readAll().mapNotNull { runCatching { PaperCodec.trade(it) }.getOrNull() }.sortedBy { it.closedAt }

fun Store.loadPaper(defaultCapital: Double, acct: String = MAIN): PaperBook = synchronized(PAPER_LOCK) {
    val k = paperKey(acct)
    val raw = sp.getString(k, null)
    if (raw != null) PaperCodec.decode(raw)?.let { return it }
    val good = sp.getString("${k}_good", null)
    val (book, note) = PaperCodec.recover(raw, good, if (raw == null && good == null) emptyList() else allPaperTrades().filter { it.account == acct }, defaultCapital)
    if (note != null) {
        // Keep the damaged text for inspection, then save the recovered book.
        sp.edit().putString("${k}_damaged", raw).putString(k, PaperCodec.encode(book.copy(log = (book.log + note).takeLast(60)))).apply()
    }
    book
}

fun Store.savePaper(b: PaperBook, acct: String = MAIN) {
    val k = paperKey(acct)
    val text = PaperCodec.encode(b)
    Archive.trades.append(b.trades.map { PaperCodec.trade(it.copy(account = acct)) })
    val before = sp.getString(k, null)
    val e = sp.edit().putString(k, text)
    if (before != null && before != text && PaperCodec.decode(before) != null) e.putString("${k}_good", before)
    e.apply()
}

/** Read, change and save the paper book as one step, so the app screen and the background service never overwrite each other. */
fun Store.updatePaper(defaultCapital: Double, acct: String = MAIN, f: (PaperBook) -> PaperBook): PaperBook = synchronized(PAPER_LOCK) {
    val old = loadPaper(defaultCapital, acct)
    val n = f(old)
    if (n != old) savePaper(n, acct)
    n
}

/** One-time copy of trades made before this version into the permanent history. The old data is left where it was. */
fun Store.migrateHistory() = synchronized(PAPER_LOCK) {
    if (sp.getBoolean("history_v2", false)) return@synchronized
    val old = loadPaper(100000.0)
    Archive.trades.append(old.trades.map { PaperCodec.trade(it) })
    sp.edit().putBoolean("history_v2", true).apply()
}

// ---------------- rejected ideas ----------------
fun Store.loadRejects(): List<Reject> = try {
    val a = JSONArray(sp.getString("rejects", null) ?: "[]")
    (0 until a.length()).map {
        val o = a.getJSONObject(it)
        Reject(o.getLong("id"), o.getString("sym"), o.getString("key"), o.getBoolean("bull"), o.getInt("tot"), o.getDouble("p"),
            o.getDouble("sl"), o.getDouble("tg"), o.getString("why"), o.optString("out", ""), o.optLong("done", 0L))
    }
} catch (e: Exception) { emptyList() }

fun Store.saveRejects(l: List<Reject>) {
    val a = JSONArray()
    l.takeLast(400).forEach {
        a.put(JSONObject().put("id", it.id).put("sym", it.symbol).put("key", it.key).put("bull", it.bullish).put("tot", it.total).put("p", it.price)
            .put("sl", it.stop).put("tg", it.target).put("why", it.reason).put("out", it.outcome).put("done", it.doneAt))
    }
    sp.edit().putString("rejects", a.toString()).apply()
}

// ---------------- strategy versions ----------------
fun Store.versions(): List<StrategyVersion> = Archive.versions.readAll().map { StrategyVersion(it.optLong("id"), it.optInt("ver", 2), it.optString("what", "")) }

fun Store.addVersion(ver: Int, what: String) {
    Archive.versions.append(listOf(JSONObject().put("id", System.currentTimeMillis()).put("ver", ver).put("what", what)))
}

// ---------------- backup file ----------------
private val LISTS = listOf("journal", "positions", "alerts")

/** Everything except broker tokens and the FYERS app secret. */
fun Store.exportBackup(): String {
    val o = JSONObject().put("app", "MarketMindAI").put("format", 1).put("at", System.currentTimeMillis())
    for (k in LISTS + listOf("watchlist", "paper", "paper_$FNO", "rejects")) sp.getString(k, null)?.let { o.put(k, it) }
    val s = loadSettings()
    o.put("settings", SettingsCodec.encode(s))
    val t = JSONArray(); Archive.trades.readAll().forEach { t.put(it) }
    val v = JSONArray(); Archive.versions.readAll().forEach { v.put(it) }
    return o.put("trades", t).put("versions", v).toString()
}

/** Adds the backup to what is on the phone. Nothing already here is deleted. */
fun Store.importBackup(text: String): String = synchronized(PAPER_LOCK) {
    val o = JSONObject(text)
    require(o.optString("app") == "MarketMindAI") { "This is not a MarketMind AI backup file." }
    val e = sp.edit()
    for (k in LISTS) if (o.has(k)) e.putString(k, mergeById(JSONArray(sp.getString(k, null) ?: "[]"), JSONArray(o.getString(k))).toString())
    if (o.has("watchlist")) e.putString("watchlist", mergeById(JSONArray(sp.getString("watchlist", null) ?: "[]"), JSONArray(o.getString("watchlist")), "k").toString())
    for (k in listOf("paper", "paper_$FNO")) if (o.has(k)) {
        val mine = sp.getString(k, null)?.let(PaperCodec::decode)
        val theirs = PaperCodec.decode(o.getString(k))
        // The running account is only replaced while it is still empty.
        if (theirs != null && (mine == null || (mine.trades.isEmpty() && mine.positions.isEmpty()))) e.putString(k, o.getString(k))
    }
    e.apply()
    o.optJSONObject("settings")?.let { saveSettings(SettingsCodec.decode(it, loadSettings())) }
    fun recs(k: String): List<JSONObject> = o.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } } ?: emptyList()
    val n = Archive.trades.append(recs("trades"))
    Archive.versions.append(recs("versions"))
    "Backup restored. $n paper trade records added."
}
