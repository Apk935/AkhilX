package com.akhil.ai

import android.Manifest
import android.animation.ValueAnimator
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
import android.os.Bundle
import android.provider.AlarmClock
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
    private var agentJob: Job? = null
    private lateinit var chatContainer: LinearLayout
    private lateinit var chatScroll: ScrollView
    private lateinit var statusLabel: TextView
    private lateinit var orbView: JarvisOrbView
    private lateinit var commandInput: EditText
    private var tts: TextToSpeech? = null
    private var speechRecognizer: SpeechRecognizer? = null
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
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                Toast.makeText(this@MainActivity, "Downloaded Apps mein AkhilX ON karein", Toast.LENGTH_LONG).show()
            }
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

        agentJob?.cancel()
        addBubble(goal, isUser = true)
        setStatus("THINKING...", OrbState.THINKING)
        val brain = GeminiBrain(key)
        val stepHistory = mutableListOf<String>()

        agentJob = scope.launch {
            val maxSteps = 12
            for (step in 1..maxSteps) {
                val service = AkhilXAccessibilityService.instance
                val screenDump = service?.dumpScreenElements()
                    ?: "ACCESSIBILITY_OFF (Sirf open_app, set_alarm aur chat kaam karenge)"

                val action = brain.decideNextAction(goal, screenDump, stepHistory)
                if (action.message.isNotEmpty() && action.action != "done" && action.action != "ask_user") {
                    addBubble(action.message, isUser = false)
                }

                when (action.action) {
                    "done" -> {
                        val reply = action.message.ifBlank { "Kaam poora ho gaya boss!" }
                        addBubble(reply, isUser = false)
                        speak(reply)
                        setStatus("TAP ORB TO SPEAK", OrbState.IDLE)
                        return@launch
                    }
                    "ask_user" -> {
                        val q = action.message.ifBlank { "Ye important kaam hai — kya main aage badhoon?" }
                        setStatus("CONFIRM ACTION", OrbState.IDLE)
                        showImportantConfirmDialog(q)
                        return@launch
                    }
                    "set_alarm" -> {
                        val ok = setDeviceAlarm(action.hour, action.minute, action.target)
                        val msg = if (ok) "Alarm set ho gaya boss!" else "Alarm set karne mein problem aayi."
                        addBubble(msg, isUser = false)
                        speak(msg)
                        setStatus("TAP ORB TO SPEAK", OrbState.IDLE)
                        return@launch
                    }
                    "open_app" -> {
                        val ok = openApp(action.target)
                        stepHistory.add("Step $step: open_app(${action.target}) -> $ok")
                        if (!ok) {
                            val msg = "${action.target} app phone mein nahi mila."
                            addBubble(msg, isUser = false)
                            speak(msg)
                            setStatus("TAP ORB TO SPEAK", OrbState.IDLE)
                            return@launch
                        }
                        delay(2000)
                    }
                    "click_text" -> {
                        if (service == null) {
                            val msg = "Pehle upar CONTROL button dabakar AkhilX Accessibility ON karein!"
                            addBubble(msg, isUser = false)
                            speak(msg)
                            setStatus("TAP ORB TO SPEAK", OrbState.IDLE)
                            return@launch
                        }
                        val ok = service.clickByText(action.target)
                        stepHistory.add("Step $step: click_text(${action.target}) -> $ok")
                        delay(1200)
                    }
                    "tap" -> {
                        if (service == null) {
                            val msg = "Pehle upar CONTROL button dabakar AkhilX Accessibility ON karein!"
                            addBubble(msg, isUser = false)
                            speak(msg)
                            setStatus("TAP ORB TO SPEAK", OrbState.IDLE)
                            return@launch
                        }
                        val ok = service.tapCoordinates(action.x, action.y)
                        stepHistory.add("Step $step: tap(${action.x}, ${action.y}) -> $ok")
                        delay(1200)
                    }
                    "type_text" -> {
                        if (service == null) {
                            val msg = "Pehle upar CONTROL button dabakar AkhilX Accessibility ON karein!"
                            addBubble(msg, isUser = false)
                            speak(msg)
                            setStatus("TAP ORB TO SPEAK", OrbState.IDLE)
                            return@launch
                        }
                        val ok = service.typeText(action.target)
                        stepHistory.add("Step $step: type_text(${action.target}) -> $ok")
                        delay(1000)
                    }
                    "scroll_down" -> {
                        val ok = service?.scrollDown() ?: false
                        stepHistory.add("Step $step: scroll_down -> $ok")
                        delay(1000)
                    }
                    "go_home" -> {
                        service?.goHome()
                        stepHistory.add("Step $step: go_home")
                        delay(1000)
                    }
                    "go_back" -> {
                        service?.goBack()
                        stepHistory.add("Step $step: go_back")
                        delay(1000)
                    }
                    else -> {
                        val msg = action.message.ifBlank { "Kaam samajh nahi aaya." }
                        addBubble(msg, isUser = false)
                        setStatus("TAP ORB TO SPEAK", OrbState.IDLE)
                        return@launch
                    }
                }
            }
            addBubble("12 steps ho gaye — ek baar screen check kar lo.", isUser = false)
            speak("12 steps ho gaye, ek baar screen check kar lo.")
            setStatus("TAP ORB TO SPEAK", OrbState.IDLE)
        }
    }

    private fun showImportantConfirmDialog(summary: String) {
        addBubble("Confirmation chahiye: $summary", isUser = false)
        speak("Confirmation chahiye: $summary")
        AlertDialog.Builder(this)
            .setTitle("Important Action")
            .setMessage(summary)
            .setPositiveButton("Haan, Confirm") { _, _ ->
                addBubble("Confirmed — final action ab aap screen par poora kar sakte ho.", isUser = false)
            }
            .setNegativeButton("Cancel") { _, _ ->
                addBubble("Cancel kar diya boss.", isUser = false)
                speak("Theek hai, cancel kar diya.")
            }
            .show()
    }

    private fun setDeviceAlarm(hour: Int, minute: Int, label: String): Boolean {
        return try {
            val h = if (hour in 0..23) hour else 7
            val m = if (minute in 0..59) minute else 0
            val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                putExtra(AlarmClock.EXTRA_HOUR, h)
                putExtra(AlarmClock.EXTRA_MINUTES, m)
                putExtra(AlarmClock.EXTRA_MESSAGE, label.ifBlank { "AkhilX Alarm" })
                putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            startActivity(intent)
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun openApp(nameOrPkg: String): Boolean {
        val pm = packageManager
        pm.getLaunchIntentForPackage(nameOrPkg)?.let {
            startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return true
        }
        val query = nameOrPkg.lowercase()
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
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
        agentJob?.cancel()
        scope.cancel()
        speechRecognizer?.destroy()
        tts?.stop()
        tts?.shutdown()
    }
}
