package com.ezragubbay.quire.feature.upload

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ezragubbay.quire.core.upload.UploadRejection
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class UploadMessageTextTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test
    fun rejectedWithLimit_namesTheCap() {
        val message = UploadMessage.Rejected("big.pdf", UploadRejection.PDF_TOO_LARGE, 250L * 1024 * 1024)
        assertEquals("big.pdf is too large (max 250 MB for PDFs)", message.text(context))
    }

    @Test
    fun savedToDocuments_text() {
        assertEquals("a.pdf: PDFs are saved to Documents", UploadMessage.SavedToDocuments("a.pdf").text(context))
    }
}
