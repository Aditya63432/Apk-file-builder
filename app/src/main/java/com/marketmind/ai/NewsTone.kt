package com.marketmind.ai

/** Headline checks that match whole words only, so "software" is not read as "war" and "against" is not read as "gain". */
object NewsTone {
    private fun words(vararg w: String) = Regex("\\b(?:${w.joinToString("|")})(?:s|es|d|ed|ing)?\\b")
    private val pos = words("surge", "surging", "rally", "rallies", "rallied", "gain", "jump", "rise", "rising", "rose", "record high", "bullish", "upgrade", "beat", "profit", "soar", "rebound")
    private val neg = words("fall", "fell", "drop", "dropped", "crash", "slump", "plunge", "plunging", "loss", "losses", "bearish", "downgrade", "miss", "sell-off", "selloff", "tumble", "tumbling", "weak", "weaken", "slide", "sliding", "slid")

    data class Topic(val match: Regex, val label: String, val effect: String, val severity: Int)
    private val topics = listOf(
        Topic(words("crude", "oil price", "brent", "opec"), "Crude oil", "Crude moves hit OMCs, airlines, paints, and the rupee. Higher crude is usually negative for India.", 2),
        Topic(words("rbi", "repo rate", "monetary policy", "mpc"), "RBI / interest rates", "Rate news moves banks, NBFCs, real estate and autos most.", 3),
        Topic(words("fed", "federal reserve", "powell", "fomc", "rate cut", "rate hike"), "US Fed", "US rate news moves global money flows and Indian IT and banks.", 3),
        Topic(words("war", "missile", "attack", "ceasefire", "tension", "sanction"), "Geopolitics", "Conflict raises fear, oil and gold, and often hurts Indian markets short term.", 3),
        Topic(words("tariff", "trade deal", "trade war"), "Trade / tariffs", "Tariffs hit exporters such as IT, pharma, textiles and auto parts.", 2),
        Topic(words("rupee", "dollar index", "forex reserve"), "Rupee / dollar", "A weaker rupee helps IT and pharma exporters and hurts importers and oil companies.", 2),
        Topic(words("fii", "fpi", "foreign investor"), "Foreign investor flows", "Heavy foreign selling pressures the whole market, heavy buying supports it.", 2),
        Topic(words("budget", "gst", "tax"), "Budget / tax policy", "Policy changes can move specific sectors sharply.", 2),
        Topic(words("monsoon", "inflation", "cpi", "gdp"), "Economy data", "Inflation and growth data change rate expectations.", 1),
        Topic(words("china", "stimulus"), "China", "China news affects metals and global risk mood.", 1),
        Topic(words("sebi"), "SEBI rules", "New rules can change how options and brokers work.", 2),
    )

    fun topicOf(title: String): Topic? { val t = title.lowercase(); return topics.firstOrNull { it.match.containsMatchIn(t) } }

    fun tone(title: String): String {
        val t = title.lowercase()
        val p = pos.containsMatchIn(t)
        val n = neg.containsMatchIn(t)
        return when { p && n -> "Mixed"; p -> "Positive"; n -> "Negative"; else -> "Neutral" }
    }
}
