package com.noop.analytics

import org.json.JSONObject

/** Parses text, completion signals and provider errors from SSE data payloads. */
object SseDeltas {

    /** The SSE stream terminator sent by OpenAI-compatible servers. */
    const val DONE_MARKER = "[DONE]"

    // MARK: - SSE line splitting

    /** Strip the `data: ` prefix from one SSE line and return the raw payload, or null for blank
     *  lines (event separators), comments (`: …`), or non-data fields (`event:`, `id:`, etc.).
     *  Pure; byte-twin of Swift `dataPayload(fromLine:)`. */
    fun dataPayload(fromLine: String): String? {
        val trimmed = fromLine.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith(":")) return null
        if (trimmed.startsWith("data:")) {
            var payload = trimmed.substring("data:".length)
            if (payload.startsWith(" ")) payload = payload.substring(1)
            return payload
        }
        return null
    }

    /** True when a data payload is the `[DONE]` terminator (OpenAI-compatible). Pure. */
    fun isDone(payload: String): Boolean = payload.trim() == DONE_MARKER

    internal data class Event(
        val text: String? = null,
        val error: String? = null,
        val truncated: Boolean = false,
        val done: Boolean = false,
    )

    internal fun event(payload: String, provider: SseProvider): Event? {
        if (isDone(payload)) return Event(done = true)
        val json = runCatching { JSONObject(payload) }.getOrNull() ?: return null
        if (!json.isNull("error") || json.optString("type") == "error") {
            return Event(error = errorMessage(json) ?: "The provider reported a streaming error.")
        }

        return when (provider) {
            SseProvider.OPEN_AI, SseProvider.CUSTOM -> {
                val choice = json.optJSONArray("choices")?.optJSONObject(0) ?: return null
                Event(
                    text = choice.optJSONObject("delta")?.opt("content").nonEmptyText(),
                    truncated = choice.optString("finish_reason") == "length",
                )
            }
            SseProvider.GEMINI -> {
                val candidate = json.optJSONArray("candidates")?.optJSONObject(0) ?: return null
                val parts = candidate.optJSONObject("content")?.optJSONArray("parts")
                val text = buildString {
                    if (parts != null) {
                        for (i in 0 until parts.length()) {
                            parts.optJSONObject(i)?.opt("text").nonEmptyText()?.let { append(it) }
                        }
                    }
                }
                Event(text = text.nonEmptyText(), truncated = candidate.optString("finishReason") == "MAX_TOKENS")
            }
            SseProvider.ANTHROPIC -> {
                val delta = json.optJSONObject("delta")
                when (json.optString("type")) {
                    "content_block_delta" -> if (delta?.optString("type") == "text_delta") {
                        Event(text = delta.opt("text").nonEmptyText())
                    } else null
                    "message_delta" -> Event(truncated = delta?.optString("stop_reason") == "max_tokens")
                    "message_stop" -> Event(done = true)
                    else -> null
                }
            }
        }
    }

    internal fun errorMessage(json: JSONObject): String? {
        val error = json.opt("error")
        val message = if (error is JSONObject) error.opt("message") else error
        return (message as? String)?.takeIf { it.isNotBlank() }
    }

    private fun Any?.nonEmptyText(): String? = (this as? String)?.takeIf { it.isNotEmpty() }

    /** Extract the text delta from an OpenAI-compatible SSE data payload.
     *  Shape: `{"choices":[{"delta":{"content":"hello"}}]}` → `"hello"`.
     *  Returns null for a `[DONE]` line, a payload with no choices, or a non-content delta.
     *  Pure; byte-twin of Swift `openAiDelta`. */
    fun openAiDelta(payload: String): String? = event(payload, SseProvider.OPEN_AI)?.text

    /** Extract the text delta from a Gemini SSE data payload (`:streamGenerateContent?alt=sse`).
     *  Shape: `{"candidates":[{"content":{"parts":[{"text":"hello"}]}}]}` → `"hello"`.
     *  Pure; byte-twin of Swift `geminiDelta`. */
    fun geminiDelta(payload: String): String? = event(payload, SseProvider.GEMINI)?.text

    /** Extract the text delta from an Anthropic SSE data payload.
     *  Shape: `{"type":"content_block_delta","delta":{"type":"text_delta","text":"hello"}}` → `"hello"`.
     *  Returns null for non-text-delta events. Pure; byte-twin of Swift `anthropicDelta`. */
    fun anthropicDelta(payload: String): String? = event(payload, SseProvider.ANTHROPIC)?.text

    // MARK: - Full-stream reassembly (test helper)

    /** Reassemble the full reply text from a complete SSE stream (all lines, in order) for the
     *  given provider shape. Pure; used by tests to assert the streamed text equals the non-streamed
     *  reply. Byte-twin of Swift `reassemble`. */
    fun reassemble(lines: List<String>, provider: SseProvider): String {
        val sb = StringBuilder()
        for (line in lines) {
            val payload = dataPayload(fromLine = line) ?: continue
            val parsed = event(payload, provider) ?: continue
            if (parsed.done || parsed.error != null) break
            parsed.text?.let { sb.append(it) }
        }
        return sb.toString()
    }
}

/** The provider wire shape to use for delta extraction. CUSTOM shares the OpenAI shape. */
enum class SseProvider { OPEN_AI, CUSTOM, GEMINI, ANTHROPIC }
