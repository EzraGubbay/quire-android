package com.ezragubbay.quire.core.network

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FailureDtosDecodeTest {
    private val strict = Json(QuireJson) { ignoreUnknownKeys = false }

    private fun envelope(retryable: String) = """{"error":{"code":"internal","message":"m"$retryable}}"""

    private fun message(failure: String) =
        """{"id":"m1","role":"assistant","content":"","citations":[],"error":"boom",""" +
            """$failure"createdAt":"2026-01-01T00:00:00Z"}"""

    @Test
    fun envelopeDecodesRetryable() {
        assertEquals(
            false,
            QuireJson.decodeFromString<ErrorEnvelope>(envelope(""","retryable":false""")).error.retryable,
        )
        assertEquals(true, QuireJson.decodeFromString<ErrorEnvelope>(envelope(""","retryable":true""")).error.retryable)
        assertNull(QuireJson.decodeFromString<ErrorEnvelope>(envelope("")).error.retryable)
    }

    @Test
    fun messageDecodesFailure() {
        val full =
            QuireJson.decodeFromString<ChatMessageDto>(
                message(""""failure":{"code":"rate_limited","message":"m","retryable":false,"kind":"budget"},"""),
            )
        assertEquals(MessageFailureDto("rate_limited", "m", false, "budget"), full.failure)
        assertNull(QuireJson.decodeFromString<ChatMessageDto>(message(""""failure":null,""")).failure)
        assertNull(QuireJson.decodeFromString<ChatMessageDto>(message("")).failure)
        val bare =
            QuireJson.decodeFromString<ChatMessageDto>(message(""""failure":{"code":"internal","message":"m"},"""))
        assertNull(bare.failure?.kind)
        assertNull(bare.failure?.retryable)
    }

    @Test
    fun strictDecodeOfCurrentShapesSucceeds() {
        strict.decodeFromString<ChatMessageDto>(
            message(""""failure":{"code":"internal","message":"m","retryable":true,"kind":"quota"},"""),
        )
        strict.decodeFromString<ErrorEnvelope>(envelope(""","retryable":true"""))
    }
}
