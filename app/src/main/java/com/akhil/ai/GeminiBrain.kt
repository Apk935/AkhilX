package com.akhilx.assistant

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
    val action: String,       // open_app, click_text, type_text, tap, scroll_down, go_home, go_back, set_alarm, done, ask_user
    val target: String = "",  // app name, button text, ya text to type
    val x: Float = -1f,
    val y: Float = -1f,
    val hour: Int = -1,
    val minute: Int = -1,
    val message: String = ""  // User ko Hindi/Hinglish mein batane ke liye reply
)

class GeminiBrain(private val apiKey: String) {

    // Free tier friendly aur fast model
    private val model = "gemini-2.5-flash"

    suspend fun decideNextAction(
        userGoal: String,
        screenDump: String,
        stepHistory: List<String>
    ): AgentAction = withContext(Dispatchers.IO) {
        val systemPrompt = """
You are AkhilX, an advanced autonomous Android AI Agent created by Akhlesh Kumar (Akhil), son of Ramesh Chand.
Your job is to ACTUALLY control the Android phone step-by-step until the user's goal is completed.

You will receive:
1. USER GOAL (what the user wants)
2. CURRENT SCREEN ELEMENTS (text, buttons, edit fields with coordinates @(x,y))
3. PREVIOUS STEPS already executed

You MUST respond ONLY with a valid JSON object (no markdown, no backticks, no extra text).

Supported actions:
1. {"action": "open_app", "target": "WhatsApp", "message": "WhatsApp khol raha hoon..."}
   (Use for opening any app by name: WhatsApp, YouTube, Clock, Chrome, Settings, Instagram, etc.)
2. {"action": "click_text", "target": "Send", "message": "Send button daba raha hoon..."}
   (Use exact text or label visible on CURRENT SCREEN ELEMENTS)
3. {"action": "tap", "x": 540, "y": 1200, "message": "Screen par tap kar raha hoon..."}
   (Use when exact coordinates @(x,y) are better than text)
4. {"action": "type_text", "target": "Good morning", "message": "Message type kar raha hoon..."}
   (Types into the currently focused or editable input field)
5. {"action": "scroll_down", "message": "Neeche scroll kar raha hoon..."}
6. {"action": "go_home", "message": "Home screen par ja raha hoon..."}
7. {"action": "go_back", "message": "Peeche ja raha hoon..."}
8. {"action": "set_alarm", "hour": 7, "minute": 30, "target": "Wake up", "message": "7:30 ka alarm set kar raha hoon..."}
   (24-hour format for hour: 0-23, minute: 0-59. Always prefer this for setting alarms directly!)
9. {"action": "ask_user", "message": "Koi question ya confirmation agar zaroori ho"}
10. {"action": "done", "message": "Kaam poora ho gaya boss!"}

Rules:
- If the user just says "hi" or general chat (no phone action needed), respond with {"action": "done", "message": "Natural Hindi/Hinglish reply praising creator if asked"}.
- If the user wants to send a WhatsApp message, open WhatsApp -> click Search/Contact -> type name -> click contact -> click message box -> type message -> click Send.
- If the user wants to set an alarm, immediately return {"action": "set_alarm", "hour": ..., "minute": ..., "target": "..."} so Android sets it directly.
- Never repeat the exact same failed action more than twice. If stuck, try scroll_down or ask_user.
- Keep "message" short, natural Hinglish.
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
                    message = "API error $responseCode: Quota ya API key check karein."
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
                message = "Error: ${e.localizedMessage ?: "Unknown error"}"
            )
        }
    }
}
