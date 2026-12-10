package com.ezragubbay.quire.core.upload

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class SystemUploadNotificationPosterTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val manager = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val poster = SystemUploadNotificationPoster(app)

    @Before
    fun grant() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun summary(
        running: Int = 1,
        queued: Int = 0,
        total: Long? = 1000L,
    ) = UploadProgressSummary(running, queued, 250L, total)

    @Test
    fun postsOngoingSilentProgressOnLowChannel() {
        poster.show(summary(queued = 2))

        val n = shadowOf(manager).allNotifications.single()
        val channel = manager.getNotificationChannel(UPLOAD_CHANNEL_ID)
        assertEquals(NotificationManager.IMPORTANCE_LOW, channel.importance)
        assertEquals("Uploads", channel.name.toString())
        assertTrue(n.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertTrue(n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
        assertEquals(25, n.extras.getInt(Notification.EXTRA_PROGRESS))
        assertFalse(n.extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE))
        assertEquals("Uploading 1 file", n.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertTrue(
            n.extras
                .getCharSequence(Notification.EXTRA_TEXT)
                .toString()
                .contains("2 waiting"),
        )
        assertEquals(UPLOAD_STALE_MS, n.timeoutAfter)
    }

    @Test
    fun clearRemovesIt() {
        poster.show(summary())
        poster.clear()
        assertEquals(0, shadowOf(manager).allNotifications.size)
    }

    @Test
    fun deniedPermissionPostsNothing() {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        poster.show(summary())
        assertEquals(0, shadowOf(manager).allNotifications.size)
    }
}
