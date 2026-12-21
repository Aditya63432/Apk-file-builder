package com.freevoice.studio

import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Download / delete the free voice packs. */
class PacksActivity : AppCompatActivity() {
    private lateinit var models: Models
    private lateinit var list: LinearLayout
    private var downloading = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        models = Models(this)
        val pad = dp(16)
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad) }
        setContentView(ScrollView(this).apply { addView(list) })
        build()
    }

    private fun build() {
        list.removeAllViews()
        list.addView(TextView(this).apply {
            text = "Free voice packs"
            textSize = 22f
        })
        list.addView(TextView(this).apply {
            text = "Download once on Wi-Fi. After that every voice works offline, free, with no limits."
            alpha = 0.75f
            setPadding(0, dp(4), 0, dp(12))
        })
        for (pack in Catalog.packs) list.addView(card(pack))
        list.addView(TextView(this).apply {
            text = "Voices: Kokoro (Apache-2.0), Piper Hindi voices, AI4Bharat RASA (CC-BY-4.0). " +
                "Engine: sherpa-onnx (Apache-2.0). Do not use any voice to impersonate a real person."
            alpha = 0.6f
            textSize = 12f
            setPadding(0, dp(12), 0, 0)
        })
    }

    private fun card(pack: Pack): View {
        val installed = models.isInstalled(pack)
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        inner.addView(TextView(this).apply { text = pack.title; textSize = 17f })
        inner.addView(TextView(this).apply {
            text = pack.description + "\n${pack.sizeMb} MB" + if (installed) " · Installed ✓" else ""
            alpha = 0.75f
            setPadding(0, dp(4), 0, dp(8))
        })
        val status = TextView(this).apply { textSize = 12f; visibility = View.GONE }
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; visibility = View.GONE
        }
        val button = MaterialButton(this).apply { text = if (installed) "Delete" else "Download" }
        button.setOnClickListener {
            if (downloading) return@setOnClickListener
            if (installed) {
                AlertDialog.Builder(this)
                    .setMessage("Delete ${pack.title}? You can download it again later.")
                    .setPositiveButton("Delete") { _, _ -> models.delete(pack); build() }
                    .setNegativeButton("Cancel", null)
                    .show()
            } else {
                downloading = true
                button.isEnabled = false
                bar.visibility = View.VISIBLE
                status.visibility = View.VISIBLE
                lifecycleScope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            models.install(pack) { p, msg -> runOnUiThread { bar.progress = p; status.text = msg } }
                        }
                    } catch (e: Throwable) {
                        models.delete(pack)
                        status.text = "Failed: ${e.message}. Check your internet and try again."
                    } finally {
                        downloading = false
                        if (models.isInstalled(pack)) { build() } else { button.isEnabled = true }
                    }
                }
            }
        }
        inner.addView(bar)
        inner.addView(status)
        inner.addView(button)
        return MaterialCardView(this).apply {
            addView(inner)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
