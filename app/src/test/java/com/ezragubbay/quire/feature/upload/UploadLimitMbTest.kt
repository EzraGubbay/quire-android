package com.ezragubbay.quire.feature.upload

import com.ezragubbay.quire.core.upload.UploadRejection
import org.junit.Assert.assertEquals
import org.junit.Test

class UploadLimitMbTest {
    @Test
    fun usesTheCapInForceInMib() {
        assertEquals(3, uploadLimitMb(UploadRejection.MARKDOWN_TOO_LARGE, 3L * 1024 * 1024))
        assertEquals(250, uploadLimitMb(UploadRejection.PDF_TOO_LARGE, 250L * 1024 * 1024))
    }

    @Test
    fun fallsBackToTheBuiltInCapWhenNoneWasRecorded() {
        assertEquals(100, uploadLimitMb(UploadRejection.PDF_TOO_LARGE, 0))
        assertEquals(2, uploadLimitMb(UploadRejection.MARKDOWN_TOO_LARGE, 0))
    }
}
