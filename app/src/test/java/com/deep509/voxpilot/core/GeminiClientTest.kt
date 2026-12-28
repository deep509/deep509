package com.deep509.voxpilot.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiClientTest {

    @Test
    fun buildsValidInteractionsV1Payload() {
        val payload = GeminiClient.buildInteractionPayload(
            model = "gemini-helium",
            systemInstruction = "Test system prompt",
            input = "Open YouTube"
        )
        assertEquals("gemini-helium", payload.getString("model"))
        assertEquals(false, payload.getBoolean("store"))
        val rf = payload.getJSONObject("response_format")
        assertEquals("text", rf.getString("type"))
        assertEquals("application/json", rf.getString("mime_type"))
        assertTrue(rf.getJSONObject("schema").getJSONObject("properties").has("action_type"))
    }

    @Test
    fun extractsTrailingModelOutputText() {
        val sampleResponse = """
            {
              "id": "int_123",
              "status": "completed",
              "steps": [
                { "type": "thought", "summary": "User wants to open YouTube." },
                {
                  "type": "model_output",
                  "content": [
                    { "type": "text", "text": "{\"action_type\":\"OPEN_APP\",\"app_name\":\"YouTube\",\"message\":\"Opening YouTube\",\"needs_confirmation\":false}" }
                  ]
                }
              ]
            }
        """.trimIndent()

        val text = GeminiClient.extractOutputText(sampleResponse)!!
        val action = GeminiClient.parseAgentAction(text)
        assertEquals(ActionType.OPEN_APP, action.type)
        assertEquals("YouTube", action.appName)
        assertEquals("Opening YouTube", action.message)
        assertEquals(false, action.needsConfirmation)
    }
}
