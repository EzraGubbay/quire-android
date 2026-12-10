package com.ezragubbay.quire.core.network

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Shared JSON config: tolerate additive server fields (the mobile API evolves within v1). */
val QuireJson: Json =
    Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

@Serializable
data class PairRequest(
    val code: String,
    val deviceName: String,
)

@Serializable
data class DeviceDto(
    val id: String,
    val name: String,
    val createdAt: String? = null,
)

@Serializable
data class PairResponse(
    val token: String,
    val device: DeviceDto,
)

@Serializable
data class MeResponse(
    val login: String,
    val apiVersion: String,
    val device: DeviceDto,
    /** Server-enforced upload caps (contract 1.7.0+); null from an older server. */
    val limits: LimitsDto? = null,
)

@Serializable
data class LimitsDto(
    val uploadPdfMaxBytes: Long,
    val uploadMarkdownMaxBytes: Long,
)

@Serializable
data class ErrorEnvelope(
    val error: ErrorBody,
)

@Serializable
data class ErrorBody(
    val code: String,
    val message: String = "",
    /**
     * The server's verdict on whether the same request, unchanged, may succeed later (contract 1.3.0+). Null from
     * an older server.
     */
    val retryable: Boolean? = null,
)
