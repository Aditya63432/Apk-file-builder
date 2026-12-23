package com.marketmind.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.LocalDate

data class FutContract(val ticker: String, val under: String, val expiry: LocalDate, val lot: Int)

/** Today's futures, option lot sizes and index names, read from the public FYERS symbol files. Nothing here is hard-coded. */
class ContractBook(
    val day: LocalDate,
    val futures: Map<String, List<FutContract>>,
    val optionLots: Map<String, Int>, // "NIFTY|2026-12-29" -> lot
    val indexTickers: Set<String>,
) {
    /** Nearest future that does not expire today. */
    fun future(under: String, today: LocalDate): FutContract? = futures[under]?.filter { it.expiry.isAfter(today) }?.minByOrNull { it.expiry }
    fun optionLot(under: String, expiry: String): Int = optionLots["$under|$expiry"] ?: 0
    fun hasOptions(under: String): Boolean = optionLots.keys.any { it.startsWith("$under|") }
}

object Contracts {
    private const val BASE = "https://public.fyers.in/sym_details"
    private val lock = Mutex()
    @Volatile var book: ContractBook? = null
        private set
    private var retryAt = 0L
    /** App-private folder for the day's compact copy. Set once by [Store]. */
    @Volatile var dir: File? = null

    /** The name used in the symbol files for an instrument: NIFTY, BANKNIFTY, SENSEX, or the stock symbol. */
    fun underlying(i: Instrument): String = when {
        i.key.contains("Nifty 50") -> "NIFTY"
        i.key.contains("Nifty Bank") -> "BANKNIFTY"
        else -> i.symbol.uppercase()
    }

    class Builder {
        val futures = HashMap<String, ArrayList<FutContract>>()
        val lots = HashMap<String, Int>()
        val indices = HashSet<String>()

        /** Columns are located from the ticker (such as NSE:NIFTY26DECFUT) so a comma inside a name cannot shift them. */
        fun add(line: String) {
            val f = line.split(',')
            val t = f.indexOfFirst { (it.startsWith("NSE:") || it.startsWith("BSE:")) && it.length > 5 }
            if (t < 0) return
            val ticker = f[t]
            if (ticker.endsWith("-INDEX")) { indices.add(ticker); return }
            if (t < 6 || f.size <= t + 7) return
            val opt = f[t + 7]
            val isFut = ticker.endsWith("FUT")
            if (!isFut && opt != "CE" && opt != "PE") return
            val lot = f[t - 6].trim().toDoubleOrNull()?.toInt() ?: return
            val secs = f[t - 1].trim().toDoubleOrNull()?.toLong() ?: return
            if (lot < 1 || secs <= 0) return
            val exp = Instant.ofEpochSecond(secs).atZone(IST).toLocalDate()
            val under = f[t + 4].trim()
            if (under.isEmpty()) return
            if (isFut) futures.getOrPut(under) { ArrayList() }.add(FutContract(ticker, under, exp, lot))
            else lots["$under|$exp"] = lot
        }

        fun build(day: LocalDate) = ContractBook(day, futures, lots, indices)
    }

    private fun stream(url: String, b: Builder) {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 40_000
        try { c.inputStream.bufferedReader().useLines { ls -> ls.forEach(b::add) } } finally { c.disconnect() }
    }

    fun encode(b: ContractBook): String = buildString {
        append("D,").append(b.day).append('\n')
        b.futures.values.flatten().forEach { append("F,${it.ticker},${it.under},${it.expiry},${it.lot}\n") }
        b.optionLots.forEach { (k, v) -> append("O,$k,$v\n") }
        b.indexTickers.forEach { append("I,$it\n") }
        append("END\n")
    }

    fun decode(text: String): ContractBook? = try {
        val ls = text.lines().filter { it.isNotEmpty() }
        if (ls.last() != "END") null else {
            val b = Builder()
            ls.forEach { l ->
                val p = l.split(',')
                when (p[0]) {
                    "F" -> b.futures.getOrPut(p[2]) { ArrayList() }.add(FutContract(p[1], p[2], LocalDate.parse(p[3]), p[4].toInt()))
                    "O" -> b.lots[p[1]] = p[2].toInt()
                    "I" -> b.indices.add(p[1])
                }
            }
            b.build(LocalDate.parse(ls.first().removePrefix("D,")))
        }
    } catch (e: Exception) { null }

    /** Loads the files at most once a day. Returns yesterday's copy or null if the download fails. */
    suspend fun ensure(today: LocalDate): ContractBook? {
        book?.let { if (it.day == today) return it }
        return lock.withLock {
            book?.let { if (it.day == today) return@withLock it }
            withContext(Dispatchers.IO) {
                val file = dir?.let { File(it, "contracts.txt") }
                if (book == null && file != null && file.exists()) book = decode(file.readText())
                if (book?.day != today && System.currentTimeMillis() >= retryAt) {
                    try {
                        val b = Builder()
                        stream("$BASE/NSE_FO.csv", b)
                        if (b.futures.isEmpty()) throw java.io.IOException("empty symbol file")
                        runCatching { stream("$BASE/BSE_FO.csv", b) }
                        runCatching { stream("$BASE/NSE_CM.csv", b) }
                        val nb = b.build(today)
                        book = nb
                        file?.let { SafeFile.write(it, encode(nb)) }
                    } catch (e: Exception) {
                        retryAt = System.currentTimeMillis() + 10 * 60_000
                    }
                }
            }
            book
        }
    }
}

/** Sector indices. FYERS names are looked up in the day's symbol file, so a sector that is not listed is simply left out. */
object Sectors {
    data class Sector(val name: String, val upstox: String, val fyers: List<String>)
    val all = listOf(
        Sector("Banks", "NSE_INDEX|Nifty Bank", listOf("NSE:NIFTYBANK-INDEX")),
        Sector("IT", "NSE_INDEX|Nifty IT", listOf("NSE:NIFTYIT-INDEX")),
        Sector("Auto", "NSE_INDEX|Nifty Auto", listOf("NSE:NIFTYAUTO-INDEX")),
        Sector("Pharma", "NSE_INDEX|Nifty Pharma", listOf("NSE:NIFTYPHARMA-INDEX")),
        Sector("FMCG", "NSE_INDEX|Nifty FMCG", listOf("NSE:NIFTYFMCG-INDEX")),
        Sector("Metal", "NSE_INDEX|Nifty Metal", listOf("NSE:NIFTYMETAL-INDEX")),
        Sector("Realty", "NSE_INDEX|Nifty Realty", listOf("NSE:NIFTYREALTY-INDEX")),
        Sector("Energy", "NSE_INDEX|Nifty Energy", listOf("NSE:NIFTYENERGY-INDEX")),
        Sector("PSU banks", "NSE_INDEX|Nifty PSU Bank", listOf("NSE:NIFTYPSUBANK-INDEX")),
        Sector("Financials", "NSE_INDEX|Nifty Fin Service", listOf("NSE:FINNIFTY-INDEX", "NSE:NIFTYFINSERVICE-INDEX")),
    )

    fun keys(token: String): Map<String, String> = all.mapNotNull { s ->
        val k = if (Market.isFyers(token)) s.fyers.firstOrNull { Contracts.book?.indexTickers?.contains(it) == true } else s.upstox
        k?.let { s.name to it }
    }.toMap()
}
