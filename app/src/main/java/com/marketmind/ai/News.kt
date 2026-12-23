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
                        val tp = NewsTone.topicOf(title)
                        out.add(NewsItem(title, link, source, date.take(22), NewsTone.tone(title), tp?.let { it.label + ": " + it.effect } ?: "", tp?.severity ?: 0))
                    }
                }
            }
            ev = parser.next()
        }
        out.take(30).sortedByDescending { it.severity }
    }
}
