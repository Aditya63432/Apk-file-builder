package com.freevoice.studio

import android.content.ContentValues
import android.content.Intent
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {
    private lateinit var models: Models
    private lateinit var sherpa: SherpaEngines
    private lateinit var system: SystemEngine
    private lateinit var renderer: Renderer

    private lateinit var editPrompt: EditText
    private lateinit var editScript: EditText
    private lateinit var spinnerVoice: Spinner
    private lateinit var seekSpeed: SeekBar
    private lateinit var txtSpeed: TextView
    private lateinit var txtStatus: TextView
    private lateinit var txtInstalled: TextView
    private lateinit var progress: ProgressBar
    private lateinit var btnGenerate: Button
    private lateinit var btnPlay: Button
    private lateinit var btnSave: Button
    private lateinit var btnShare: Button

    private var spinnerVoices: List<Voice?> = emptyList()
    private var player: MediaPlayer? = null
    private var lastFile: File? = null
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        models = Models(this)
        sherpa = SherpaEngines(models)
        system = SystemEngine(this)
        renderer = Renderer(models, sherpa, system, cacheDir)

        editPrompt = findViewById(R.id.editPrompt)
        editScript = findViewById(R.id.editScript)
        spinnerVoice = findViewById(R.id.spinnerVoice)
        seekSpeed = findViewById(R.id.seekSpeed)
        txtSpeed = findViewById(R.id.txtSpeed)
        txtStatus = findViewById(R.id.txtStatus)
        txtInstalled = findViewById(R.id.txtInstalled)
        progress = findViewById(R.id.progress)
        btnGenerate = findViewById(R.id.btnGenerate)
        btnPlay = findViewById(R.id.btnPlay)
        btnSave = findViewById(R.id.btnSave)
        btnShare = findViewById(R.id.btnShare)

        if (savedInstanceState == null && editScript.text.isNullOrEmpty()) {
            editPrompt.setText("marathi female story")
            editScript.setText(
                "नमस्कार मित्रांनो, आज आपण एका सुंदर गावाची गोष्ट ऐकणार आहोत.\n" +
                "[hindi male news]\nनमस्ते दोस्तों, आज की सबसे बड़ी खबर technology से जुड़ी है।\n" +
                "[pause 0.5]\n[english female american happy]\nWelcome back, friends! Let's begin."
            )
        }

        seekSpeed.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                txtSpeed.text = String.format(Locale.US, "Speed %.2fx", speed())
            }
            override fun onStartTrackingTouch(sb: SeekBar) {}
            override fun onStopTrackingTouch(sb: SeekBar) {}
        })

        findViewById<Button>(R.id.btnPacks).setOnClickListener {
            startActivity(Intent(this, PacksActivity::class.java))
        }
        btnGenerate.setOnClickListener { generate() }
        btnPlay.setOnClickListener { togglePlay() }
        btnSave.setOnClickListener { saveToMusic() }
        btnShare.setOnClickListener { share() }

        lifecycleScope.launch {
            val ok = try { system.init() } catch (e: Exception) { false }
            if (ok) renderer.systemVoices = system.voices()
            refreshVoices()
        }
    }

    override fun onResume() {
        super.onResume()
        refreshVoices()
    }

    private fun speed() = 0.5f + seekSpeed.progress / 100f   // 0.5x .. 2.0x

    private fun refreshVoices() {
        val avail = renderer.availableVoices()
        val packs = Catalog.packs.filter { models.isInstalled(it) }
        txtInstalled.text = if (packs.isEmpty() && avail.isEmpty())
            "No voices yet. Tap Voice packs and download Kokoro (132 MB) to start."
        else "${avail.size} voices ready · ${packs.size} free packs installed" +
            if (renderer.systemVoices.isNotEmpty()) " + phone voices" else ""
        spinnerVoices = listOf<Voice?>(null) + avail
        val labels = spinnerVoices.map { it?.label ?: "Auto (follow prompt)" }
        val prev = spinnerVoice.selectedItemPosition
        spinnerVoice.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, labels)
        if (prev in labels.indices) spinnerVoice.setSelection(prev)
    }

    private fun generate() {
        if (busy) return
        val script = editScript.text?.toString().orEmpty()
        if (script.isBlank()) { toast("Type a script first"); return }
        busy = true
        stopPlayer()
        btnGenerate.isEnabled = false
        progress.visibility = View.VISIBLE
        progress.progress = 0
        val prompt = editPrompt.text?.toString().orEmpty()
        val manual = spinnerVoices.getOrNull(spinnerVoice.selectedItemPosition)?.id
        val spd = speed()
        lifecycleScope.launch {
            try {
                val t0 = System.currentTimeMillis()
                val file = withContext(Dispatchers.Default) {
                    val audio = renderer.render(script, prompt, manual, spd) { p, msg ->
                        runOnUiThread { progress.progress = p; txtStatus.text = msg }
                    }
                    val dir = File(filesDir, "exports").apply { mkdirs() }
                    dir.listFiles()?.forEach { it.delete() }
                    val name = "voiceover_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".wav"
                    File(dir, name).also { Wav.write(it, audio, Renderer.OUT_RATE) } to audio.size
                }
                lastFile = file.first
                val secs = file.second / Renderer.OUT_RATE.toFloat()
                val took = (System.currentTimeMillis() - t0) / 1000f
                txtStatus.text = String.format(Locale.US, "Ready: %.1f s of audio (made in %.0f s). Tap Play.", secs, took)
                setOutputButtons(true)
                togglePlay()
            } catch (e: Throwable) {
                txtStatus.text = "Error: ${e.message}"
            } finally {
                busy = false
                btnGenerate.isEnabled = true
                progress.visibility = View.GONE
            }
        }
    }

    private fun setOutputButtons(on: Boolean) {
        btnPlay.isEnabled = on; btnSave.isEnabled = on; btnShare.isEnabled = on
    }

    private fun togglePlay() {
        val f = lastFile ?: return
        if (player?.isPlaying == true) { stopPlayer(); return }
        stopPlayer()
        player = MediaPlayer().apply {
            setDataSource(f.absolutePath)
            setOnCompletionListener { btnPlay.text = "Play" }
            prepare()
            start()
        }
        btnPlay.text = "Stop"
    }

    private fun stopPlayer() {
        player?.run { try { stop() } catch (_: Exception) {}; release() }
        player = null
        btnPlay.text = "Play"
    }

    private fun saveToMusic() {
        val f = lastFile ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) { share(); return }
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, f.name)
            put(MediaStore.Audio.Media.MIME_TYPE, "audio/wav")
            put(MediaStore.Audio.Media.RELATIVE_PATH, "Music/FreeVoiceStudio")
        }
        val uri = contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
        if (uri == null) { toast("Could not save"); return }
        contentResolver.openOutputStream(uri)?.use { out -> f.inputStream().use { it.copyTo(out) } }
        toast("Saved to Music/FreeVoiceStudio/${f.name}")
    }

    private fun share() {
        val f = lastFile ?: return
        val uri = FileProvider.getUriForFile(this, "$packageName.files", f)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "audio/wav"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(send, "Share voiceover"))
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    override fun onDestroy() {
        stopPlayer()
        sherpa.releaseAll()
        system.shutdown()
        super.onDestroy()
    }
}
