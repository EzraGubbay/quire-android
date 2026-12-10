package com.ezragubbay.quire.core.upload

import com.ezragubbay.quire.core.network.LimitsDto
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The upload caps the server last reported on `GET /me`. In memory by design: `/me` runs at every launch and resume,
 * the server still answers 413 above its cap, and [UploadLimits.FALLBACK] matches the current server values.
 */
class UploadLimitsStore {
    private val _limits = MutableStateFlow(UploadLimits.FALLBACK)
    val limits: StateFlow<UploadLimits> = _limits

    private val _serverPicksKind = MutableStateFlow(false)

    /**
     * Whether the server chooses where a Notes-tab upload goes (`autoKind`, contract 1.10.0 and later). False until
     * `/me` has answered in this process, so an older or not-yet-known server keeps the client's own routing.
     */
    val serverPicksKind: StateFlow<Boolean> = _serverPicksKind

    /** Records the contract version `/me` reported; a downgraded server turns [serverPicksKind] back off. */
    fun updateApiVersion(version: String) {
        _serverPicksKind.value = apiVersionAtLeast(version, major = AUTO_KIND_MAJOR, minor = AUTO_KIND_MINOR)
    }

    /** Ignores null (an older server) and non-positive values, keeping the last good value. */
    fun update(dto: LimitsDto?) {
        if (dto == null || dto.uploadPdfMaxBytes <= 0 || dto.uploadMarkdownMaxBytes <= 0) return
        _limits.value = UploadLimits(dto.uploadPdfMaxBytes, dto.uploadMarkdownMaxBytes)
    }
}

private const val AUTO_KIND_MAJOR = 1
private const val AUTO_KIND_MINOR = 10

/** Numeric `major.minor` comparison (never lexical: "1.10.0" sorts below "1.9.0" as text). Unparseable is false. */
internal fun apiVersionAtLeast(
    version: String,
    major: Int,
    minor: Int,
): Boolean {
    val parts = version.split('.')
    val actual = parts.getOrNull(0)?.toIntOrNull() to parts.getOrNull(1)?.toIntOrNull()
    val (actualMajor, actualMinor) = actual
    return when {
        actualMajor == null || actualMinor == null -> false
        actualMajor != major -> actualMajor > major
        else -> actualMinor >= minor
    }
}
