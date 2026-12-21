 package com.akhil.ai

import android.Manifest
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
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
import android.view.View
import android.view.animation.LinearInterpolator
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
import kotlin.math.min

enum class OrbState { IDLE, LISTENING, THINKING, SPEAKING }

class JarvisOrbView(context: Context) : View(context) {
    private var angle = 0f
    private var pulse = 0f
    var state: OrbState = OrbState.IDLE
        set(value) {
            field = value
            invalidate()
        }

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val spinAnim = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 6000L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            val speed = when (state) {
                OrbState.THINKING -> 2.8f
                OrbState.LISTENING -> 2.0f
                OrbState.SPEAKING -> 1.8f
                OrbState.IDLE -> 1.0f
            }
            angle = (angle + speed) % 360f
            invalidate()
        }
    }
    private val pulseAnim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1400L
        repeatCount = ValueAnimator.INFINITE
        repeatMode = ValueAnimator.REVERSE
        addUpdateListener {
            pulse = it.animatedValue as Float
            invalidate()
        }
    }

    init {
        spinAnim.start()
        pulseAnim.start()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val baseR = min(width, height) * 0.36f

        val (primary, secondary) = when (state) {
            OrbState.IDLE -> Pair(Color.parseColor("#38BDF8"), Color.parseColor("#0EA5E9"))
            OrbState.LISTENING -> Pair(Color.parseColor("#22C55E"), Color.parseColor("#38BDF8"))
            OrbState.THINKING -> Pair(Color.parseColor("#A855F7"), Color.parseColor("#F59E0B"))
            OrbState.SPEAKING -> Pair(Color.parseColor("#06B6D4"), Color.parseColor("#60A5FA"))
        }

        val glowR = baseR * (0.9f + pulse * 0.25f)
        corePaint.shader = RadialGradient(
            cx, cy, glowR,
            intArrayOf(
                Color.argb(180, Color.red(primary), Color.green(primary), Color.blue(primary)),
                Color.argb(40, Color.red(secondary), Color.green(secondary), Color.blue(secondary)),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, glowR, corePaint)

        val innerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        canvas.drawCircle(cx, cy, baseR * (0.14f + pulse * 0.04f), innerPaint)

        canvas.save()
        canvas.rotate(angle, cx, cy)
        ringPaint.color = primary
        ringPaint.strokeWidth = 6f
        ringPaint.pathEffect = DashPathEffect(floatArrayOf(40f, 22f), 0f)
        canvas.drawCircle(cx, cy, baseR * 0.92f, ringPaint)
        canvas.restore()

        canvas.save()
        canvas.rotate(-angle * 1.4f, cx, cy)
        ringPaint.color = secondary
        ringPaint.strokeWidth = 4f
        ringPaint.pathEffect = DashPathEffect(floatArrayOf(24f, 18f), 0f)
        canvas.drawCircle(cx, cy, baseR * 0.68f, ringPaint)
        canvas.restore()

        ringPaint.pathEffect = null
        ringPaint.color = Color.argb(130, Color.red(primary), Color.green(primary), Color.blue(primary))
        ringPaint.strokeWidth = 2f
        canvas.drawCircle(cx, cy, baseR * 1.08f, ringPaint)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        spinAnim.cancel()
        pulseAnim.cancel()
    }
}

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private lateinit var chatContainer: LinearLayout
    private lateinit var chatScroll: ScrollView
    private lateinit var statusLabel: TextView
    private lateinit var orbView: JarvisOrbView
    private lateinit var commandInput: EditText
    private var tts: TextToSpeech? = null
    private var speechRecognizer: SpeechRecognizer? = null
    private var torchOn = false
    private var pendingImageBase64: String? = null

    private val prefs by lazy { getSharedPreferences("akhilx_prefs", Context.MODE_PRIVATE) }

    private val permissionsLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            setStatus("SYSTEM READY")
        }

    private val cameraPreviewLauncher =
        registerForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap: Bitmap? ->
            if (bitmap != null) {
                val out = ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.JPEG, 70, out)
                pendingImageBase64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                addBubble("Photo capture ho gayi! Iske baare mein kya poochna hai?", isUser = false)
                speak("Photo le li hai. Iske baare mein kya jaanna hai?")
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.parseColor("#050814")
        window.navigationBarColor = Color.parseColor("#050814")
        tts = TextToSpeech(this, this)
        setupUi()
        requestNeededPermissions()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun roundBg(fillHex: String, radiusDp: Int, strokeHex: String? = null, strokeDp: Int = 1): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeHex != null) setStroke(dp(strokeDp), Color.parseColor(strokeHex))
        }
    }

    private fun setupUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#050814"))
            setPadding(dp(16), dp(28), dp(16), dp(14))
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val brandCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val title = TextView(this).apply {
            text = "AKHILX"
            textSize = 22f
            letterSpacing = 0.18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#38BDF8"))
        }
        val subtitle = TextView(this).apply {
            text = "BY AKHLESH KUMAR • ONLINE"
            textSize = 10f
            letterSpacing = 0.12f
            setTextColor(Color.parseColor("#64748B"))
        }
        brandCol.addView(title)
        brandCol.addView(subtitle)

        val controlChip = TextView(this).apply {
            text = "CONTROL"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#38BDF8"))
            background = roundBg("#0F172A", 20, "#0284C7")
            setPadding(dp(12), dp(7), dp(12), dp(7))
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
        val settingsBtn = TextView(this).apply {
            text = "⚙"
            textSize = 18f
            setTextColor(Color.parseColor("#CBD5E1"))
            background = roundBg("#0F172A", 20, "#334155")
            gravity = Gravity.CENTER
            setPadding(dp(11), dp(4), dp(11), dp(5))
            setOnClickListener { showApiKeyDialog() }
        }

        topBar.addView(brandCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        topBar.addView(controlChip, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = dp(8) })
        topBar.addView(settingsBtn)

        orbView = JarvisOrbView(this).apply {
            setOnClickListener { startListening() }
        }
        statusLabel = TextView(this).apply {
            text = "TAP ORB TO SPEAK"
            textSize = 11f
            letterSpacing = 0.18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#38BDF8"))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(10))
        }

        chatContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(6), dp(4), dp(8))
        }
        chatScroll = ScrollView(this).apply {
            addView(chatContainer)
        }

        addBubble("Salam Boss! AkhilX online hai — bolo kya kaam karna hai?", isUser = false)
        if (prefs.getString("api_key", "").isNullOrBlank()) {
            addBubble("Shuru karne ke liye upar ⚙ dabake apni Gemini API key save kar do.", isUser = false)
        }

        val inputBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundBg("#0F172A", 28, "#1E293B")
            setPadding(dp(14), dp(6), dp(6), dp(6))
        }
        commandInput = EditText(this).apply {
            hint = "Ask AkhilX anything..."
            setHintTextColor(Color.parseColor("#64748B"))
            setTextColor(Color.WHITE)
            textSize = 14f
            background = null
            setPadding(dp(4), dp(8), dp(8), dp(8))
        }
        val eyeBtn = TextView(this).apply {
            text = "📷"
            textSize = 18f
            gravity = Gravity.CENTER
            background = roundBg("#1E293B", 22)
            setPadding(dp(10), dp(7), dp(10), dp(7))
            setOnClickListener { cameraPreviewLauncher.launch(null) }
        }
        val micBtn = TextView(this).apply {
            text = "🎙"
            textSize = 18f
            gravity = Gravity.CENTER
            background = roundBg("#0284C7", 22)
            setPadding(dp(11), dp(7), dp(11), dp(7))
            setOnClickListener { startListening() }
        }
        val sendBtn = TextView(this).apply {
            text = "➤"
            textSize = 17f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = roundBg("#10B981", 22)
            setPadding(dp(12), dp(7), dp(12), dp(7))
            setOnClickListener {
                val cmd = commandInput.text.toString().trim()
                if (cmd.isNotEmpty()) {
                    commandInput.text.clear()
                    runAgent(cmd)
                }
            }
        }

        inputBar.addView(commandInput, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        inputBar.addView(eyeBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = dp(6) })
        inputBar.addView(micBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = dp(6) })
        inputBar.addView(sendBtn)

        root.addView(topBar)
        root.addView(orbView, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(165)
        ).apply { topMargin = dp(8) })
        root.addView(statusLabel)
        root.addView(chatScroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ).apply { bottomMargin = dp(10) })
        root.addView(inputBar)

        setContentView(root)
    }

    private fun showApiKeyDialog() {
        val input = EditText(this).apply {
            hint = "Paste Gemini API Key"
            setText(prefs.getString("api_key", ""))
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        AlertDialog.Builder(this)
            .setTitle("AkhilX API Key")
            .setMessage("Google AI Studio se apni free key paste karo:")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                prefs.edit().putString("api_key", input.text.toString().trim()).apply()
                Toast.makeText(this, "API Key Saved!", Toast.LENGTH_SHORT).show()
                addBubble("API Key save ho gayi! Ab kuch bhi bol ya poochh.", isUser = false)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun addBubble(text: String, isUser: Boolean) {
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = if (isUser) Gravity.END else Gravity.START
        }
        val bubble = TextView(this).apply {
            this.text = text
            textSize = 14f
            setTextColor(if (isUser) Color.WHITE else Color.parseColor("#E2E8F0"))
            background = if (isUser) {
                roundBg("#0284C7", 18)
            } else {
                roundBg("#0F172A", 18, "#1E293B")
            }
            setPadding(dp(14), dp(10), dp(14), dp(10))
            maxWidth = (resources.displayMetrics.widthPixels * 0.78).toInt()
        }
        wrapper.addView(bubble)
        chatContainer.addView(wrapper, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(8) })
        chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun setStatus(text: String, state: OrbState = OrbState.IDLE) {
        statusLabel.text = text
        orbView.state = state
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
                override fun onReadyForSpeech(params: Bundle?) {
                    setStatus("LISTENING...", OrbState.LISTENING)
                }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {
                    setStatus("PROCESSING...", OrbState.THINKING)
                }
                override fun onError(error: Int) {
                    setStatus("TAP ORB TO SPEAK", OrbState.IDLE)
                }
                override fun onResults(results: Bundle?) {
                    val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull().orEmpty()
                    if (spoken.isNotBlank()) runAgent(spoken)
                    else setStatus("TAP ORB TO SPEAK", OrbState.IDLE)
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
        val key = prefs.getString("api_key", "").orEmpty().trim()
        if (key.isEmpty()) {
            addBubble("Pehle upar ⚙ dabake apni Gemini API key save karo.", isUser = false)
            speak("Pehle settings mein Gemini API key save kijiye.")
            showApiKeyDialog()
            return
        }
        addBubble(goal, isUser = true)
        setStatus("THINKING...", OrbState.THINKING)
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
                        addBubble(reply, isUser = false)
                        speak(reply)
                        setStatus("TAP ORB TO SPEAK", OrbState.IDLE)
                        return@launch
                    }
                    "ask_permission" -> {
                        setStatus("WAITING PERMISSION", OrbState.IDLE)
                        showPermissionDialog(action.message.ifBlank { "Kya main ye action karoon?" })
                        return@launch
                    }
                    "open_app" -> {
                        val ok = openApp(action.target)
                        history += "Opened ${action.target}: $ok\n"
                        if (!ok) {
                            addBubble("${action.target} app nahi mila.", isUser = false)
                            speak("${action.target} app nahi mila.")
                            setStatus("TAP ORB TO SPEAK", OrbState.IDLE)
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
                        val msg = "${action.setting} update kar diya."
                        addBubble(msg, isUser = false)
                        speak(msg)
                        setStatus("TAP ORB TO SPEAK", OrbState.IDLE)
                        return@launch
                    }
                    "answer_call" -> {
                        answerCallSpeaker()
                        val msg = "Call attend karke speaker on kar diya."
                        addBubble(msg, isUser = false)
                        speak(msg)
                        setStatus("TAP ORB TO SPEAK", OrbState.IDLE)
                        return@launch
                    }
                    else -> {
                        val msg = action.reply.ifBlank { "Kaam samajh nahi aaya." }
                        addBubble(msg, isUser = false)
                        setStatus("TAP ORB TO SPEAK", OrbState.IDLE)
                        return@launch
                    }
                }
            }
            addBubble("6 steps ho gaye — ek baar screen check kar lo.", isUser = false)
            speak("Is task mein 6 steps ho gaye, ek baar screen check kar lo.")
            setStatus("TAP ORB TO SPEAK", OrbState.IDLE)
        }
    }

    private fun showPermissionDialog(summary: String) {
        speak("Permission chahiye: $summary")
        addBubble("Permission chahiye: $summary", isUser = false)
        AlertDialog.Builder(this)
            .setTitle("AkhilX Permission")
            .setMessage(summary)
            .setPositiveButton("Approve") { _, _ ->
                addBubble("Approved — aap screen par final action confirm kar sakte ho.", isUser = false)
            }
            .setNegativeButton("Cancel") { _, _ ->
                addBubble("Action cancel kar diya.", isUser = false)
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

    private fun speak(text: String) {
        setStatus("SPEAKING...", OrbState.SPEAKING)
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "akhilx_utt")
        scope.launch {
            delay(2500)
            if (orbView.state == OrbState.SPEAKING) {
                setStatus("TAP ORB TO SPEAK", OrbState.IDLE)
            }
        }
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
