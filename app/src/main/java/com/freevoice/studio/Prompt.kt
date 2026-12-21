package com.freevoice.studio

/** What the user asked for in a prompt like "marathi female happy slow". */
data class VoiceRequest(
    val lang: String? = null,
    val gender: Char? = null,
    val accent: String? = null,
    val style: String? = null,
    val speed: Float? = null,
    val voiceId: String? = null,
)

object Prompt {
    private val LANG = mapOf(
        "mr" to listOf("marathi", "मराठी"),
        "hi" to listOf("hindi", "हिंदी", "हिन्दी"),
        "en" to listOf("english", "इंग्रजी", "अंग्रेजी", "अंग्रेज़ी"),
    )
    private val GENDER = mapOf(
        'm' to listOf("male", "man", "boy", "men", "deep", "bass", "पुरुष", "आदमी", "मुलगा", "लड़का", "लडका"),
        'f' to listOf("female", "woman", "girl", "lady", "महिला", "स्त्री", "औरत", "मुलगी", "लड़की", "लडकी"),
    )
    private val ACCENT = mapOf(
        "us" to listOf("american", "us", "usa"),
        "gb" to listOf("british", "uk", "english-uk"),
        "in" to listOf("indian", "desi"),
    )
    private val STYLE = mapOf(
        "happy" to listOf("happy", "excited", "cheerful", "joy", "खुश", "आनंदी"),
        "angry" to listOf("angry", "anger", "गुस्सा", "राग", "रागावलेला"),
        "sad" to listOf("sad", "emotional", "दुखी", "दुःखी", "उदास"),
        "news" to listOf("news", "reporter", "बातमी", "समाचार", "खबर"),
        "fear" to listOf("fear", "scared", "horror", "डर", "भीती"),
        "surprise" to listOf("surprise", "surprised", "shocked", "हैरान", "आश्चर्य"),
        "book" to listOf("story", "storytelling", "book", "narration", "कहानी", "कथा", "गोष्ट"),
        "conversation" to listOf("conversation", "casual", "chat", "बातचीत", "गप्पा"),
        "assistant" to listOf("assistant", "alexa"),
        "wiki" to listOf("wiki", "documentary", "informative", "डॉक्युमेंटरी"),
        "digital" to listOf("digital"),
        "disgust" to listOf("disgust"),
    )
    private val SPEED = mapOf(
        0.8f to listOf("slow", "slowly", "धीरे", "हळू", "हळूहळू"),
        1.2f to listOf("fast", "quick", "तेज", "जलद"),
    )

    private val WORD = Regex("[\\p{L}\\p{M}\\p{N}_-]+")

    fun parse(prompt: String, voices: List<Voice>, base: VoiceRequest = VoiceRequest()): VoiceRequest {
        val words = WORD.findAll(prompt.lowercase()).map { it.value }.toSet()
        fun <K> find(table: Map<K, List<String>>): K? =
            table.entries.firstOrNull { (_, keys) -> keys.any { it in words } }?.key

        var r = base
        find(LANG)?.let { r = r.copy(lang = it) }
        find(GENDER)?.let { r = r.copy(gender = it) }
        find(ACCENT)?.let { r = r.copy(accent = it) }
        find(STYLE)?.let { r = r.copy(style = it) }
        find(SPEED)?.let { r = r.copy(speed = it) }
        // A voice name like "heart", "arjun" or "priyamvada" picks that exact voice
        voices.firstOrNull { it.name.lowercase() in words }?.let { r = r.copy(voiceId = it.id) }
        return r
    }

    // ---------------------------------------------------------------- language detection
    private val MR_HINTS = listOf("आहे", "आहेत", "आणि", "नाही", "होते", "आपण", "मी ", "तुम्ही", "आम्ही", "करूया", "चला", "ळ", "च्या", "मध्ये")
    private val HI_HINTS = listOf("है", "हैं", "और", "नहीं", "था", "थी", "हम ", "आप", "में", "का ", "की ", "के ", "रहे", "चलिए", "यह", "वह")

    fun detectDevanagari(text: String): String {
        val mr = MR_HINTS.sumOf { countOf(text, it) }
        val hi = HI_HINTS.sumOf { countOf(text, it) }
        return if (mr > hi) "mr" else "hi"
    }

    private fun countOf(text: String, s: String): Int {
        var n = 0
        var i = text.indexOf(s)
        while (i >= 0) { n++; i = text.indexOf(s, i + s.length) }
        return n
    }

    /** Split mixed text like "आज technology की खबर" into Devanagari and Latin runs. */
    fun splitScripts(text: String): List<Pair<Boolean, String>> {   // first = isDevanagari
        val runs = mutableListOf<Pair<Boolean, String>>()
        val cur = StringBuilder()
        var kind: Boolean? = null
        for (ch in text) {
            val k: Boolean? = when {
                ch in '\u0900'..'\u097F' -> true
                ch in 'a'..'z' || ch in 'A'..'Z' -> false
                else -> null
            }
            if (k != null && kind != null && k != kind) {
                runs.add(kind to cur.toString()); cur.clear()
            }
            if (k != null) kind = k
            cur.append(ch)
        }
        if (cur.isNotBlank()) runs.add((kind ?: false) to cur.toString())
        return runs.filter { (_, t) -> t.any { it.isLetterOrDigit() } }
    }
}
