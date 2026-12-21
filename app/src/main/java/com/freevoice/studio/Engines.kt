package com.freevoice.studio

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/** Speech output from any engine. */
class Audio(val samples: FloatArray, val sampleRate: Int)

/** Offline neural voices (Kokoro, Piper, RASA) through sherpa-onnx. Keeps at most 2 models in memory. */
class SherpaEngines(private val models: Models) {
    private val cache = LinkedHashMap<String, OfflineTts>(4, 0.75f, true)

    @Synchronized
    fun synth(voice: Voice, lang: String, text: String, speed: Float, style: String?): Audio {
        val tts = engineFor(voice, lang)
        val extra = if (voice.engine == Engine.RASA) {
            mapOf("emotion_id" to (Catalog.rasaStyles[style ?: "book"] ?: 3).toString())
        } else null
        val cfg = GenerationConfig(sid = voice.sid, speed = speed, extra = extra)
        val clean = if (voice.engine == Engine.RASA) text.trim().trimEnd('.', '!', '?', '।') else text
        val a = tts.generateWithConfig(clean, cfg)
        return Audio(a.samples, a.sampleRate)
    }

    private fun engineFor(voice: Voice, lang: String): OfflineTts {
        val kLang = when {
            voice.engine != Engine.KOKORO -> ""
            lang == "en" && voice.accent == "gb" -> "en-gb"
            lang == "en" -> "en-us"
            else -> lang   // "hi" or "mr" (espeak-ng phonemizer)
        }
        val key = "${voice.packId}|$kLang"
        cache[key]?.let { return it }
        while (cache.size >= 2) {
            val oldest = cache.keys.first()
            cache.remove(oldest)?.free()
        }
        val dir = models.dir(Catalog.pack(voice.packId)).absolutePath
        val modelConfig = when (voice.engine) {
            Engine.KOKORO -> OfflineTtsModelConfig(
                kokoro = OfflineTtsKokoroModelConfig(
                    model = "$dir/model.int8.onnx",
                    voices = "$dir/voices.bin",
                    tokens = "$dir/tokens.txt",
                    dataDir = "$dir/espeak-ng-data",
                    lexicon = when (kLang) {
                        "en-us" -> "$dir/lexicon-us-en.txt"
                        "en-gb" -> "$dir/lexicon-gb-en.txt"
                        else -> ""
                    },
                    lang = kLang,
                ),
                numThreads = 4,
            )
            Engine.PIPER -> {
                val name = Catalog.pack(voice.packId).checkFile
                OfflineTtsModelConfig(
                    vits = OfflineTtsVitsModelConfig(
                        model = "$dir/$name",
                        tokens = "$dir/tokens.txt",
                        dataDir = "$dir/espeak-ng-data",
                    ),
                    numThreads = 2,
                )
            }
            Engine.RASA -> OfflineTtsModelConfig(
                vits = OfflineTtsVitsModelConfig(model = "$dir/model.onnx", tokens = "$dir/tokens.txt"),
                numThreads = 2,
            )
            Engine.SYSTEM -> throw IllegalArgumentException("not a sherpa voice")
        }
        val tts = OfflineTts(assetManager = null, config = OfflineTtsConfig(model = modelConfig))
        cache[key] = tts
        return tts
    }

    @Synchronized
    fun releaseAll() {
        cache.values.forEach { it.free() }
        cache.clear()
    }
}

/** The phone's own voices (Google / Samsung TTS). Free, already installed, extra variety. */
class SystemEngine(private val context: Context) {
    private var tts: TextToSpeech? = null
    private val latches = ConcurrentHashMap<String, CountDownLatch>()

    suspend fun init(): Boolean {
        if (tts != null) return true
        return suspendCancellableCoroutine { cont ->
            var engine: TextToSpeech? = null
            engine = TextToSpeech(context) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    engine?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(id: String) {}
                        override fun onDone(id: String) { latches.remove(id)?.countDown() }
                        @Deprecated("Deprecated in Java")
                        override fun onError(id: String) { latches.remove(id)?.countDown() }
                        override fun onError(id: String, errorCode: Int) { latches.remove(id)?.countDown() }
                    })
                    tts = engine
                }
                if (cont.isActive) cont.resume(status == TextToSpeech.SUCCESS)
            }
        }
    }

    fun voices(): List<Voice> {
        val t = tts ?: return emptyList()
        val list = try { t.voices?.toList() ?: emptyList() } catch (e: Exception) { emptyList() }
        return list.filter { v ->
            val lang = v.locale.language
            (lang == "hi" || lang == "mr" || (lang == "en" && v.locale.country in setOf("IN", "US", "GB"))) &&
                !v.isNetworkConnectionRequired
        }.sortedBy { it.name }.mapIndexed { i, v ->
            val lang = v.locale.language
            val accent = when (v.locale.country) { "US" -> "us"; "GB" -> "gb"; else -> "in" }
            val lname = LANG_NAMES[lang] ?: lang
            Voice("sys_${v.name}", "Phone $lname ${i + 1}", Engine.SYSTEM, "", 0, '?', listOf(lang), accent, v.name)
        }
    }

    /** Must be called off the main thread. */
    fun synth(voice: Voice, text: String, speed: Float, tmpDir: File): Audio {
        val t = tts ?: throw IllegalStateException("Phone voices are not available")
        val v = t.voices?.firstOrNull { it.name == voice.systemName }
        if (v != null) t.setVoice(v) else t.setLanguage(Locale(voice.langs[0], "IN"))
        t.setSpeechRate(speed)
        val id = "u" + System.nanoTime()
        val out = File(tmpDir, "$id.wav")
        val latch = CountDownLatch(1)
        latches[id] = latch
        val r = t.synthesizeToFile(text, Bundle(), out, id)
        if (r != TextToSpeech.SUCCESS) { latches.remove(id); throw IllegalStateException("Phone voice failed") }
        latch.await(120, TimeUnit.SECONDS)
        if (!out.exists()) throw IllegalStateException("Phone voice produced no audio")
        val (samples, rate) = Wav.read(out)
        out.delete()
        return Audio(samples, rate)
    }

    fun shutdown() { tts?.shutdown(); tts = null }
}
