// AGPL-3.0. Added by @msiav, 2026-12-28.
package com.macedonga.visor

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.speech.*
import android.view.WindowManager
import android.widget.*
import java.net.HttpURLConnection
import java.net.URL

class ApertureActivity : Activity() {
    private lateinit var column: LinearLayout
    private lateinit var grants: TextView
    private var recognizer: SpeechRecognizer? = null
    private val prefs by lazy { getSharedPreferences("aperture", MODE_PRIVATE) }
    private val permissions = listOf("BLUETOOTH_SCAN", "BLUETOOTH_CONNECT", "RECORD_AUDIO",
        "CAMERA", "ACCESS_FINE_LOCATION", "ACCESS_BACKGROUND_LOCATION", "READ_CONTACTS",
        "READ_SMS", "READ_CALENDAR", "READ_CALL_LOG")
    private fun allowed(key: String) =
        checkSelfPermission("android.permission." + key) == PackageManager.PERMISSION_GRANTED
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun label(value: String, size: Float = 16f) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(Color.parseColor(if (size > 16) "#92E8CE" else "#E3EBEF"))
        setPadding(0, dp(if (size > 16) 22 else 8), 0, dp(8))
        column.addView(this)
    }
    private fun action(title: String, run: () -> Unit) = Button(this).apply {
        text = title
        isAllCaps = false
        setOnClickListener { run() }
        column.addView(this)
    }
    private fun field(hintText: String) = EditText(this).apply {
        hint = hintText
        setTextColor(Color.WHITE)
        setHintTextColor(Color.LTGRAY)
        backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#92E8CE"))
        isSaveEnabled = false
        column.addView(this)
    }
    private fun go(destination: String) {
        startActivity(Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(MainActivity.EXTRA_OPEN, destination))
        finish()
    }
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(40), dp(22), dp(56))
        }
        setContentView(ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#101C25"))
            addView(column)
        })
        label("Aperture", 32f)
        label("Visor  /  @msiav     •     Android preview")
        action("Open gallery") { go(MainActivity.OPEN_GALLERY) }
        action("Link a computer") { go(MainActivity.OPEN_COMPUTERS) }
        label("Permission check", 22f)
        label("Selected phone permissions. A grant shows access, not whether data was sent. Meta handles setup. Assistant requests depend on your provider.")
        grants = label("")
        action("Review in Android settings") {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + packageName)))
        }
        label("Private model server", 22f)
        label("Enter your own Tailscale HTTPS hostname. Check sends a GET to /v1/models without a key, note or prompt. Configure your provider separately in Visor.")
        val host = field("machine.tailnet.ts.net")
        host.setSingleLine()
        val result = label("")
        action("Check model service") {
            val name = host.text.toString().trim().lowercase()
            if (!Regex("[a-z0-9-]+[.][a-z0-9-]+[.]ts[.]net").matches(name)) {
                result.text = "Enter just the machine.tailnet.ts.net hostname."
                return@action
            }
            result.text = "Checking…"
            Thread {
                val status = try {
                    val c = URL("https://" + name + "/v1/models").openConnection() as HttpURLConnection
                    try {
                        c.connectTimeout = 5000
                        c.readTimeout = 5000
                        c.instanceFollowRedirects = false
                        when (val code = c.responseCode) {
                            200 -> "HTTP 200. Verify the model list in your provider settings."
                            401, 403 -> "Server reached. Access restricted."
                            else -> "HTTP " + code + ". Check the server route."
                        }
                    } finally { c.disconnect() }
                } catch (_: Exception) { "Check your VPN, HTTPS certificate and server." }
                runOnUiThread { if (!isDestroyed) result.text = name + "\n" + status }
            }.start()
        }
        label("Local memory", 22f)
        label("One saved note in app storage, separate from the assistant diary. Unsaved edits are lost on closing or rotating.")
        val note = field("What would you like to remember?")
        note.setText(prefs.getString("note", ""))
        val saved = label("")
        action("Save on this phone") {
            prefs.edit().putString("note", note.text.toString()).apply()
            saved.text = "Saved locally"
        }
        action("Forget note") {
            prefs.edit().remove("note").apply()
            note.setText("")
            saved.text = "Note removed"
        }
        label("Voice shortcuts", 22f)
        label("Choose two distinct phrases. Tap Listen and speak into the phone. Requires an on-device recogniser and microphone permission.")
        val gallery = field("Gallery phrase")
        val computer = field("Computers phrase")
        gallery.setText(prefs.getString("gallery", "show photos"))
        computer.setText(prefs.getString("computer", "link computer"))
        val message = label("")
        action("Save phrases") {
            val a = gallery.text.toString().trim().lowercase()
            val b = computer.text.toString().trim().lowercase()
            if (a.isBlank() || b.isBlank() || a == b) message.text = "Use two different non-empty phrases."
            else {
                prefs.edit().putString("gallery", a).putString("computer", b).apply()
                message.text = "Phrases saved"
            }
        }
        action("Listen once") { listen(message) }
        label("Support this fork", 22f)
        label("Optional tips go to @msiav. Original Visor by macedonga and contributors.")
        action("Open Wise in browser") {
            try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://wise.com/pay/me/sama896"))) }
            catch (_: android.content.ActivityNotFoundException) {
                Toast.makeText(this, "No browser available", Toast.LENGTH_SHORT).show()
            }
        }
        action("Back to Visor") { finish() }
    }
    override fun onResume() {
        super.onResume()
        grants.text = permissions.joinToString("\n") {
            (if (allowed(it)) "Granted   " else "Off   ") + it.lowercase().replace('_', ' ')
        }
    }
    private fun listen(status: TextView) {
        if (!allowed("RECORD_AUDIO") || !SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) {
            status.text = "Check microphone access and on-device speech availability."
            return
        }
        recognizer?.destroy()
        val engine = SpeechRecognizer.createOnDeviceSpeechRecognizer(this)
        recognizer = engine
        engine.setRecognitionListener(object : RecognitionListener {
            override fun onResults(results: Bundle?) {
                val phrase = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()?.trim()?.lowercase() ?: ""
                when (phrase) {
                    prefs.getString("gallery", "show photos") -> go(MainActivity.OPEN_GALLERY)
                    prefs.getString("computer", "link computer") -> go(MainActivity.OPEN_COMPUTERS)
                    else -> status.text = "No saved phrase matched"
                }
            }
            override fun onError(error: Int) { status.text = "Speech unavailable. Code " + error }
            override fun onReadyForSpeech(params: Bundle?) { status.text = "Listening…" }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { status.text = "Checking phrase…" }
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        engine.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM))
    }
    override fun onStop() {
        recognizer?.destroy()
        recognizer = null
        super.onStop()
    }
}
