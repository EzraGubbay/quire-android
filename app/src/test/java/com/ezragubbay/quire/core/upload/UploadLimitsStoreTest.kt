package com.ezragubbay.quire.core.upload

import com.ezragubbay.quire.core.network.LimitsDto
import org.junit.Assert.assertEquals
import org.junit.Test

class UploadLimitsStoreTest {
    private val store = UploadLimitsStore()

    @Test
    fun startsAtTheFallback() {
        assertEquals(UploadLimits.FALLBACK, store.limits.value)
    }

    @Test
    fun updateReplacesTheLimits() {
        store.update(LimitsDto(uploadPdfMaxBytes = 5, uploadMarkdownMaxBytes = 3))
        assertEquals(UploadLimits(5, 3), store.limits.value)
    }

    @Test
    fun nullKeepsTheLastGoodValue() {
        store.update(LimitsDto(5, 3))
        store.update(null)
        assertEquals(UploadLimits(5, 3), store.limits.value)
    }

    @Test
    fun zeroOrNegativeValuesAreIgnored() {
        store.update(LimitsDto(5, 3))
        store.update(LimitsDto(0, 3))
        store.update(LimitsDto(5, -1))
        assertEquals(UploadLimits(5, 3), store.limits.value)
    }
}
