package com.noop.ai

import java.security.MessageDigest

/** Stable local key for the destination and data the user authorized for a conversation. */
internal fun coachHistoryScope(
    provider: AiProvider,
    customBaseUrl: String,
    consent: Boolean,
    includeSignals: Boolean,
): String {
    val endpoint = if (provider == AiProvider.CUSTOM) AiCoach.normalizeCustomBaseUrl(customBaseUrl)
    else provider.endpoint
    val scope = "${provider.name}\n$endpoint\n$consent\n${consent && includeSignals}"
    return MessageDigest.getInstance("SHA-256").digest(scope.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
}

/** Return the current question and the contiguous preceding turns with the same scope. */
internal fun coachHistoryForRequest(history: List<ChatMsg>, scope: String): List<ChatMsg> =
    history.dropLast(1).takeLastWhile { it.contextScope == scope } + history.last()
