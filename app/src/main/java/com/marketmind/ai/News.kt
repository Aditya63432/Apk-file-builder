package com.marketmind.ai

import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Headlines from the Google News RSS feed. Tone is a crude keyword check, not real sentiment analysis. */
object News {
    private val pos = listOf("surge", "rally", "gain", "jump", "rise", "record high", "bullish", "upgrade", "beat", "profit", "soar", "rebound")
    private val neg = listOf("fall", "drop", "crash", "slump", "plunge", "loss", "bearish", "downgrade", "miss", "sell-off", "selloff", "tumble", "weak", "slide")

    private data class Topic(val words: List<String>, val label: String, val effect: String, val severity: Int)
    private val topics = listOf(
        Topic(listOf("crude", "oil price", "brent", "opec"), "Crude oil", "Crude moves hit OMCs, airlines, paints, and the rupee. Higher crude is usually negative for India.", 2),
        Topic(listOf("rbi", "repo rate", "monetary policy", "mpc"), "RBI / interest rates", "Rate news moves banks, NBFCs, real estate and autos most.", 3),
        Topic(listOf("fed ", "federal reserve", "powell", "fomc", "rate cut", "rate hike"), "US Fed", "US rate news moves global money flows and Indian IT and banks.", 3),
        Topic(listOf("war", "missile", "attack", "ceasefire", "tension", "sanction"), "Geopolitics", "Conflict raises fear, oil and gold, and often hurts Indian markets short term.", 3),
        Topic(listOf("tariff", "trade deal", "trade war"), "Trade / tariffs", "Tariffs hit exporters such as IT, pharma, textiles and auto parts.", 2),
        Topic(listOf("rupee", "dollar index", "forex reserves"), "Rupee / dollar", "A weaker rupee helps IT and pharma exporters and hurts importers and oil companies.", 2),
        Topic(listOf("fii", "fpi", "foreign investor"), "Foreign investor flows", "Heavy foreign selling pressures the whole market, heavy buying supports it.", 2),
        Topic(listOf("budget", "gst", "tax"), "Budget / tax policy", "Policy changes can move specific sectors sharply.", 2),
        Topic(listOf("monsoon", "inflation", "cpi", "gdp"), "Economy data", "Inflation and growth data change rate expectations.", 1),
        Topic(listOf("china", "stimulus"), "China", "China news affects metals and global risk mood.", 1),
        Topic(listOf("sebi"), "SEBI rules", "New rules can change how options and brokers work.", 2),
    )
    private fun topicOf(title: String): Topic? {
        val t = " " + title.lowercase() + " "
        return topics.firstOrNull { tp -> tp.words.any { t.contains(it) } }
    }

    private fun tone(title: String): String {
        val t = title.lowercase()
        val p = pos.any { t.contains(it) }
        val n = neg.any { t.contains(it) }
        return when {
            p && n -> "Mixed"
            p -> "Positive"
            n -> "Negative"
            else -> "Neutral"
        }
    }

    const val WORLD_QUERY = "crude oil OR RBI OR Federal Reserve OR tariff OR war OR rupee OR FII India market"

    suspend fun fetch(query: String = "Nifty OR Sensex OR NSE stocks"): List<NewsItem> = withContext(Dispatchers.IO) {
        val q = URLEncoder.encode("$query when:1d", "UTF-8")
        val url = "https://news.google.com/rss/search?q=$q&hl=en-IN&gl=IN&ceid=IN:en"
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 15_000
        c.setRequestProperty("User-Agent", "Mozilla/5.0")
        val parser = Xml.newPullParser()
        parser.setInput(c.inputStream, "UTF-8")
        val out = ArrayList<NewsItem>()
        var inItem = false
        var title = ""
        var link = ""
        var source = ""
        var date = ""
        var ev = parser.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            when (ev) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "item" -> { inItem = true; title = ""; link = ""; source = ""; date = "" }
                    "title" -> if (inItem) title = parser.nextText()
                    "link" -> if (inItem) link = parser.nextText()
                    "source" -> if (inItem) source = parser.nextText()
                    "pubDate" -> if (inItem) date = parser.nextText()
                }
                XmlPullParser.END_TAG -> if (parser.name == "item") {
                    inItem = false
                    if (title.isNotBlank()) {
                        val tp = topicOf(title)
                        out.add(NewsItem(title, link, source, date.take(22), tone(title), tp?.let { it.label + ": " + it.effect } ?: "", tp?.severity ?: 0))
                    }
                }
            }
            ev = parser.next()
        }
        out.take(30).sortedByDescending { it.severity }
    }
}
