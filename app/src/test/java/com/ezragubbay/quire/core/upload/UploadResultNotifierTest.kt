package com.ezragubbay.quire.core.upload

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.ezragubbay.quire.push.PushTarget
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class UploadResultNotifierTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val manager = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val notifier = UploadResultNotifier(app) { if (it == "c1") "Signals" else null }

    init {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun outcome(
        success: Boolean = true,
        format: UploadFormat = UploadFormat.PDF,
        fileId: String? = null,
        noteId: String? = null,
        error: String? = null,
    ) = UploadOutcome("c1", "a.pdf", format, success, fileId, noteId, error)

    private fun posted(): Notification = shadowOf(manager).allNotifications.single()

    private fun tapIntent(n: Notification): Intent = shadowOf(n.contentIntent).savedIntent

    @Test
    fun pdfSuccess_opensTheFile() =
        runBlocking {
            notifier.post(outcome(fileId = "f1"))

            val n = posted()
            assertEquals(UPLOAD_RESULT_CHANNEL_ID, n.channelId)
            assertEquals("Upload results", manager.getNotificationChannel(UPLOAD_RESULT_CHANNEL_ID).name.toString())
            assertEquals("a.pdf", n.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
            assertEquals("Added to Signals", n.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
            val intent = tapIntent(n)
            assertEquals(PushTarget.ACTION_OPEN_FROM_PUSH, intent.action)
            assertEquals(PushTarget.File("c1", "f1"), PushTarget.fromIntent(intent))
            assertEquals("f1", intent.getStringExtra(PushTarget.EXTRA_FILE_ID))
        }

    @Test
    fun noteSuccess_opensTheNote() =
        runBlocking {
            notifier.post(outcome(format = UploadFormat.MARKDOWN, noteId = "n1"))
            assertEquals(PushTarget.Note("c1", "n1"), PushTarget.fromIntent(tapIntent(posted())))
        }

    @Test
    fun markdownDocument_opensTheCourse_notTheViewer() =
        runBlocking {
            notifier.post(outcome(format = UploadFormat.MARKDOWN, fileId = "f2"))
            assertEquals(PushTarget.Course("c1"), PushTarget.fromIntent(tapIntent(posted())))
        }

    @Test
    fun failure_carriesOnlyTheCourse() =
        runBlocking {
            notifier.post(outcome(success = false, fileId = "ignored", error = "Could not read the PDF"))

            val n = posted()
            assertEquals(
                "Upload failed: Could not read the PDF",
                n.extras.getCharSequence(Notification.EXTRA_TEXT).toString(),
            )
            val intent = tapIntent(n)
            assertEquals("c1", intent.getStringExtra(PushTarget.EXTRA_COURSE))
            assertNull(intent.getStringExtra(PushTarget.EXTRA_FILE_ID))
        }

    @Test
    fun deniedPermission_postsNothing() =
        runBlocking {
            shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
            notifier.post(outcome(fileId = "f1"))
            assertEquals(0, shadowOf(manager).allNotifications.size)
        }
}
