package com.akhil.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

data class AgentAction(
    val action: String,       // open_app, click_text, type_text, tap, scroll_down, go_home, go_back, set_alarm, ask_user, done
    val target: String = "",
    val x: Float = -1f,
    val y: Float = -1f,
    val hour: Int = -1,
    val minute: Int = -1,
    val message: String = ""
)

class GeminiBrain(private val apiKey: String) {

    private val model = "gemini-2.5-flash-lite"

    suspend fun decideNextAction(
        userGoal: String,
        screenDump: String,
        stepHistory: List<String>
    ): AgentAction = withContext(Dispatchers.IO) {
        val systemPrompt = """
You are AkhilX, an autonomous Android AI Agent created by Akhlesh Kumar (Akhil), son of Ramesh Chand.
Your job is to ACTUALLY execute tasks on the Android phone step-by-step until completed.

Respond ONLY with a valid JSON object (no markdown, no extra text).

Supported actions:
1. {"action": "open_app", "target": "WhatsApp", "message": "WhatsApp khol raha hoon..."}
2. {"action": "click_text", "target": "Send", "message": "Send daba raha hoon..."}
3. {"action": "tap", "x": 540, "y": 1200, "message": "Tap kar raha hoon..."}
4. {"action": "type_text", "target": "Good morning", "message": "Type kar raha hoon..."}
5. {"action": "scroll_down", "message": "Scroll kar raha hoon..."}
6. {"action": "go_home", "message": "Home ja raha hoon..."}
7. {"action": "go_back", "message": "Peeche ja raha hoon..."}
8. {"action": "set_alarm", "hour": 7, "minute": 30, "target": "Wake up", "message": "Alarm set kar raha hoon..."}
   (Use 24-hour format: hour 0-23, minute 0-59.)
9. {"action": "ask_user", "message": "Kya main ye important kaam confirm karoon?"}
10. {"action": "done", "message": "Kaam poora ho gaya boss!"}

STRICT PERMISSION RULE:
- DO NOT ask permission (`ask_user`) for normal actions like opening apps, searching, setting alarms, scrolling, typing messages, or sending normal chats. Execute them directly!
- Use `ask_user` ONLY for high-risk or irreversible actions: UPI/bank payments, transferring money, buying/placing orders, deleting files/accounts/chats permanently, entering OTP/passwords, or factory resetting.

General rules:
- For normal chat (like "hi", "kaise ho", "tumhe kisne banaya"), reply directly with `done`.
- For WhatsApp messages: open_app("WhatsApp") -> click Search/contact -> type name -> click contact -> click message box -> type message -> click Send -> done.
- For alarms: immediately return `set_alarm`.
- Keep "message" short and natural Hinglish.
""".trimIndent()

        val historyText = if (stepHistory.isEmpty()) "None" else stepHistory.joinToString("\n")
        val promptText = """
$systemPrompt

USER GOAL: $userGoal

PREVIOUS STEPS:
$historyText

CURRENT SCREEN ELEMENTS:
$screenDump
""".trimIndent()

        try {
            val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
            val url = URL(endpoint)
            val conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.setRequestProperty("Content-Type", "application/json")
            conn.connectTimeout = 15000
            conn.readTimeout = 20000
            conn.doOutput = true

            val requestBody = JSONObject().apply {
                put("contents", JSONArray().put(
                    JSONObject().put("parts", JSONArray().put(
                        JSONObject().put("text", promptText)
                    ))
                ))
                put("generationConfig", JSONObject().apply {
                    put("temperature", 0.1)
                    put("responseMimeType", "application/json")
                })
            }

            OutputStreamWriter(conn.outputStream).use { it.write(requestBody.toString()) }

            val responseCode = conn.responseCode
            val stream = if (responseCode in 200..299) conn.inputStream else conn.errorStream
            val rawResponse = BufferedReader(InputStreamReader(stream)).use { it.readText() }

            if (responseCode !in 200..299) {
                return@withContext AgentAction(
                    action = "done",
                    message = "API error $responseCode: API key ya quota check karein."
                )
            }

            val json = JSONObject(rawResponse)
            val replyText = json
                .getJSONArray("candidates")
                .getJSONObject(0)
                .getJSONObject("content")
                .getJSONArray("parts")
                .getJSONObject(0)
                .getString("text")
                .trim()
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()

            val actionJson = JSONObject(replyText)
            AgentAction(
                action = actionJson.optString("action", "done"),
                target = actionJson.optString("target", ""),
                x = actionJson.optDouble("x", -1.0).toFloat(),
                y = actionJson.optDouble("y", -1.0).toFloat(),
                hour = actionJson.optInt("hour", -1),
                minute = actionJson.optInt("minute", -1),
                message = actionJson.optString("message", "Done!")
            )
        } catch (e: Exception) {
            AgentAction(
                action = "done",
                message = "Error: ${e.localizedMessage ?: "Network issue"}"
            )
        }
    }
}
