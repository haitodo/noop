package com.noop.ai

import com.noop.data.WhoopDao
import com.noop.data.WhoopRepository
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy
import java.net.SocketTimeoutException

class AiCoachOpenAiStreamingTest {
    private val requests = mutableListOf<Request>()

    @Test fun gpt6LunaStreamsTheReplyOnItsFirstRequest() {
        val coach = coachWithResponses(200 to STREAM)

        assertEquals(listOf("Sleep", " improved."), stream(coach))
        val body = requests.single().jsonBody()
        assertEquals("gpt-6-luna", body.getString("model"))
        assertEquals(4096, body.getInt("max_completion_tokens"))
        assertFalse(body.has("max_tokens"))
        assertFalse(body.has("temperature"))
    }

    @Test fun compatibleModelCanRequestCompletionTokens() {
        val coach = coachWithResponses(400 to MAX_TOKENS_ERROR, 200 to STREAM)

        assertEquals(listOf("Sleep", " improved."), stream(coach, model = "other-model"))
        assertEquals(2, requests.size)
        val (first, retry) = requests.map { it.jsonBody() }
        assertEquals(4096, first.getInt("max_tokens"))
        assertEquals(4096, retry.getInt("max_completion_tokens"))
        assertFalse(retry.has("max_tokens"))
        assertFalse(retry.has("temperature"))
        assertTrue(retry.getBoolean("stream"))
        assertEquals("other-model", retry.getString("model"))
        assertEquals(first.getJSONArray("messages").toString(), retry.getJSONArray("messages").toString())
        assertEquals("Bearer test-key", requests.last().header("Authorization"))
    }

    @Test fun customServerAcceptingLegacyParametersStreamsWithoutRetry() {
        val coach = coachWithResponses(200 to STREAM)

        assertEquals(listOf("Sleep", " improved."), stream(coach, AiProvider.CUSTOM, "local-model"))
        val request = requests.single()
        val body = request.jsonBody()
        assertEquals(4096, body.getInt("max_tokens"))
        assertEquals(0.6, body.getDouble("temperature"), 0.0)
        assertFalse(body.has("max_completion_tokens"))
        assertEquals("test-key", request.header("x-api-key"))
    }

    @Test fun unrelatedBadRequestSurfacesTheErrorWithoutRetrying() {
        val coach = coachWithResponses(400 to """{"error":{"message":"This model is unsupported."}}""")

        val error = assertThrows(Exception::class.java) { stream(coach, model = "other-model") }

        assertTrue(error.message.orEmpty().contains("This model is unsupported."))
        assertEquals(1, requests.size)
    }

    @Test fun parameterFallbackStopsAfterOneRetry() {
        val coach = coachWithResponses(400 to MAX_TOKENS_ERROR, 400 to MAX_TOKENS_ERROR)

        val error = assertThrows(Exception::class.java) { stream(coach, model = "other-model") }

        assertTrue(error.message.orEmpty().contains("HTTP 400"))
        assertEquals(2, requests.size)
    }

    @Test fun parameterFallbackRechecksAuthorizationBeforeResending() {
        val coach = coachWithResponses(400 to MAX_TOKENS_ERROR)

        val error = assertThrows(IllegalStateException::class.java) {
            stream(coach, model = "other-model", authorizeRetry = { error("Connection changed") })
        }

        assertEquals("Connection changed", error.message)
        assertEquals(1, requests.size)
    }

    @Test fun reportsLengthLimitAlongsidePartialText() {
        val coach = coachWithResponses(200 to """
            data: {"choices":[{"delta":{"content":"Partial reply"}}]}

            data: {"choices":[{"delta":{},"finish_reason":"length"}]}

            data: [DONE]
        """.trimIndent())

        assertEquals(listOf("Partial reply", AiCoach.TRUNCATION_NOTE), stream(coach))
    }

