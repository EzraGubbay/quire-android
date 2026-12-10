package com.ezragubbay.quire.feature.upload.share

import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ezragubbay.quire.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ShareManifestTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    private fun resolved(
        action: String,
        type: String,
    ): List<String> {
        val intent = Intent(action).setType(type).setPackage(context.packageName)
        return context.packageManager.queryIntentActivities(intent, 0).map { it.activityInfo.name }
    }

    @Test
    fun sendPdf_resolvesToMainActivity() {
        assertEquals(listOf(MainActivity::class.java.name), resolved(Intent.ACTION_SEND, "application/pdf"))
    }

    @Test
    fun sendMultipleMarkdown_resolvesToMainActivity() {
        assertEquals(listOf(MainActivity::class.java.name), resolved(Intent.ACTION_SEND_MULTIPLE, "text/markdown"))
    }

    @Test
    fun imageIsNotAcceptedByTheFilter() {
        assertTrue(resolved(Intent.ACTION_SEND, "image/png").isEmpty())
    }
}
