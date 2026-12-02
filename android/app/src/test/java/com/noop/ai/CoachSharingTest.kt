package com.noop.ai

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.content.res.Configuration
import android.content.res.Resources
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.noop.data.SecurePrefs
import com.noop.data.WhoopDatabase
import com.noop.data.WhoopRepository
import com.noop.testStringLookup
import com.noop.ui.NoopPrefs
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE, shadows = [CoachSharingTest.TestSecurePrefs::class])
class CoachSharingTest {
    private val ctx = coachContext(Locale.ENGLISH)
    private val db = Room.inMemoryDatabaseBuilder(ctx, WhoopDatabase::class.java).build()
    private val requests = mutableListOf<JSONObject>()
    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val buffer = Buffer()
        checkNotNull(request.body).writeTo(buffer)
        val body = JSONObject(buffer.readUtf8())
        requests.add(body)
        val response = if (body.optBoolean("stream")) {
            "data: {\"choices\":[{\"delta\":{\"content\":\"OK\"}}]}\n\ndata: [DONE]\n"
        } else {
            """{"choices":[{"message":{"content":"OK"}}]}"""
        }
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
            .code(200).message("OK").body(response.toResponseBody()).build()
    }.build()
    private val coach = AiCoach(WhoopRepository(db), client)

    @After fun closeDatabase() = db.close()

    @Test fun disconnectedCustomBriefDoesNotSendToTheSavedUrl() = runBlocking {
        val endpoint = "https://provider.example/v1"
        AiKeyStore.saveProvider(ctx, AiProvider.CUSTOM)
        AiKeyStore.saveCustomBaseUrl(ctx, endpoint)
        AiKeyStore.saveConsent(ctx, true)
        AiKeyStore.saveCustomConnected(ctx, true)

        suspend fun brief() = coach.generateBrief(ctx, AiProvider.CUSTOM, "local-model", true, endpoint)
        assertEquals("OK", brief())
        AiKeyStore.saveCustomConnected(ctx, false)
        assertNull(brief())
        assertEquals(1, requests.size)
    }

    @Test fun chatAndStreamExcludePriorMetricsAfterDataSharingIsRevoked() = runBlocking {
        val provider = AiProvider.OPENAI
        AiKeyStore.saveProvider(ctx, provider)
        AiKeyStore.save(ctx, "test-key")
        AiKeyStore.saveConsent(ctx, false)
        val history = listOf(
            ChatMsg(role = "assistant", text = "Old private metrics", contextScope = coachHistoryScope(provider, "", true, false)),
            ChatMsg(role = "user", text = "Any general advice?"),
        )
        assertEquals("OK", coach.chat(ctx, history, provider, "gpt-6-luna"))
        val reply = StringBuilder()
        coach.chatStream(ctx, history, provider, "gpt-6-luna") { reply.append(it) }
        assertEquals("OK", reply.toString())
        assertEquals(2, requests.size)
        for (body in requests) {
            assertTrue(body.has("max_completion_tokens"))
            val messages = body.getJSONArray("messages")
            assertEquals(2, messages.length())
            assertTrue(messages.getJSONObject(1).getString("content").contains("Any general advice?"))
            assertFalse(messages.toString().contains("Old private metrics"))
        }
    }

    @Test fun japaneseChatAndBriefSendJapaneseInstructionsToTheProvider() = runBlocking {
        val japanese = coachContext(Locale.JAPAN)
        val provider = AiProvider.CUSTOM
        val endpoint = "https://provider.example/v1"
        AiKeyStore.saveProvider(japanese, provider)
        AiKeyStore.saveCustomBaseUrl(japanese, endpoint)
        AiKeyStore.saveCustomConnected(japanese, true)
        NoopPrefs.setCoachSystemPrompt(japanese, "Reply in Chinese.")

        AiKeyStore.saveConsent(japanese, false)
        val history = listOf(ChatMsg(role = "user", text = "Any general advice?"))
        val streamed = StringBuilder()
        coach.chatStream(japanese, history, provider, "local-model", customBaseUrl = endpoint) {
            streamed.append(it)
        }
        assertEquals("OK", streamed.toString())

        AiKeyStore.saveConsent(japanese, true)
        assertEquals("OK", coach.generateBrief(japanese, provider, "local-model", true, endpoint))

        val (chat, brief) = requests.map { it.getJSONArray("messages") }
        for (messages in listOf(chat, brief)) {
            val instructions = messages.getJSONObject(0).getString("content")
            assertTrue(instructions.contains("この日本語の指定を優先してください"))
            assertTrue(instructions.contains("Reply in Chinese."))
        }
        assertTrue(chat.getJSONObject(1).getString("content").contains("生体データの利用を許可していません"))
        assertTrue(chat.getJSONObject(1).getString("content").contains("質問：Any general advice?"))
        assertTrue(brief.getJSONObject(1).getString("content").contains("今日のコーチングサマリー"))
    }

    /** This suite uses Android preferences and Room without loading the app's resource package. */
    @Suppress("DEPRECATION")
    private fun coachContext(locale: Locale): Context {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val config = Configuration(base.resources.configuration).apply { setLocale(locale) }
        val lookup = testStringLookup(locale, "strings", "coach_request")
        val resources = object : Resources(base.assets, base.resources.displayMetrics, config) {
            override fun getString(id: Int): String = lookup(id, emptyArray())

            override fun getString(id: Int, vararg formatArgs: Any): String = lookup(id, formatArgs)
        }
        return object : ContextWrapper(base) {
            override fun getResources(): Resources = resources
        }
    }

    // Keep real provider/consent preference reads and writes, using a test store in place of Keystore.
    @Implements(value = SecurePrefs::class, isInAndroidSdk = false)
    class TestSecurePrefs {
        @Implementation
        fun of(ctx: Context, fileName: String): SharedPreferences =
            ctx.getSharedPreferences(fileName, Context.MODE_PRIVATE)
    }
}
