package com.noop.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class CoachHistoryScopeTest {
    @Test fun requestKeepsOnlyTheCurrentScopeAndCurrentQuestion() {
        val scope = scope()
        val priorTurn = ChatMsg(role = "user", text = "Prior question", contextScope = scope)
        val reply = ChatMsg(role = "assistant", text = "Prior reply", contextScope = scope)
        val question = ChatMsg(role = "user", text = "Follow-up", contextScope = scope)

        assertEquals(
            listOf(priorTurn, reply, question),
            coachHistoryForRequest(listOf(priorTurn, reply, question), scope),
        )
        for (oldScope in listOf(null, scope(provider = AiProvider.ANTHROPIC), scope(consent = true))) {
            val oldReply = reply.copy(contextScope = oldScope)
            assertEquals(
                listOf(question),
                coachHistoryForRequest(listOf(priorTurn, oldReply, question), scope),
            )
        }
    }

    @Test fun revokingSignalsOrChangingCustomEndpointsCutsOffOldReplies() {
        val first = "https://first.example/v1"
        val scopes = listOf(
            scope(AiProvider.CUSTOM, first, consent = true, includeSignals = true),
            scope(AiProvider.CUSTOM, "https://second.example/v1", consent = true),
        )
        val current = scope(AiProvider.CUSTOM, "$first/chat/completions", consent = true)
        val question = ChatMsg(role = "user", text = "New question", contextScope = current)
        for (oldScope in scopes) {
            val oldReply = ChatMsg(role = "assistant", text = "Old summary", contextScope = oldScope)
            assertEquals(listOf(question), coachHistoryForRequest(listOf(oldReply, question), current))
        }
        assertEquals(scope(AiProvider.CUSTOM, first, consent = true), current)
    }

    private fun scope(
        provider: AiProvider = AiProvider.OPENAI,
        customUrl: String = "",
        consent: Boolean = false,
        includeSignals: Boolean = false,
    ): String = coachHistoryScope(provider, customUrl, consent, includeSignals)
}
