package com.marketmind.ai

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

class DataTest {
    private var t = Fx.ms(Fx.at(9, 15))
    private fun gate(s: Int = 4, m: Int = 45, d: Int = 4900) = RequestGate(s, m, d) { t }

    @Test fun neverPassesTheProviderLimits() {
        val g = gate()
        val sent = ArrayList<Long>()
        val end = t + 375 * 60_000L
        while (t < end) { val w = g.tryTake(Pri.EXIT); if (w == 0L) sent += t else if (w < 0) break else t += w }
        assertEquals(4900, sent.size)
        for (i in sent.indices) {
            assertTrue(sent.subList(maxOf(0, i - 60), i + 1).count { sent[i] - it < 1_000 } <= 5)
            assertTrue(sent.subList(maxOf(0, i - 60), i + 1).count { sent[i] - it < 60_000 } <= 50)
        }
    }

    @Test fun scansStopBeforePricesDo() {
        val g = gate(100, 100_000, 100)
        var scans = 0
        while (g.tryTake(Pri.SCAN) == 0L) { scans++; t += 100 }
        assertEquals(90, scans)
        assertEquals(-1L, g.tryTake(Pri.SCAN))
        assertEquals(0L, g.tryTake(Pri.EXIT))
    }

    @Test fun countSurvivesRestartAndResetsNextDay() {
        val g = gate()
        g.restore("2026-12-23", 4900)
        assertEquals(-1L, g.tryTake(Pri.EXIT))
        t += 24 * 3600_000L
        assertEquals(0L, g.tryTake(Pri.EXIT))
        assertEquals(1, g.usedToday())
    }

    @Test fun waitsAfterTooManyRequestsReply() {
        val g = gate(); g.pause(60_000)
        assertEquals(60_000L, g.tryTake(Pri.EXIT))
    }

    @Test fun cacheSharesOneRequestAndDoesNotKeepFailures() = runBlocking {
        val c = TimedCache<Int> { t }
        var n = 0
        val go = CompletableDeferred<Unit>()
        val a = async { c.get("k", 1000) { n++; go.await(); 7 } }
        val b = async { c.get("k", 1000) { n++; 8 } }
        go.complete(Unit)
        assertEquals(7, a.await()); assertEquals(7, b.await()); assertEquals(1, n)
        t += 2000
        try { c.get("k", 1000) { throw IOException("x") }; fail() } catch (e: IOException) { }
        assertEquals(9, c.get("k", 1000) { 9 })
    }

    @Test fun oneBadNameDoesNotStopOtherPrices() = runBlocking {
        val bad = HashSet<String>(); var calls = 0
        val load: suspend (List<String>) -> Map<String, Int> = { l -> calls++; if ("TYPO" in l) throw IOException("HTTP 400 Invalid symbol provided"); l.associateWith { 1 } }
        val names = (1..20).map { "S$it" } + "TYPO"
        assertEquals(20, fetchSkippingBad(names, bad, load).size); assertEquals(setOf("TYPO"), bad)
        calls = 0; fetchSkippingBad(names, bad, load); assertEquals(1, calls) // remembered
        try { fetchSkippingBad<Int>(listOf("A"), bad) { _: List<String> -> throw IOException("timeout") }; fail() } catch (e: IOException) { }
    }

    @Test fun symbolFileGivesContractsEvenWithCommaInName() {
        val exp1 = Fx.at(15, 30, java.time.LocalDate.of(2026, 12, 29)).toEpochSecond()
        val exp0 = Fx.at(15, 30).toEpochSecond()
        val b = Contracts.Builder()
        b.add("101,NIFTY FUT,11,65,0.1,,0915-1530|:,2026-12-23,$exp0,NSE:NIFTY26D23FUT,10,11,1,NIFTY,26000,-1.0,XX,1,None,0,0.0")
        b.add("101,NIFTY, 29 Dec FUT,11,65,0.1,,0915-1530|:,2026-12-23,$exp1,NSE:NIFTY26DECFUT,10,11,1,NIFTY,26000,-1.0,XX,1,None,0,0.0")
        b.add("101,SENSEX CE,14,20,0.05,,0915-1530|:,2026-12-23,$exp1,BSE:SENSEX26DEC85000CE,12,11,1,SENSEX,1,85000.0,CE,1,None,0,0.0")
        b.add("101,Nifty IT,10,1,0.05,,0915-1530|:,2026-12-23,,NSE:NIFTYIT-INDEX,10,10,1,NIFTYIT,1,-1.0,XX,1,None,0,0.0")
        b.add("garbage"); b.add("")
        val k = Contracts.decode(Contracts.encode(b.build(Fx.day)))!!
        assertEquals("NSE:NIFTY26DECFUT", k.future("NIFTY", Fx.day)!!.ticker) // the one expiring today is skipped
        assertEquals(65, k.future("NIFTY", Fx.day)!!.lot)
        assertEquals(20, k.optionLot("SENSEX", "2026-12-29"))
        assertEquals(0, k.optionLot("SENSEX", "2027-01-28")) // unknown, never guessed
        assertTrue("NSE:NIFTYIT-INDEX" in k.indexTickers)
        assertNull(Contracts.decode("D,2026-12-23\nF,x"))
    }

    @Test fun fyersNames() {
        assertEquals("BSE:SENSEX-INDEX", Market.fyersSymbolFor(INDICES[2]))
        assertEquals("NSE:NIFTY50-INDEX", Market.fyersSymbolFor(INDICES[0]))
        assertEquals("NSE:TCS-EQ", Market.fyersSymbolFor(DEFAULT_WATCHLIST[1]))
        assertEquals("BSE:SBIN-A", Market.fyersSymbolFor(Instrument("SBIN", "", "BSE:SBIN-A")))
    }

