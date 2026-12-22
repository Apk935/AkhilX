package com.akhil.ai

import android.Manifest
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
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
import android.widget.FrameLayout
import android.widget.LinearLayout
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
import kotlin.math.sin

enum class OrbState { IDLE, LISTENING, THINKING, SPEAKING }

class GlassOrbView(context: Context) : View(context) {
    private var angle = 0f
    private var pulse = 0f
    var state: OrbState = OrbState.IDLE
        set(value) {
            field = value
            invalidate()
        }

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val anim = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 5000L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            val speed = when (state) {
                OrbState.THINKING -> 2.8f
                OrbState.LISTENING -> 2.2f
                OrbState.SPEAKING -> 1.9f
                OrbState.IDLE -> 1.0f
            }
            angle = (angle + speed) % 360f
            pulse = (sin(Math.toRadians(angle.toDouble() * 2)).toFloat() + 1f) / 2f
            invalidate()
        }
    }

    init {
        anim.start()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val r = min(width, height) * 0.34f

        val (c1, c2) = when (state) {
            OrbState.IDLE -> Pair(Color.parseColor("#38BDF8"), Color.parseColor("#818CF8"))
            OrbState.LISTENING -> Pair(Color.parseColor("#22D3EE"), Color.parseColor("#34D399"))
            OrbState.THINKING -> Pair(Color.parseColor("#A855F7"), Color.parseColor("#38BDF8"))
            OrbState.SPEAKING -> Pair(Color.parseColor("#06B6D4"), Color.parseColor("#C084FC"))
        }

        val glowR = r * (1.2f + pulse * 0.22f)
        glowPaint.shader = RadialGradient(
            cx, cy, glowR,
            intArrayOf(
                Color.argb(170, Color.red(c1), Color.green(c1), Color.blue(c1)),
                Color.argb(70, Color.red(c2), Color.green(c2), Color.blue(c2)),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, glowR, glowPaint)

        // Glowing orbital rings (Image 1 style)
        for (i in 0..2) {
            canvas.save()
            canvas.rotate(angle + i * 58f, cx, cy)
            canvas.scale(1f, 0.55f, cx, cy)
            ringPaint.color = if (i % 2 == 0) c1 else c2
            ringPaint.alpha = 200
            ringPaint.strokeWidth = 3.5f
            canvas.drawCircle(cx, cy, r * (0.95f + pulse * 0.08f), ringPaint)
            canvas.restore()
        }

        // Bright center sphere
        corePaint.shader = RadialGradient(
            cx, cy, r * (0.36f + pulse * 0.06f),
            intArrayOf(Color.WHITE, c1, Color.TRANSPARENT),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, r * (0.36f + pulse * 0.06f), corePaint)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        anim.cancel()
    }
}

