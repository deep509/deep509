package com.deep509.voxpilot.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Pure OkHttp client for the Gemini Interactions API (POST /v1/interactions).
 * Uses structured JSON output via `response_format` so every response maps
 * cleanly to a typed [AgentAction].
 */
class GeminiClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()
) {

    suspend fun planNextAction(
        apiKey: String,
        model: String,
        userGoal: String,
        screenSummary: String,
        installedAppsSummary: String,
        historyLog: List<String>,
        stepIndex: Int,
        maxSteps: Int
    ): Result<AgentAction> = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("Gemini API key is not configured."))
        }
        runCatching {
            val prompt = buildString {
                appendLine("USER_GOAL: $userGoal")
                appendLine("STEP: ${stepIndex + 1} of $maxSteps")
                appendLine("INSTALLED_APPS: $installedAppsSummary")
                if (historyLog.isNotEmpty()) {
                    appendLine("RECENT_STEPS:")
                    historyLog.takeLast(6).forEach { appendLine("- $it") }
                }
                appendLine()
                appendLine(screenSummary)
            }

            val bodyJson = buildInteractionPayload(
                model = model.ifBlank { VoxSettings.DEFAULT_MODEL },
                systemInstruction = SYSTEM_INSTRUCTION,
                input = prompt
            )

            val request = Request.Builder()
                .url(INTERACTIONS_ENDPOINT)
                .addHeader("x-goog-api-key", apiKey.trim())
                .addHeader("Content-Type", "application/json")
                .post(bodyJson.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()

            httpClient.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val errMsg = extractErrorMessage(raw, response.code)
                    throw IllegalStateException("Gemini API error (${response.code}): $errMsg")
                }
                val modelText = extractOutputText(raw)
                    ?: throw IllegalStateException("Gemini returned an empty response.")
                parseAgentAction(modelText)
            }
        }
    }

    suspend fun testConnection(apiKey: String, model: String): Result<String> = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Enter your Gemini API key first."))
        }
        runCatching {
            val bodyJson = JSONObject().apply {
                put("model", model.ifBlank { VoxSettings.DEFAULT_MODEL })
                put("store", false)
                put("input", "Reply with exactly: VoxPilot connected.")
                put("generation_config", JSONObject().apply {
                    put("max_output_tokens", 256)
                    put("temperature", 0.0)
                })
            }
            val request = Request.Builder()
                .url(INTERACTIONS_ENDPOINT)
                .addHeader("x-goog-api-key", apiKey.trim())
                .addHeader("Content-Type", "application/json")
                .post(bodyJson.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()

            httpClient.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IllegalStateException("HTTP ${response.code}: ${extractErrorMessage(raw, response.code)}")
                }
                val text = extractOutputText(raw)?.trim().orEmpty()
                if (text.isBlank()) {
                    val status = runCatching { JSONObject(raw).optString("status") }.getOrDefault("")
                    if (status == "incomplete") {
                        throw IllegalStateException("Model returned incomplete output with no text. Retry or pick another model.")
                    }
                }
                text.ifBlank { "Connected!" }
            }
        }
    }

    companion object {
        const val INTERACTIONS_ENDPOINT = "https://generativelanguage.googleapis.com/v1/interactions"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        private val SYSTEM_INSTRUCTION = """
            You are VoxPilot, an autonomous Android voice agent that controls the user's phone step by step.
            Decide the single BEST next action to achieve USER_GOAL using the current screen elements and installed apps.

            Rules:
            1. Prefer direct actions (OPEN_APP, FLASHLIGHT, VOLUME_SET, BRIGHTNESS_SET, DND_TOGGLE, SET_ALARM, SET_TIMER, CALL_CONTACT, SEND_SMS, SEND_WHATSAPP, PLAY_YOUTUBE, WEB_SEARCH, OPEN_SETTINGS_PANEL) whenever possible.
            2. To interact inside any open app, inspect UI_ELEMENTS and emit CLICK_NODE (with exact node_index), TYPE_TEXT (with text and optional node_index), SCROLL (direction: down/up/left/right), PRESS_ENTER, or GLOBAL_BACK / GLOBAL_HOME.
            3. When the goal is completely finished, emit DONE with a short friendly spoken message in `message`.
            4. For risky/irreversible actions (placing a phone call, sending an SMS/WhatsApp message, deleting items, paying), set `needs_confirmation: true` and write a concise `confirmation_prompt`.
            5. If you need missing info from the user (e.g. which contact or message text), emit ASK_CLARIFY with the question in `message`.
            6. Never fabricate UI indices that are not listed in UI_ELEMENTS. Keep `message` concise and natural to speak aloud.
        """.trimIndent()

        /**
         * Exposed internally for unit testing request payload compatibility with Gemini Interactions API v1.
         */
        fun buildInteractionPayload(
            model: String,
            systemInstruction: String,
            input: String
        ): JSONObject {
            val actionNames = JSONArray(ActionType.entries.map { it.name })
            val schema = JSONObject().apply {
                put("type", "object")
                put("additionalProperties", false)
                put("required", JSONArray(listOf("action_type", "message", "needs_confirmation")))
                put("properties", JSONObject().apply {
                    put("action_type", JSONObject().put("type", "string").put("enum", actionNames))
                    put("app_name", JSONObject().put("type", "string"))
                    put("target", JSONObject().put("type", "string"))
                    put("text", JSONObject().put("type", "string"))
                    put("direction", JSONObject().put("type", "string"))
                    put("value_int", JSONObject().put("type", JSONArray(listOf("integer", "null"))))
                    put("value_bool", JSONObject().put("type", JSONArray(listOf("boolean", "null"))))
                    put("node_index", JSONObject().put("type", JSONArray(listOf("integer", "null"))))
                    put("x", JSONObject().put("type", JSONArray(listOf("integer", "null"))))
                    put("y", JSONObject().put("type", JSONArray(listOf("integer", "null"))))
                    put("extra", JSONObject().put("type", "string"))
                    put("message", JSONObject().put("type", "string"))
                    put("needs_confirmation", JSONObject().put("type", "boolean"))
                    put("confirmation_prompt", JSONObject().put("type", "string"))
                })
            }

            return JSONObject().apply {
                put("model", model)
                put("store", false)
                put("system_instruction", systemInstruction)
                put("input", input)
                put("response_format", JSONObject().apply {
                    put("type", "text")
                    put("mime_type", "application/json")
                    put("schema", schema)
                })
                put("generation_config", JSONObject().apply {
                    put("temperature", 0.1)
                })
            }
        }

        /**
         * Extracts the trailing model_output text from an Interactions API v1 JSON response.
         */
        fun extractOutputText(rawResponse: String): String? {
            val root = JSONObject(rawResponse)
            val steps = root.optJSONArray("steps") ?: return null
            val sb = StringBuilder()
            for (i in steps.length() - 1 downTo 0) {
                val step = steps.optJSONObject(i) ?: continue
                if (step.optString("type") != "model_output") {
                    if (sb.isNotEmpty()) break
                    continue
                }
                val content = step.optJSONArray("content") ?: continue
                val stepText = StringBuilder()
                for (j in 0 until content.length()) {
                    val item = content.optJSONObject(j) ?: continue
                    if (item.optString("type") == "text") {
                        stepText.append(item.optString("text"))
                    }
                }
                if (stepText.isNotEmpty()) {
                    sb.insert(0, stepText)
                }
            }
            return sb.toString().takeIf { it.isNotBlank() }
        }

        fun parseAgentAction(jsonText: String): AgentAction {
            val cleaned = jsonText
                .trim()
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
            val obj = JSONObject(cleaned)
            val typeStr = obj.optString("action_type", "SPEAK_ONLY").uppercase()
            val type = runCatching { ActionType.valueOf(typeStr) }.getOrDefault(ActionType.SPEAK_ONLY)
            return AgentAction(
                type = type,
                appName = obj.optString("app_name", ""),
                target = obj.optString("target", ""),
                text = obj.optString("text", ""),
                direction = obj.optString("direction", ""),
                valueInt = if (obj.has("value_int") && !obj.isNull("value_int")) obj.optInt("value_int") else null,
                valueBool = if (obj.has("value_bool") && !obj.isNull("value_bool")) obj.optBoolean("value_bool") else null,
                nodeIndex = if (obj.has("node_index") && !obj.isNull("node_index")) obj.optInt("node_index") else null,
                x = if (obj.has("x") && !obj.isNull("x")) obj.optInt("x") else null,
                y = if (obj.has("y") && !obj.isNull("y")) obj.optInt("y") else null,
                extra = obj.optString("extra", ""),
                message = obj.optString("message", ""),
                needsConfirmation = obj.optBoolean("needs_confirmation", false),
                confirmationPrompt = obj.optString("confirmation_prompt", "")
            )
        }

        private fun extractErrorMessage(raw: String, code: Int): String {
            return runCatching {
                val obj = JSONObject(raw)
                obj.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
                    ?: raw.take(180)
            }.getOrDefault("Request failed ($code)")
        }
    }
}
