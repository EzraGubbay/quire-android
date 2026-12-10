package com.ezragubbay.quire.core.upload

import com.ezragubbay.quire.core.network.LimitsDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

    @Test
    fun serverPicksKindStartsFalse() {
        assertFalse(store.serverPicksKind.value)
    }

    @Test
    fun serverPicksKindFollowsTheApiVersion() {
        store.updateApiVersion("1.10.0")
        assertTrue(store.serverPicksKind.value)
        store.updateApiVersion("1.9.3")
        assertFalse(store.serverPicksKind.value)
        store.updateApiVersion("1.11.0")
        assertTrue(store.serverPicksKind.value)
        store.updateApiVersion("2.0.0")
        assertTrue(store.serverPicksKind.value)
    }

    @Test
    fun anUnparseableVersionIsNotAtLeastAnything() {
        store.updateApiVersion("garbage")
        assertFalse(store.serverPicksKind.value)
        store.updateApiVersion("")
        assertFalse(store.serverPicksKind.value)
    }

    @Test
    fun aDowngradedServerTurnsItOff() {
        store.updateApiVersion("1.10.0")
        store.updateApiVersion("1.9.0")
        assertFalse(store.serverPicksKind.value)
    }

    @Test
    fun apiVersionAtLeastComparesNumerically() {
        assertTrue(apiVersionAtLeast("1.10.0", 1, 10))
        assertTrue(apiVersionAtLeast("1.10", 1, 10))
        assertTrue(apiVersionAtLeast("1.20.1", 1, 10))
        assertFalse(apiVersionAtLeast("1.9.9", 1, 10))
        assertFalse(apiVersionAtLeast("0.99.0", 1, 10))
        assertFalse(apiVersionAtLeast("1", 1, 10))
        assertFalse(apiVersionAtLeast("1.x.0", 1, 10))
    }
}