class WaveformBarView(context: Context) : View(context) {
    private var phase = 0f
    var active: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5f
        strokeCap = Paint.Cap.ROUND
    }
    private val path = Path()

    private val anim = ValueAnimator.ofFloat(0f, (Math.PI * 2).toFloat()).apply {
        duration = 1200L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            phase = it.animatedValue as Float
            invalidate()
        }
    }

    init {
        anim.start()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val midY = h / 2f

        wavePaint.shader = LinearGradient(
            0f, 0f, w, 0f,
            intArrayOf(
                Color.TRANSPARENT,
                Color.parseColor("#38BDF8"),
                Color.parseColor("#A855F7"),
                Color.parseColor("#22D3EE"),
                Color.TRANSPARENT
            ),
            null,
            Shader.TileMode.CLAMP
        )

        val amp = if (active) h * 0.34f else h * 0.06f
        path.reset()
        path.moveTo(0f, midY)
        val step = 12f
        var x = 0f
        while (x <= w) {
            val norm = x / w
            val envelope = sin(norm * Math.PI).toFloat()
            val y = midY + sin(norm * 14f + phase).toFloat() * amp * envelope
            path.lineTo(x, y)
            x += step
        }
        canvas.drawPath(path, wavePaint)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        anim.cancel()
    }
}

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var agentJob: Job? = null
    private lateinit var statusLabel: TextView
    private lateinit var orbView: GlassOrbView
    private lateinit var waveView: WaveformBarView
    private lateinit var typeBar: LinearLayout
    private lateinit var commandInput: EditText
    private var tts: TextToSpeech? = null
    private var speechRecognizer: SpeechRecognizer? = null
    private var pendingImageBase64: String? = null

    private val prefs by lazy { getSharedPreferences("akhilx_prefs", Context.MODE_PRIVATE) }

    private val permissionsLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            startWakeWordService()
        }

    private val cameraPreviewLauncher =
        registerForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap: Bitmap? ->
            if (bitmap != null) {
                val out = ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.JPEG, 70, out)
                pendingImageBase64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                setStatus("Photo captured! Bolke poochho...", OrbState.IDLE, false)
                speak("Photo le li hai. Iske baare mein kya jaanna hai?")
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AkhilXWakeService.isOverlayOpen = true
        window.statusBarColor = Color.parseColor("#040914")
        window.navigationBarColor = Color.parseColor("#040914")
        tts = TextToSpeech(this, this)
        setupOverlayUi()
        requestNeededPermissions()

        if (intent?.action == AkhilXWakeService.ACTION_OVERLAY_TRIGGER) {
            scope.launch {
                delay(350)
                startListening()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == AkhilXWakeService.ACTION_OVERLAY_TRIGGER) {
            startListening()
        }
    }

    override fun onResume() {
        super.onResume()
        AkhilXWakeService.isOverlayOpen = true
    }

    override fun onPause() {
        super.onPause()
        AkhilXWakeService.isOverlayOpen = false
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun glassBg(fillHex: String, radiusDp: Int, strokeHex: String? = null, strokeDp: Int = 1): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeHex != null) setStroke(dp(strokeDp), Color.parseColor(strokeHex))
        }
    }

    private fun setupOverlayUi() {
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#040914"))
        }

        // Top subtle quick controls (Settings, Control, Keyboard toggle)
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(34), dp(18), dp(10))
        }

        val controlChip = TextView(this).apply {
            text = "CONTROL"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#38BDF8"))
            background = glassBg("#0B1629", 20, "#0284C7")
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                Toast.makeText(this@MainActivity, "Downloaded Apps mein AkhilX ON karein", Toast.LENGTH_LONG).show()
            }
        }

        val typeToggleBtn = TextView(this).apply {
            text = "⌨"
            textSize = 16f
            setTextColor(Color.parseColor("#CBD5E1"))
            background = glassBg("#0B1629", 20, "#334155")
            gravity = Gravity.CENTER
            setPadding(dp(11), dp(4), dp(11), dp(5))
            setOnClickListener {
                typeBar.visibility = if (typeBar.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            }
        }

        val cameraBtn = TextView(this).apply {
            text = "📷"
            textSize = 16f
            background = glassBg("#0B1629", 20, "#334155")
            gravity = Gravity.CENTER
            setPadding(dp(11), dp(4), dp(11), dp(5))
            setOnClickListener { cameraPreviewLauncher.launch(null) }
        }

        val settingsBtn = TextView(this).apply {
            text = "⚙"
            textSize = 17f
            setTextColor(Color.parseColor("#CBD5E1"))
            background = glassBg("#0B1629", 20, "#334155")
            gravity = Gravity.CENTER
            setPadding(dp(11), dp(4), dp(11), dp(5))
            setOnClickListener { showApiKeyDialog() }
        }

        val spacer = View(this)
        topBar.addView(controlChip)
        topBar.addView(spacer, LinearLayout.LayoutParams(0, 1, 1f))
        topBar.addView(cameraBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = dp(8) })
        topBar.addView(typeToggleBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = dp(8) })
        topBar.addView(settingsBtn)

        // Bottom Floating Glassmorphism Card (Image 1 style - NO chat history)
        val glassCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = glassBg("#CC0B1526", 32, "#3338BDF8", 1)
            setPadding(dp(20), dp(26), dp(20), dp(22))
        }

        val title = TextView(this).apply {
            text = "AkhilX"
            textSize = 26f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#38BDF8"))
            gravity = Gravity.CENTER
        }
        val subtitle = TextView(this).apply {
            text = "AI ASSISTANT • ACTIVE\nBY AKHLESH KUMAR"
            textSize = 10.5f
            letterSpacing = 0.14f
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(10))
        }

        orbView = GlassOrbView(this).apply {
            setOnClickListener { startListening() }
        }

        statusLabel = TextView(this).apply {
            text = "Tap orb or say \"Hi AkhilX\""
            textSize = 15f
            setTextColor(Color.parseColor("#7DD3FC"))
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(8), dp(12), dp(14))
        }

        waveView = WaveformBarView(this)

        // Hidden optional typing bar (only opens when user taps ⌨)
        typeBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = glassBg("#0F172A", 24, "#1E293B")
            setPadding(dp(14), dp(4), dp(6), dp(4))
            visibility = View.GONE
        }
        commandInput = EditText(this).apply {
            hint = "Command likho..."
            setHintTextColor(Color.parseColor("#64748B"))
            setTextColor(Color.WHITE)
            textSize = 14f
            background = null
            setPadding(dp(4), dp(8), dp(8), dp(8))
        }
        val sendBtn = TextView(this).apply {
            text = "➤"
            textSize = 16f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = glassBg("#0284C7", 20)
            setPadding(dp(12), dp(7), dp(12), dp(7))
            setOnClickListener {
                val cmd = commandInput.text.toString().trim()
                if (cmd.isNotEmpty()) {
                    commandInput.text.clear()
                    typeBar.visibility = View.GONE
                    runAgent(cmd)
                }
            }
        }
        typeBar.addView(commandInput, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        typeBar.addView(sendBtn)

        glassCard.addView(title)
        glassCard.addView(subtitle)
        glassCard.addView(orbView, LinearLayout.LayoutParams(dp(170), dp(170)))
        glassCard.addView(statusLabel)
        glassCard.addView(waveView, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(40)
        ).apply { bottomMargin = dp(8) })
        glassCard.addView(typeBar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })

        val cardParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.BOTTOM
            leftMargin = dp(12)
            rightMargin = dp(12)
            bottomMargin = dp(18)
        }

        root.addView(topBar, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        ).apply { gravity = Gravity.TOP })
        root.addView(glassCard, cardParams)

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
            .setMessage("Google AI Studio se apni free key paste karo (ek baar save, hamesha active):")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                prefs.edit().putString("api_key", input.text.toString().trim()).apply()
                Toast.makeText(this, "API Key Saved!", Toast.LENGTH_SHORT).show()
                setStatus("Ready! Say \"Hi AkhilX\"", OrbState.IDLE, false)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun setStatus(text: String, state: OrbState, waveActive: Boolean) {
        statusLabel.text = text
        orbView.state = state
        waveView.active = waveActive
    }

    private fun requestNeededPermissions() {
        val perms = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.CAMERA,
            Manifest.permission.ANSWER_PHONE_CALLS,
            Manifest.permission.READ_PHONE_STATE
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        permissionsLauncher.launch(perms.toTypedArray())
    }

    private fun startWakeWordService() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            == PackageManager.PERMISSION_GRANTED
        ) {
            val intent = Intent(this, AkhilXWakeService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
        }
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
                    setStatus("Listening...", OrbState.LISTENING, true)
                }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {
                    setStatus("Thinking...", OrbState.THINKING, false)
                }
                override fun onError(error: Int) {
                    setStatus("Tap orb or say \"Hi AkhilX\"", OrbState.IDLE, false)
                }
                override fun onResults(results: Bundle?) {
                    val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull().orEmpty()
                    if (spoken.isNotBlank()) runAgent(spoken)
                    else setStatus("Tap orb or say \"Hi AkhilX\"", OrbState.IDLE, false)
                }
                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull().orEmpty()
                    if (partial.isNotBlank()) {
                        statusLabel.text = "\"$partial\""
                    }
                }
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        }
        speechRecognizer?.startListening(intent)
    }

    private fun runAgent(goal: String) {
        val key = prefs.getString("api_key", "").orEmpty().trim()
        if (key.isEmpty()) {
            setStatus("Save API key in ⚙ Settings", OrbState.IDLE, false)
            speak("Pehle settings mein Gemini API key save kijiye.")
            showApiKeyDialog()
            return
        }

        agentJob?.cancel()
        setStatus("Thinking...", OrbState.THINKING, false)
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
                    setStatus(action.message, OrbState.THINKING, false)
                }

                when (action.action) {
                    "done" -> {
                        val reply = action.message.ifBlank { "Kaam poora ho gaya boss!" }
                        setStatus(reply, OrbState.SPEAKING, true)
                        speak(reply)
                        return@launch
                    }
                    "ask_user" -> {
                        val q = action.message.ifBlank { "Ye important kaam hai — kya main aage badhoon?" }
                        setStatus("Waiting confirmation...", OrbState.IDLE, false)
                        showImportantConfirmDialog(q)
                        return@launch
                    }
                    "set_alarm" -> {
                        val ok = setDeviceAlarm(action.hour, action.minute, action.target)
                        val msg = if (ok) "Alarm set ho gaya boss!" else "Alarm set karne mein problem aayi."
                        setStatus(msg, OrbState.SPEAKING, true)
                        speak(msg)
                        return@launch
                    }
                    "open_app" -> {
                        val ok = openApp(action.target)
                        stepHistory.add("Step $step: open_app(${action.target}) -> $ok")
                        if (!ok) {
                            val msg = "${action.target} app phone mein nahi mila."
                            setStatus(msg, OrbState.IDLE, false)
                            speak(msg)
                            return@launch
                        }
                        delay(2000)
                    }
                    "click_text" -> {
                        if (service == null) {
                            val msg = "Pehle CONTROL dabakar Accessibility ON karein!"
                            setStatus(msg, OrbState.IDLE, false)
                            speak(msg)
                            return@launch
                        }
                        val ok = service.clickByText(action.target)
                        stepHistory.add("Step $step: click_text(${action.target}) -> $ok")
                        delay(1200)
                    }
                    "tap" -> {
                        if (service == null) {
                            val msg = "Pehle CONTROL dabakar Accessibility ON karein!"
                            setStatus(msg, OrbState.IDLE, false)
                            speak(msg)
                            return@launch
                        }
                        val ok = service.tapCoordinates(action.x, action.y)
                        stepHistory.add("Step $step: tap(${action.x}, ${action.y}) -> $ok")
                        delay(1200)
                    }
                    "type_text" -> {
                        if (service == null) {
                            val msg = "Pehle CONTROL dabakar Accessibility ON karein!"
                            setStatus(msg, OrbState.IDLE, false)
                            speak(msg)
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
                        setStatus(action.message.ifBlank { "Kaam samajh nahi aaya." }, OrbState.IDLE, false)
                        return@launch
                    }
                }
            }
            setStatus("Done — screen check kar lo.", OrbState.IDLE, false)
        }
    }

    private fun showImportantConfirmDialog(summary: String) {
        speak("Confirmation chahiye: $summary")
        AlertDialog.Builder(this)
            .setTitle("Important Action")
            .setMessage(summary)
            .setPositiveButton("Haan, Confirm") { _, _ ->
                setStatus("Confirmed — final action screen par poora karein.", OrbState.IDLE, false)
            }
            .setNegativeButton("Cancel") { _, _ ->
                setStatus("Cancel kar diya boss.", OrbState.IDLE, false)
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
        setStatus(text, OrbState.SPEAKING, true)
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "akhilx_utt")
        scope.launch {
            delay(2800)
            if (orbView.state == OrbState.SPEAKING) {
                setStatus("Tap orb or say \"Hi AkhilX\"", OrbState.IDLE, false)
            }
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale("hi", "IN")
        }
    }

    override fun onDestroy() {
        AkhilXWakeService.isOverlayOpen = false
        super.onDestroy()
        agentJob?.cancel()
        scope.cancel()
        speechRecognizer?.destroy()
        tts?.stop()
        tts?.shutdown()
    }
}
