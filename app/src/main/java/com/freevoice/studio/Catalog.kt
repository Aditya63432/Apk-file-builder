package com.freevoice.studio

enum class Engine { KOKORO, PIPER, RASA, SYSTEM }

/** A downloadable, free voice pack. Everything runs offline once downloaded. */
data class Pack(
    val id: String,
    val title: String,
    val description: String,
    val sizeMb: Int,
    val urls: List<String>,
    val isArchive: Boolean,   // true = .tar.bz2 that contains [dirName]
    val dirName: String,
    val checkFile: String,    // file inside dirName that proves the pack is installed
)

data class Voice(
    val id: String,
    val name: String,
    val engine: Engine,
    val packId: String,
    val sid: Int,
    val gender: Char,          // 'm', 'f' or '?'
    val langs: List<String>,   // "mr", "hi", "en"
    val accent: String,        // "in", "us", "gb"
    val systemName: String? = null,
) {
    val label: String
        get() {
            val g = when (gender) { 'm' -> "Male"; 'f' -> "Female"; else -> "" }
            val l = langs.joinToString("/") { LANG_NAMES[it] ?: it }
            return "$name · $g · $l"
        }
}

val LANG_NAMES = mapOf("mr" to "Marathi", "hi" to "Hindi", "en" to "English")

object Catalog {
    private const val GH = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/"
    private const val HF = "https://huggingface.co/MatiasLin/sherpa-onnx-vits-rasa-13/resolve/main/"

    val packs = listOf(
        Pack(
            "kokoro", "Kokoro multi-voice (recommended)",
            "4 Indian voices for Hindi, Marathi and Indian English, plus 24 American and British English voices.",
            132, listOf(GH + "kokoro-int8-multi-lang-v1_0.tar.bz2"), true,
            "kokoro-int8-multi-lang-v1_0", "model.int8.onnx"
        ),
        Pack(
            "rasa", "Marathi Pro with emotions (beta)",
            "AI4Bharat RASA model: Marathi male and female with happy, sad, angry, news, story, fear and more styles. CC-BY-4.0.",
            150, listOf(HF + "model.onnx", HF + "tokens.txt"), false,
            "rasa13", "model.onnx"
        ),
        Pack(
            "piper_priyamvada", "Priyamvada – Hindi female (Piper)",
            "Clear Hindi female voice. Also reads Marathi.", 67,
            listOf(GH + "vits-piper-hi_IN-priyamvada-medium.tar.bz2"), true,
            "vits-piper-hi_IN-priyamvada-medium", "hi_IN-priyamvada-medium.onnx"
        ),
        Pack(
            "piper_pratham", "Pratham – Hindi male (Piper)",
            "Hindi male voice. Also reads Marathi.", 67,
            listOf(GH + "vits-piper-hi_IN-pratham-medium.tar.bz2"), true,
            "vits-piper-hi_IN-pratham-medium", "hi_IN-pratham-medium.onnx"
        ),
        Pack(
            "piper_rohan", "Rohan – Hindi male (Piper)",
            "Second Hindi male voice. Also reads Marathi.", 67,
            listOf(GH + "vits-piper-hi_IN-rohan-medium.tar.bz2"), true,
            "vits-piper-hi_IN-rohan-medium", "hi_IN-rohan-medium.onnx"
        ),
    )

    fun pack(id: String) = packs.first { it.id == id }

    /** Built-in voices; phone (system) voices are added at runtime. */
    val voices: List<Voice> = buildList {
        add(Voice("kokoro_hf_alpha", "Ananya", Engine.KOKORO, "kokoro", 31, 'f', listOf("hi", "mr", "en"), "in"))
        add(Voice("kokoro_hm_omega", "Arjun", Engine.KOKORO, "kokoro", 33, 'm', listOf("hi", "mr", "en"), "in"))
        add(Voice("kokoro_hf_beta", "Kavya", Engine.KOKORO, "kokoro", 32, 'f', listOf("hi", "mr", "en"), "in"))
        add(Voice("kokoro_hm_psi", "Vikram", Engine.KOKORO, "kokoro", 34, 'm', listOf("hi", "mr", "en"), "in"))
        add(Voice("rasa_mr_f", "Sayali", Engine.RASA, "rasa", 12, 'f', listOf("mr"), "in"))
        add(Voice("rasa_mr_m", "Omkar", Engine.RASA, "rasa", 13, 'm', listOf("mr"), "in"))
        add(Voice("piper_priyamvada", "Priyamvada", Engine.PIPER, "piper_priyamvada", 0, 'f', listOf("hi", "mr"), "in"))
        add(Voice("piper_pratham", "Pratham", Engine.PIPER, "piper_pratham", 0, 'm', listOf("hi", "mr"), "in"))
        add(Voice("piper_rohan", "Rohan", Engine.PIPER, "piper_rohan", 0, 'm', listOf("hi", "mr"), "in"))
        // Kokoro English voices. Best-sounding ones first.
        val en = listOf(
            3 to "Heart", 16 to "Michael", 21 to "Emma", 26 to "George",
            0 to "Alloy", 1 to "Aoede", 2 to "Bella", 4 to "Jessica", 5 to "Kore", 6 to "Nicole",
            7 to "Nova", 8 to "River", 9 to "Sarah", 10 to "Sky",
            11 to "Adam", 12 to "Echo", 13 to "Eric", 14 to "Fenrir", 15 to "Liam", 17 to "Onyx", 18 to "Puck",
            20 to "Alice", 22 to "Isabella", 23 to "Lily", 24 to "Daniel", 25 to "Fable", 27 to "Lewis",
        )
        for ((sid, n) in en) {
            val g = if (sid <= 10 || sid in 20..23) 'f' else 'm'
            val acc = if (sid < 20) "us" else "gb"
            add(Voice("kokoro_${n.lowercase()}", n, Engine.KOKORO, "kokoro", sid, g, listOf("en"), acc))
        }
    }

    /** Emotion IDs of the RASA model (AI4Bharat vits_rasa_13). */
    val rasaStyles = mapOf(
        "assistant" to 0, "angry" to 1, "book" to 3, "conversation" to 4, "digital" to 5,
        "disgust" to 6, "fear" to 7, "happy" to 8, "news" to 10, "sad" to 12, "surprise" to 14, "wiki" to 16,
    )

    /** Other engines have no emotion input, so styles are approximated with pace. */
    val styleSpeed = mapOf(
        "happy" to 1.06f, "angry" to 1.10f, "sad" to 0.88f, "fear" to 1.08f,
        "surprise" to 1.05f, "news" to 1.02f, "book" to 0.95f,
    )
}
