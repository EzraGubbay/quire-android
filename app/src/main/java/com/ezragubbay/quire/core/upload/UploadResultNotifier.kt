package com.ezragubbay.quire.core.upload

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.ezragubbay.quire.MainActivity
import com.ezragubbay.quire.R
import com.ezragubbay.quire.push.PushTarget
import com.ezragubbay.quire.push.notificationsAllowed

const val UPLOAD_RESULT_CHANNEL_ID = "upload_results"
const val UPLOAD_RESULT_NOTIFICATION_ID = 7005
private const val OPEN_FLAGS =
    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP

/** How an upload ended for good: done (with what it created) or failed (with why). */
data class UploadOutcome(
    val courseSlug: String,
    val displayName: String,
    val format: UploadFormat,
    val success: Boolean,
    val fileId: String? = null,
    val noteId: String? = null,
    val error: String? = null,
)

/**
 * Posts one notification when an upload is done or has finally failed. Tapping it opens the new note, the new PDF, or
 * otherwise the course (where a failed row has Retry). A Markdown document is not opened directly: the viewer shows
 * PDFs only.
 */
class UploadResultNotifier(
    private val context: Context,
    private val courseName: suspend (courseSlug: String) -> String?,
) {
    suspend fun post(outcome: UploadOutcome) {
        if (!notificationsAllowed(context)) return
        val course = courseName(outcome.courseSlug) ?: outcome.courseSlug
        ensureChannel()
        val intent =
            Intent(context, MainActivity::class.java)
                .setAction(PushTarget.ACTION_OPEN_FROM_PUSH)
                .addFlags(OPEN_FLAGS)
        target(outcome).extras(PushTarget.TYPE_UPLOAD).forEach { (key, value) -> intent.putExtra(key, value) }
        val tag = "upload:${outcome.courseSlug}${outcome.displayName}"
        val text =
            if (outcome.success) {
                context.getString(R.string.upload_result_done, course)
            } else {
                context.getString(R.string.upload_result_failed, outcome.error.orEmpty())
            }
        val tap =
            PendingIntent.getActivity(
                context,
                tag.hashCode(),
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val notification =
            NotificationCompat
                .Builder(context, UPLOAD_RESULT_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_quire)
                .setContentTitle(outcome.displayName)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(tap)
                .setAutoCancel(true)
                .build()
        try {
            NotificationManagerCompat.from(context).notify(tag, UPLOAD_RESULT_NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
            // Permission revoked between the check and the post.
        }
    }

    private fun target(outcome: UploadOutcome): PushTarget =
        when {
            !outcome.success -> PushTarget.Course(outcome.courseSlug)
            outcome.noteId != null -> PushTarget.Note(outcome.courseSlug, outcome.noteId)
            outcome.fileId != null && outcome.format == UploadFormat.PDF ->
                PushTarget.File(
                    outcome.courseSlug,
                    outcome.fileId,
                )
            else -> PushTarget.Course(outcome.courseSlug)
        }

    private fun ensureChannel() {
        val channel =
            NotificationChannel(
                UPLOAD_RESULT_CHANNEL_ID,
                context.getString(R.string.upload_results_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            )
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }
}
