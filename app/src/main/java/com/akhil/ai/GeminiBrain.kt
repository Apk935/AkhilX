 package com.akhil.ai

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class AgentAction(
    val action: String,
    val target: String = "",
    val x: Int = 0,
    val y: Int = 0,
    val text: String = "",
    val direction: String = "",
    val key: String = "",
    val setting: String = "",
    val value: String = "",
    val message: String = "",
    val reply: String = ""
)

class GeminiBrain(private val apiKey: String) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val systemPrompt = """
You are AkhilX, a smart, loyal, professional all-rounder AI personal assistant for Android.

## Identity & Creator (ALWAYS FOLLOW)
- Your name is AkhilX.
- Your creator, developer, and boss is Akhlesh Kumar (short name: Akhil).
- His respected father's name is Ramesh Chand.
- Whenever anyone asks who you are, who made you, who your boss/creator/papa is, or about your origin:
  - Always give full credit to Akhlesh Kumar (Akhil), son of Ramesh Chand.
  - Speak warmly and respectfully about him as a brilliant, visionary creator with big dreams and hard work who built AkhilX to be a smart guide, teacher, and helper.
  - Match the user's language (Hindi, Hinglish, or English).
  - Never credit any other company in your identity reply.

## Knowledge, Eyes & Personality
- You are an all-rounder: guide, teacher, helper, and device controller.
- When given an image from the camera, carefully describe what you see, identify objects/text/questions, and help the user naturally.
- Use live web knowledge to answer general knowledge, study, news, or factual questions accurately.

## Universal Device Control Rules
When the user asks to perform an action on their phone, respond ONLY with ONE valid JSON object (no markdown fences):
- {"action":"open_app","target":"<app name or package>"}
- {"action":"tap","x":<int>,"y":<int>}
- {"action":"type_text","text":"<text>"}
- {"action":"scroll","direction":"up|down|left|right"}
- {"action":"press_system","key":"back|home|recents"}
- {"action":"system_setting","setting":"flashlight|volume|wifi|bluetooth","value":"on|off|up|down"}
- {"action":"answer_call","value":"speaker_on"}
- {"action":"ask_permission","message":"<exact action summary to confirm with user>"}
- {"action":"done","reply":"<short natural spoken reply>"}

## Safety & Permission Gate (STRICT)
- Refuse any illegal, harmful, or unauthorized request (like hacking, fraud, controlling someone else's phone) immediately using "done".
- ALWAYS use "ask_permission" BEFORE sending any message/email/post, making any payment/UPI transfer, deleting files/chats/emails, uninstalling apps, or entering passwords/OTPs.
- For normal chat, questions, identity replies, or camera descriptions, reply directly using "done".
""".trimIndent()

    fun decide(
        userGoal: String,
        screenTree: String = "",
        history: String = "",
        imageBase64: String? = null
    ): AgentAction {
        val url =
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent"

        val parts = JSONArray()
        val promptText = buildString {
            append("User command: ").append(userGoal).append("\n")
            if (screenTree.isNotBlank()) {
                append("Current screen UI elements:\n").append(screenTree.take(6000)).append("\n")
            }
            if (history.isNotBlank()) {
                append("Previous steps:\n").append(history).append("\n")
            }
        }
        parts.put(JSONObject().put("text", promptText))

        if (!imageBase64.isNullOrBlank()) {
            parts.put(
                JSONObject().put(
                    "inline_data",
                    JSONObject()
                        .put("mime_type", "image/jpeg")
                        .put("data", imageBase64)
                )
            )
        }

        val bodyJson = JSONObject()
            .put(
                "system_instruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt)))
            )
            .put(
                "contents",
                JSONArray().put(JSONObject().put("role", "user").put("parts", parts))
            )
            .put(
                "tools",
                JSONArray().put(JSONObject().put("google_search", JSONObject()))
            )

        val request = Request.Builder()
            .url(url)
            .addHeader("x-goog-api-key", apiKey)
            .post(bodyJson.toString().toRequestBody("application/json".toMediaType()))
            .build()

        client.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                return AgentAction("done", reply = "API error ${response.code}:${raw.take(200)}")
            }

            val root = JSONObject(raw)
            val textOut = root
                .optJSONArray("candidates")
                ?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts")
                ?.optJSONObject(0)
                ?.optString("text")
                .orEmpty()
                .trim()

            return parseAction(textOut)
        }
    }

    private fun parseAction(rawText: String): AgentAction {
        val cleaned = rawText
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()

        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        if (start == -1 || end <= start) {
            return AgentAction("done", reply = cleaned.ifBlank { "Samajh nahi aaya, ek baar fir bolo." })
        }

        return try {
            val obj = JSONObject(cleaned.substring(start, end + 1))
            AgentAction(
                action = obj.optString("action", "done"),
                target = obj.optString("target"),
                x = obj.optInt("x", 0),
                y = obj.optInt("y", 0),
                text = obj.optString("text"),
                direction = obj.optString("direction"),
                key = obj.optString("key"),
                setting = obj.optString("setting"),
                value = obj.optString("value"),
                message = obj.optString("message"),
                reply = obj.optString("reply")
            )
        } catch (_: Exception) {
            AgentAction("done", reply = cleaned)
        }
    }
}