    @Test fun reportsLengthLimitWhenTheModelProducedNoText() {
        val coach = coachWithResponses(200 to """
            data: {"choices":[{"delta":{"content":null},"finish_reason":"length"}]}

            data: [DONE]
        """.trimIndent())

        val error = assertThrows(Exception::class.java) { stream(coach) }
        assertTrue(error.message.orEmpty().contains("output limit"))
    }

    @Test fun completedStreamDoesNotWaitForTheServerToClose() {
        val buffer = Buffer().writeUtf8("$STREAM\n\n")
        val source = object : Source {
            override fun read(sink: Buffer, byteCount: Long): Long {
                if (buffer.exhausted()) throw SocketTimeoutException("Server stayed open after [DONE]")
                return buffer.read(sink, byteCount)
            }

            override fun close() = Unit

            override fun timeout(): Timeout = Timeout.NONE
        }
        val coach = coachWithBodies(listOf(200 to source.buffer().asResponseBody()))

        assertEquals(listOf("Sleep", " improved."), stream(coach))
    }

    @Test fun reportsErrorsInsideSuccessfulHttpResponses() {
        val body = """{"error":{"message":"Provider rejected the model."}}"""
        for (response in listOf(body, "event: error\ndata: $body\n\n")) {
            requests.clear()
            val coach = coachWithResponses(200 to response)

            val error = assertThrows(Exception::class.java) { stream(coach) }

            assertTrue(error.message.orEmpty().contains("Provider rejected the model."))
            assertEquals(1, requests.size)
        }
    }

    @Test fun modelRefreshSurfacesRejectedKey() {
        val coach = coachWithResponses(401 to """{"error":{"message":"Invalid API key."}}""")

        val error = assertThrows(AiKeyRejectedException::class.java) {
            coach.requestModelList(
                AiProvider.OPENAI, "https://provider.example/v1/models", "test-key", CustomAiAuthHeader.BEARER,
            )
        }
        assertTrue(error.message.orEmpty().contains("Invalid API key."))
        assertEquals("GET", requests.single().method)
    }

    private fun stream(
        coach: AiCoach,
        provider: AiProvider = AiProvider.OPENAI,
        model: String = "gpt-6-luna",
        authorizeRetry: () -> Unit = {},
    ): List<String> {
        val deltas = mutableListOf<String>()
        coach.callOpenAiCompatibleStream(
            provider = provider,
            url = "https://provider.example/v1/chat/completions",
            model = model,
            key = "test-key",
            history = listOf(ChatMsg(role = "user", text = "How was my sleep?")),
            systemPrompt = "Summarize recent sleep.",
            onDelta = { deltas.add(it) },
            customAuthHeader = CustomAiAuthHeader.X_API_KEY,
            authorizeRetry = authorizeRetry,
        )
        return deltas
    }

    private fun coachWithResponses(vararg responses: Pair<Int, String>): AiCoach =
        coachWithBodies(responses.map { (status, body) -> status to body.toResponseBody() })

    private fun coachWithBodies(responses: List<Pair<Int, ResponseBody>>): AiCoach {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val (status, body) = responses[requests.size]
            val request = chain.request()
            requests.add(request)
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(status)
                .message("Test response")
                .body(body)
                .build()
        }.build()
        val dao = Proxy.newProxyInstance(WhoopDao::class.java.classLoader, arrayOf(WhoopDao::class.java)) { _, method, _ ->
            error("Transport test must not call ${method.name}")
        } as WhoopDao
        return AiCoach(WhoopRepository(dao), client) { error("Transport test must not read the strap ID") }
    }

    private fun Request.jsonBody(): JSONObject {
        val buffer = Buffer()
        checkNotNull(body).writeTo(buffer)
        return JSONObject(buffer.readUtf8())
    }

    private companion object {
        val MAX_TOKENS_ERROR = """
            {"error":{"message":"Unsupported parameter: 'max_tokens' is not supported with this model. Use 'max_completion_tokens' instead."}}
        """.trimIndent()

        val STREAM = """
            data: {"choices":[{"delta":{"content":"Sleep"}}]}

            data: {"choices":[{"delta":{"content":" improved."}}]}

            data: [DONE]
        """.trimIndent()
    }
}