    private fun tmp() = Files.createTempDirectory("mm").toFile()

    @Test fun historySurvivesRestartCrashAndDuplicates() {
        val f = File(tmp(), "history/trades.jsonl")
        assertEquals(2, FileLog(f).append(listOf(1L, 2L).map { JSONObject().put("id", it) }))
        f.appendText("{\"id\":3,\"cut") // power lost while writing
        val again = FileLog(f)
        assertEquals(1, again.append(listOf(2L, 4L).map { JSONObject().put("id", it) }))
        assertEquals(listOf(1L, 2L, 4L), FileLog(f).readAll().map { it.getLong("id") })
    }

    private val book = PaperBook(100000.0, 480.0, listOf(PaperPos(9, "ABC", "k", true, 5, 10, 100.0, 95.0, 110.0, 1L, 5.0, true, "A", 60, note = "why \"x\"")), listOf(Fx.trade(1, 500.0), Fx.trade(2, -20.0)), listOf("a"), mapOf("k" to 5L))

    @Test fun bookRoundTrip() = assertEquals(book, PaperCodec.decode(PaperCodec.encode(book)))

    @Test fun oldBookFromCurrentAppStillLoads() {
        val old = """{"start":100000,"real":12.5,"pos":[{"id":1,"sym":"TCS","key":"NSE_EQ|X","long":true,"q":3,"iq":3,"en":10.5,"sl":9,"tg":13,"t":5,"pu":1.5,"part":false,"gr":"A","sc":55}],"tr":[{"id":7,"pid":1,"sym":"TCS","long":true,"q":1,"en":1,"ex":2,"ot":1,"ct":2,"pnl":12.5,"cost":0,"risk":10,"why":"Target"}],"log":["hi"],"cd":{}}"""
        val b = PaperCodec.decode(old)!!
        assertEquals("TCS", b.positions[0].symbol); assertEquals(1, b.trades[0].version); assertEquals(0, b.trades[0].total); assertEquals(MAIN, b.trades[0].account)
    }

    @Test fun damagedBookIsNeverTreatedAsEmpty() {
        val bad = PaperCodec.encode(book).dropLast(20)
        assertNull(PaperCodec.decode(bad))
        assertEquals(book, PaperCodec.recover(bad, PaperCodec.encode(book), emptyList(), 1.0).first)
        val (b, note) = PaperCodec.recover(bad, "also bad", book.trades, 100000.0)
        assertEquals(480.0, b.realized, 0.01); assertEquals(2, b.trades.size); assertNotNull(note)
        assertNull(PaperCodec.recover(null, null, emptyList(), 5.0).second) // a new install is not an error
    }

    @Test fun backupMergeKeepsWhatIsHere() {
        val m = mergeById(JSONArray("""[{"id":1,"a":"mine"}]"""), JSONArray("""[{"id":1,"a":"other"},{"id":2,"a":"new"}]"""))
        assertEquals(2, m.length()); assertEquals("mine", m.getJSONObject(0).getString("a"))
    }

    @Test fun backupSettingsHaveNoToken() {
        val s = Settings(token = "SECRET", minScore = 77, pausedStrategies = setOf("A b", "C"))
        val o = SettingsCodec.encode(s)
        assertFalse(o.toString().contains("SECRET"))
        val r = SettingsCodec.decode(o, Settings(token = "mine"))
        assertEquals("mine", r.token); assertEquals(77, r.minScore); assertEquals(setOf("A b", "C"), r.pausedStrategies)
    }

    @Test fun headlinesMatchWholeWords() {
        assertNull(NewsTone.topicOf("Infosys wins software award"))
        assertEquals("Neutral", NewsTone.tone("Markets steady against dollar"))
        assertEquals("Neutral", NewsTone.tone("Commission approves enterprise plan"))
        assertEquals("Geopolitics", NewsTone.topicOf("Oil jumps as war fears grow")?.label)
        assertEquals("Positive", NewsTone.tone("Sensex rallies 500 points")); assertEquals("Negative", NewsTone.tone("Nifty falls, banks slump"))
    }

    @Test fun chainParsing() {
        val c = Fyers.parseChain("""{"data":{"callOi":10,"putOi":20,"optionsChain":[{"option_type":"","strike_price":-1,"ltp":25000,"symbol":"i"},{"option_type":"CE","strike_price":25000,"ltp":120,"bid":119.5,"ask":120.5,"oi":1000,"oich":100,"volume":5,"symbol":"c"},{"option_type":"PE","strike_price":25000,"ltp":110,"oi":1500,"prev_oi":1000,"symbol":"p"}]}}""", "2026-12-29")
        assertEquals(25000.0, c.spot, 0.0); val s = c.strikes.single()
        assertEquals(100.0, s.callOiCh, 0.0); assertEquals(500.0, s.putOiCh, 0.0); assertEquals(119.5, s.callBid, 0.0)
        val g = OptionsAnalytics.withGreeks(c, Fx.day).strikes.single()
        assertTrue(g.callDelta in 0.45..0.6); assertTrue(g.putDelta in -0.55..-0.4); assertTrue(g.callIv in 5.0..30.0)
        val r = OptionsAnalytics.read(OptionsAnalytics.withGreeks(c, Fx.day), "T")!!
        assertTrue(r.oiFlow!! > 0.5); assertEquals(1.5 - 1000.0 / 900, r.pcrChange!!, 0.001)
    }
}
