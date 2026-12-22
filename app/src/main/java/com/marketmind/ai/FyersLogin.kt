package com.marketmind.ai

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class FyersCreds(val appId: String, val redirect: String, val secret: String)

/** Keeps the FYERS app details on this phone. The App Secret is encrypted with a key that never leaves the Android Keystore. */
object FyersVault {
    private const val ALIAS = "marketmind_fyers"
    private const val CIPHER = "AES/GCM/NoPadding"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("fyers_login", Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    fun save(ctx: Context, c: FyersCreds) {
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val data = cipher.doFinal(c.secret.toByteArray())
        prefs(ctx).edit()
            .putString("appId", c.appId)
            .putString("redirect", c.redirect)
            .putString("iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .putString("secret", Base64.encodeToString(data, Base64.NO_WRAP))
            .apply()
    }

    /** Returns null when nothing is saved, or when it can no longer be decrypted (for example after moving to a new phone). */
    fun load(ctx: Context): FyersCreds? = try {
        val p = prefs(ctx)
        val appId = p.getString("appId", null)
        val redirect = p.getString("redirect", null)
        val iv = p.getString("iv", null)
        val data = p.getString("secret", null)
        if (appId == null || redirect == null || iv == null || data == null) null else {
            val cipher = Cipher.getInstance(CIPHER)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
            FyersCreds(appId, redirect, String(cipher.doFinal(Base64.decode(data, Base64.NO_WRAP))))
        }
    } catch (e: Exception) {
        null
    }

    fun clear(ctx: Context) = prefs(ctx).edit().clear().apply()
}

/**
 * Shows the real FYERS login page and picks up the auth_code when FYERS redirects back, so nothing has to be copied.
 * The user types the mobile number, OTP and PIN on FYERS' own page; this app never reads or stores them.
 */
class FyersLoginActivity : ComponentActivity() {
    private val loginState = UUID.randomUUID().toString()
    private var web: WebView? = null
    private var done = false
    private var host by mutableStateOf("")

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val appId = intent.getStringExtra(EXTRA_APP_ID).orEmpty()
        val redirectText = intent.getStringExtra(EXTRA_REDIRECT).orEmpty()
        val redirect = Uri.parse(redirectText)
        if (appId.isBlank() || redirect.host.isNullOrBlank()) {
            fail("Check the App ID and Redirect URL.")
            return
        }

        setContent {
            MarketMindTheme {
                Surface(Modifier.fillMaxSize(), color = BgDark) {
                    BackHandler { web?.takeIf { it.canGoBack() }?.goBack() ?: finish() }
                    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("FYERS login", fontWeight = FontWeight.Bold)
                                Text(host, fontSize = 11.sp, color = TextDim)
                            }
                            TextButton(onClick = { finish() }) { Text("Cancel") }
                        }
                        AndroidView(
                            modifier = Modifier.fillMaxWidth().weight(1f),
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                                    settings.javaScriptEnabled = true
                                    settings.domStorageEnabled = true
                                    settings.allowFileAccess = false
                                    settings.allowContentAccess = false
                                    webViewClient = object : WebViewClient() {
                                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                            if (!request.isForMainFrame) return false
                                            return capture(request.url, redirect) || request.url.scheme != "https"
                                        }

                                        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                                            val uri = Uri.parse(url)
                                            if (capture(uri, redirect)) view.stopLoading() else host = uri.host.orEmpty()
                                        }
                                    }
                                    web = this
                                    loadUrl(Fyers.loginUrl(appId, redirectText, loginState))
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    /** True when [uri] is the redirect address. An auth code works only once, so only the first hit is used. */
    private fun capture(uri: Uri, redirect: Uri): Boolean {
        val same = uri.scheme.equals(redirect.scheme, true) && uri.host.equals(redirect.host, true) &&
            uri.port == redirect.port && uri.path.orEmpty().trimEnd('/') == redirect.path.orEmpty().trimEnd('/')
        if (!same) return false
        if (done) return true
        val code = uri.getQueryParameter("auth_code")
        when {
            code.isNullOrBlank() -> fail(uri.getQueryParameter("message") ?: "FYERS did not send an auth code.")
            uri.getQueryParameter("state") != loginState -> fail("The login reply did not match this request. Try again.")
            else -> {
                done = true
                setResult(Activity.RESULT_OK, Intent().putExtra(EXTRA_CODE, code))
                finish()
            }
        }
        return true
    }

    private fun fail(message: String) {
        done = true
        setResult(Activity.RESULT_CANCELED, Intent().putExtra(EXTRA_ERROR, message))
        finish()
    }

    override fun onDestroy() {
        web?.destroy()
        web = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_CODE = "code"
        const val EXTRA_ERROR = "error"
        private const val EXTRA_APP_ID = "appId"
        private const val EXTRA_REDIRECT = "redirect"

        fun intent(ctx: Context, appId: String, redirect: String): Intent =
            Intent(ctx, FyersLoginActivity::class.java).putExtra(EXTRA_APP_ID, appId).putExtra(EXTRA_REDIRECT, redirect)
    }
}
