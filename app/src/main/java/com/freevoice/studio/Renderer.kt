package com.freevoice.studio

import java.io.File

/**
 * Turns a script + prompt into one audio track.
 *
 * Script syntax:
 *   [hindi male news]   switch voice for the lines that follow
 *   [pause 1.5]         silence in seconds
 *   plain text          spoken by the current voice; English words inside
 *                       Hindi/Marathi lines are read by a matching English voice
 */
class Renderer(
    private val models: Models,
    private val sherpa: SherpaEngines,
    private val system: SystemEngine,
    private val tmpDir: File,
) {
    companion object {
        const val OUT_RATE = 24000
        private val TAG = Regex("^\\[(.+?)]\\s*(.*)$")
        private val PAUSE = Regex("^pause\\s*([0-9.]+)?\\s*s?$")
        private val SENTENCE_END = Regex("(?<=[.!?।॥])\\s+")
    }

    var systemVoices: List<Voice> = emptyList()

    /** Voices whose pack is downloaded, plus phone voices. */
    fun availableVoices(): List<Voice> =
        Catalog.voices.filter { models.isInstalled(it.packId) } + systemVoices

    fun allVoices(): List<Voice> = Catalog.voices + systemVoices

    class Line(val voice: Voice, val lang: String, val text: String)

    fun pickVoice(req: VoiceRequest, lang: String): Voice {
        val avail = availableVoices()
        req.voiceId?.let { id ->
            val v = avail.firstOrNull { it.id == id }
            if (v != null && lang in v.langs) return v
            if (v != null) return pickVoice(req.copy(voiceId = null, gender = v.gender, accent = v.accent), lang)
        }
        var c = avail.filter { lang in it.langs }
        if (c.isEmpty()) throw IllegalStateException(
            "No ${LANG_NAMES[lang]} voice installed. Open Voice packs and download one (Kokoro covers all three languages)."
        )
        // Emotions are real only in the RASA Marathi model, so prefer it when a style is requested
        if (lang == "mr" && req.style != null) {
            c.filter { it.engine == Engine.RASA }.takeIf { it.isNotEmpty() }?.let { c = it + (c - it.toSet()) }
        }
        req.gender?.let { g -> c.filter { it.gender == g }.takeIf { it.isNotEmpty() }?.let { c = it } }
        if (lang == "en") {
            val acc = req.accent ?: "in"
            c.filter { it.accent == acc }.takeIf { it.isNotEmpty() }?.let { c = it }
        }
        // Neural voices before phone voices
        return c.sortedBy { if (it.engine == Engine.SYSTEM) 1 else 0 }.first()
    }

    fun render(
        script: String,
        prompt: String,
        manualVoiceId: String?,
        userSpeed: Float,
        onProgress: (Int, String) -> Unit,
    ): FloatArray {
        val voices = allVoices()
        val start = Prompt.parse(prompt, voices).let { if (manualVoiceId != null) it.copy(voiceId = manualVoiceId) else it }

        // 1) plan: work out every piece and its voice first, so progress is accurate
        data class Piece(val voice: Voice?, val lang: String, val text: String, val speed: Float, val style: String?, val pause: Float)
        val plan = mutableListOf<Piece>()
        var req = start
        for (raw in script.lines()) {
            var line = raw.trim()
            if (line.isEmpty()) { plan.add(Piece(null, "", "", 1f, null, 0.35f)); continue }
            TAG.find(line)?.let { m ->
                val tag = m.groupValues[1].trim().lowercase()
                line = m.groupValues[2].trim()
                val p = PAUSE.find(tag)
                if (p != null) {
                    plan.add(Piece(null, "", "", 1f, null, p.groupValues[1].toFloatOrNull() ?: 1f))
                } else {
                    // each tag describes a fresh voice; keep only the overall speed
                    req = Prompt.parse(tag, voices, VoiceRequest(speed = start.speed))
                }
            }
            if (line.isEmpty()) continue
            val speed = userSpeed * (req.speed ?: 1f)
            val mainLang = req.lang ?: if (line.any { it in '\u0900'..'\u097F' }) Prompt.detectDevanagari(line) else "en"
            val mainVoice = pickVoice(req, mainLang)
            val isRasaStyle = mainVoice.engine == Engine.RASA
            val styleSpeed = if (isRasaStyle) 1f else req.style?.let { Catalog.styleSpeed[it] } ?: 1f
            for ((isDev, run) in Prompt.splitScripts(line)) {
                val lang = if (isDev) (if (mainLang == "en") Prompt.detectDevanagari(line) else mainLang) else "en"
                val v = when {
                    lang == mainLang -> mainVoice
                    lang in mainVoice.langs -> mainVoice                 // same person, other language
                    else -> pickVoice(req.copy(voiceId = null, gender = mainVoice.gender.takeIf { it != '?' }, accent = if (lang == "en") req.accent ?: "in" else null), lang)
                }
                for (chunk in chunk(run.trim())) plan.add(Piece(v, lang, chunk, speed * styleSpeed, req.style, 0.06f))
            }
        }

        // 2) synthesize
        val parts = mutableListOf<FloatArray>()
        val total = plan.count { it.voice != null }.coerceAtLeast(1)
        var done = 0
        for (p in plan) {
            if (p.voice == null) { parts.add(FloatArray((OUT_RATE * p.pause).toInt())); continue }
            onProgress(done * 100 / total, "${p.voice.name} (${LANG_NAMES[p.lang]}): ${p.text.take(40)}")
            val a = if (p.voice.engine == Engine.SYSTEM) system.synth(p.voice, p.text, p.speed, tmpDir)
                    else sherpa.synth(p.voice, p.lang, p.text, p.speed, p.style)
            parts.add(Wav.resample(a.samples, a.sampleRate, OUT_RATE))
            parts.add(FloatArray((OUT_RATE * p.pause).toInt()))
            done++
        }
        onProgress(100, "Done")
        val out = FloatArray(parts.sumOf { it.size })
        var pos = 0
        for (part in parts) { part.copyInto(out, pos); pos += part.size }
        if (out.isNotEmpty()) Wav.normalize(out)
        return out
    }

    /** Keep pieces short so phones stay fast and memory stays low. */
    private fun chunk(text: String, max: Int = 280): List<String> {
        if (text.length <= max) return listOf(text).filter { it.isNotBlank() }
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        for (s in text.split(SENTENCE_END)) {
            if (cur.length + s.length > max && cur.isNotEmpty()) { out.add(cur.toString()); cur.clear() }
            if (s.length > max) {
                // very long sentence: split on commas/spaces
                var rest = s
                while (rest.length > max) {
                    var cut = rest.lastIndexOfAny(charArrayOf(',', ';', ' '), max)
                    if (cut < max / 2) cut = max
                    out.add(rest.substring(0, cut)); rest = rest.substring(cut).trim()
                }
                cur.append(rest)
            } else {
                if (cur.isNotEmpty()) cur.append(' ')
                cur.append(s)
            }
        }
        if (cur.isNotBlank()) out.add(cur.toString())
        return out
    }
}
