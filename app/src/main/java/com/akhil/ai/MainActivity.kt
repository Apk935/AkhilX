package com.akhil.ai

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.telecom.TelecomManager
import android.util.Base64
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.Locale

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private lateinit var logView: TextView
    private lateinit var commandInput: EditText
    private lateinit var apiKeyInput: EditText
    private var tts: TextToSpeech? = null
    private var speechRecognizer: SpeechRecognizer? = null
    private var torchOn = false
    private var pendingImageBase64: String? = null

    private val permissionsLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            log("Permissions updated.")
        }

    private val cameraPreviewLauncher =
        registerForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap: Bitmap? ->
            if (bitmap != null) {
                val out = ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.JPEG, 70, out)
                pendingImageBase64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                log("Eyes captured! Ab bolo ya likho iske baare mein kya poochna hai.")
                speak("Photo le li hai. Iske baare mein kya jaanna hai?")
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tts = TextToSpeech(this, this)
        setupUi()
        requestNeededPermissions()
    }

    private fun setupUi() {
        val prefs = getSharedPreferences("akhilx_prefs", Context.MODE_PRIVATE)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0B0F1A"))
            setPadding(40, 60, 40, 40)
        }

        val title = TextView(this).apply {
            text = "AkhilX"
            textSize = 30f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#38BDF8"))
            gravity = Gravity.CENTER
        }
        val subtitle = TextView(this).apply {
            text = "Created by Akhlesh Kumar (Akhil)"
            textSize = 13f
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
            setPadding(0, 4, 0, 28)
        }

        apiKeyInput = EditText(this).apply {
            hint = "Paste Gemini API Key here"
            setHintTextColor(Color.parseColor("#64748B"))
            setTextColor(Color.WHITE)
            setText(prefs.getString("api_key", ""))
            setBackgroundColor(Color.parseColor("#1E293B"))
            setPadding(24, 20, 24, 20)
        }

        val btnRowTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 16, 0, 16)
        }
        val saveKeyBtn = makeButton("Save Key", "#0284C7") {
            prefs.edit().putString("api_key", apiKeyInput.text.toString().trim()).apply()
            Toast.makeText(this, "API Key Saved!", Toast.LENGTH_SHORT).show()
        }
        val accessBtn = makeButton("Enable Control", "#475569") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        btnRowTop.addView(saveKeyBtn, weightParams())
        btnRowTop.addView(accessBtn, weightParams())

        logView = TextView(this).apply {
            text = "AkhilX ready hai boss! Mic dabao ya command likho.\n"
            textSize = 14f
            setTextColor(Color.parseColor("#E2E8F0"))
            setPadding(24, 24, 24, 24)
        }
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#111827"))
            addView(logView)
        }

        commandInput = EditText(this).apply {
            hint = "Command likho (e.g. YouTube kholo)..."
            setHintTextColor(Color.parseColor("#64748B"))
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#1E293B"))
            setPadding(24, 20, 24, 20)
        }

        val btnRowBottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 16, 0, 0)
        }
        val micBtn = makeButton("🎙 Speak", "#0EA5E9") { startListening() }
        val eyeBtn = makeButton("📷 Eyes", "#8B5CF6") { cameraPreviewLauncher.launch(null) }
        val sendBtn = makeButton("Send", "#10B981") {
            val cmd = commandInput.text.toString().trim()
            if (cmd.isNotEmpty()) {
                commandInput.text.clear()
                runAgent(cmd)
            }
        }
        btnRowBottom.addView(micBtn, weightParams())
        btnRowBottom.addView(eyeBtn, weightParams())
        btnRowBottom.addView(sendBtn, weightParams())

        root.addView(title)
        root.addView(subtitle)
        root.addView(apiKeyInput)
        root.addView(btnRowTop)
        root.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ).apply { setMargins(0, 12, 0, 16) })
        root.addView(commandInput)
        root.addView(btnRowBottom)

        setContentView(root)
    }

    private fun makeButton(label: String, colorHex: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor(colorHex))
            setOnClickListener { onClick() }
        }
    }

    private fun weightParams(): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            setMargins(8, 0, 8, 0)
        }
    }

    private fun requestNeededPermissions() {
        permissionsLauncher.launch(
            arrayOf(
                Manifest.permission.RECORD_AUDIO,
                Manifest.permission.CAMERA,
                Manifest.permission.ANSWER_PHONE_CALLS,
                Manifest.permission.READ_PHONE_STATE
            )
        )
    }

    private fun startListening() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            requestNeededPermissions()
            return
        }
        speechRecognizer?.destroy()
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) { log("Sun raha hoon...") }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onError(error: Int) { log("Voice error ($error). Dobara try karo.") }
                override fun onResults(results: Bundle?) {
                    val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull().orEmpty()
                    if (spoken.isNotBlank()) runAgent(spoken)
                }
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
        }
        speechRecognizer?.startListening(intent)
    }

    private fun runAgent(goal: String) {
        val key = apiKeyInput.text.toString().trim()
        if (key.isEmpty()) {
            log("Pehle apni Gemini API key upar paste karke Save Key dabao.")
            speak("Pehle Gemini API key daal dijiye.")
            return
        }
        log("\nYou: $goal")
        val brain = GeminiBrain(key)
        val imageToSend = pendingImageBase64
        pendingImageBase64 = null

        scope.launch {
            var history = ""
            for (step in 1..6) {
                val screenTree = AkhilXAccessibilityService.instance?.getScreenTree().orEmpty()
                val action = withContext(Dispatchers.IO) {
                    try {
                        brain.decide(goal, screenTree, history, if (step == 1) imageToSend else null)
                    } catch (e: Exception) {
                        AgentAction("done", reply = "Network error: ${e.message}")
                    }
                }

                when (action.action) {
                    "done" -> {
                        val reply = action.reply.ifBlank { "Ho gaya!" }
                        log("AkhilX: $reply")
                        speak(reply)
                        return@launch
                    }
                    "ask_permission" -> {
                        showPermissionDialog(action.message.ifBlank { "Kya main ye action karoon?" })
                        return@launch
                    }
                    "open_app" -> {
                        val ok = openApp(action.target)
                        history += "Opened ${action.target}: $ok\n"
                        if (!ok) {
                            speak("${action.target} app nahi mila.")
                            return@launch
                        }
                        delay(1500)
                    }
                    "tap" -> {
                        AkhilXAccessibilityService.instance?.tapAt(action.x.toFloat(), action.y.toFloat())
                        history += "Tapped (${action.x},${action.y})\n"
                        delay(1200)
                    }
                    "type_text" -> {
                        AkhilXAccessibilityService.instance?.typeText(action.text)
                        history += "Typed '${action.text}'\n"
                        delay(800)
                    }
                    "scroll" -> {
                        AkhilXAccessibilityService.instance?.scroll(action.direction)
                        history += "Scrolled ${action.direction}\n"
                        delay(1000)
                    }
                    "press_system" -> {
                        AkhilXAccessibilityService.instance?.pressSystem(action.key)
                        history += "Pressed ${action.key}\n"
                        delay(800)
                    }
                    "system_setting" -> {
                        handleSystemSetting(action.setting, action.value)
                        speak("${action.setting} update kar diya.")
                        return@launch
                    }
                    "answer_call" -> {
                        answerCallSpeaker()
                        speak("Call attend karke speaker on kar diya.")
                        return@launch
                    }
                    else -> {
                        log("AkhilX: ${action.reply.ifBlank { "Kaam samajh nahi aaya." }}")
                        return@launch
                    }
                }
            }
            speak("Is task mein 6 steps ho gaye — ek baar screen check kar lo.")
        }
    }

    private fun showPermissionDialog(summary: String) {
        speak("Permission chahiye: $summary")
        log("Permission required: $summary")
        AlertDialog.Builder(this)
            .setTitle("AkhilX Permission")
            .setMessage(summary)
            .setPositiveButton("Approve") { _, _ ->
                log("Approved by user — aap screen par final action confirm kar sakte ho.")
            }
            .setNegativeButton("Cancel") { _, _ ->
                log("Action cancelled by user.")
                speak("Theek hai, cancel kar diya.")
            }
            .show()
    }

    private fun openApp(nameOrPkg: String): Boolean {
        val pm = packageManager
        pm.getLaunchIntentForPackage(nameOrPkg)?.let {
            startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return true
        }
        val query = nameOrPkg.lowercase()
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(intent, 0)
        val match = apps.firstOrNull {
            it.loadLabel(pm).toString().lowercase().contains(query) ||
                it.activityInfo.packageName.lowercase().contains(query)
        }
        if (match != null) {
            val launch = pm.getLaunchIntentForPackage(match.activityInfo.packageName)
            if (launch != null) {
                startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return true
            }
        }
        return false
    }

    private fun handleSystemSetting(setting: String, value: String) {
        when (setting.lowercase()) {
            "flashlight" -> {
                val cm = getSystemService(Context.CAMERA_SERVICE) as CameraManager
                val camId = cm.cameraIdList.firstOrNull() ?: return
                torchOn = when (value.lowercase()) {
                    "on" -> true
                    "off" -> false
                    else -> !torchOn
                }
                cm.setTorchMode(camId, torchOn)
            }
            "volume" -> {
                val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                val dir = if (value.lowercase() == "down") AudioManager.ADJUST_LOWER else AudioManager.ADJUST_RAISE
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, AudioManager.FLAG_SHOW_UI)
            }
            "wifi" -> startActivity(Intent(Settings.Panel.ACTION_WIFI))
            "bluetooth" -> startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
        }
    }

    @SuppressLint("MissingPermission")
    private fun answerCallSpeaker() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ANSWER_PHONE_CALLS)
            == PackageManager.PERMISSION_GRANTED
        ) {
            val tm = getSystemService(Context.TELECOM_SERVICE) as TelecomManager
            tm.acceptRingingCall()
            scope.launch {
                delay(1200)
                val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                am.mode = AudioManager.MODE_IN_CALL
                @Suppress("DEPRECATION")
                am.isSpeakerphoneOn = true
            }
        } else {
            requestNeededPermissions()
        }
    }

    private fun log(msg: String) {
        logView.append("$msg\n")
    }

    private fun speak(text: String) {
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "akhilx_utt")
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale("hi", "IN")
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
        speechRecognizer?.destroy()
        tts?.stop()
        tts?.shutdown()
    }
}
