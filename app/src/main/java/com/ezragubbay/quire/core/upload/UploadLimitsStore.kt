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

    /** Ignores null (an older server) and non-positive values, keeping the last good value. */
    fun update(dto: LimitsDto?) {
        if (dto == null || dto.uploadPdfMaxBytes <= 0 || dto.uploadMarkdownMaxBytes <= 0) return
        _limits.value = UploadLimits(dto.uploadPdfMaxBytes, dto.uploadMarkdownMaxBytes)
    }
}
