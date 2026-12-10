package com.ezragubbay.quire.core.upload

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.text.format.Formatter
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.ezragubbay.quire.MainActivity
import com.ezragubbay.quire.R
import com.ezragubbay.quire.core.database.UploadEntity
import com.ezragubbay.quire.push.notificationsAllowed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

const val UPLOAD_CHANNEL_ID = "uploads"
const val UPLOAD_NOTIFICATION_ID = 7004
const val UPLOAD_THROTTLE_MS = 500L

/** An uploading row not updated for this long is treated as orphaned (worker stopped, process died). */
const val UPLOAD_STALE_MS = 60_000L
private const val PROGRESS_MAX = 100
private const val OPEN_FLAGS =
    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
private const val HEARTBEAT_MS = UPLOAD_STALE_MS / 2

/** Aggregate of the uploads that are actively sending bytes, for the ongoing progress notification. */
data class UploadProgressSummary(
    val running: Int,
    val queued: Int,
    val progressBytes: Long,
    /** Sum of the running sizes, or null when any running upload has an unknown size. */
    val totalBytes: Long?,
) {
    /** Whole percent 0..100, or null (indeterminate) when the total is unknown. */
    val percent: Int?
        get() = totalBytes?.takeIf { it > 0 }?.let { ((progressBytes.coerceAtMost(it) * PROGRESS_MAX) / it).toInt() }
}

/**
 * Null when nothing is actively sending. Only fresh `UPLOADING` rows count: the worker bumps `updatedAt` with every
 * progress write, so a stale one has no worker behind it. `QUEUED` rows are only counted.
 */
fun summarizeUploads(
    rows: List<UploadEntity>,
    now: Long,
    staleMs: Long = UPLOAD_STALE_MS,
): UploadProgressSummary? {
    val running = rows.filter { it.state == UploadEntity.UPLOADING && now - it.updatedAt <= staleMs }
    if (running.isEmpty()) return null
    val known = running.all { it.sizeBytes > 0 }
    return UploadProgressSummary(
        running = running.size,
        queued = rows.count { it.state == UploadEntity.QUEUED },
        progressBytes = running.sumOf { it.progressBytes },
        totalBytes = if (known) running.sumOf { it.sizeBytes } else null,
    )
}

/** Shows or clears the upload progress notification. A seam so the observer is testable without the system. */
interface UploadNotificationPoster {
    fun show(summary: UploadProgressSummary)

    fun clear()
}

/** [UploadNotificationPoster] over the platform notification manager (silent, ongoing, low importance). */
class SystemUploadNotificationPoster(
    private val context: Context,
) : UploadNotificationPoster {
    override fun show(summary: UploadProgressSummary) {
        if (!notificationsAllowed(context)) return
        ensureChannel()
        try {
            NotificationManagerCompat
                .from(
                    context,
                ).notify(UPLOAD_NOTIFICATION_ID, buildUploadNotification(context, summary))
        } catch (_: SecurityException) {
            // Permission revoked between the check and the post.
        }
    }

    override fun clear() {
        try {
            NotificationManagerCompat.from(context).cancel(UPLOAD_NOTIFICATION_ID)
        } catch (_: SecurityException) {
            // Nothing to cancel.
        }
    }

    private fun ensureChannel() {
        val channel =
            NotificationChannel(
                UPLOAD_CHANNEL_ID,
                context.getString(R.string.uploads_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            )
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }
}

internal fun buildUploadNotification(
    context: Context,
    summary: UploadProgressSummary,
): Notification {
    val res = context.resources
    val text =
        buildString {
            summary.totalBytes?.let {
                append(
                    context.getString(
                        R.string.uploads_progress_text,
                        Formatter.formatShortFileSize(context, summary.progressBytes),
                        Formatter.formatShortFileSize(context, it),
                    ),
                )
            }
            if (summary.queued > 0) {
                if (isNotEmpty()) append(" · ")
                append(res.getQuantityString(R.plurals.uploads_progress_queued, summary.queued, summary.queued))
            }
        }
    val open =
        PendingIntent.getActivity(
            context,
            UPLOAD_NOTIFICATION_ID,
            Intent(context, MainActivity::class.java).addFlags(OPEN_FLAGS),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    val percent = summary.percent
    return NotificationCompat
        .Builder(context, UPLOAD_CHANNEL_ID)
        .setSmallIcon(android.R.drawable.stat_sys_upload)
        .setContentTitle(res.getQuantityString(R.plurals.uploads_progress_title, summary.running, summary.running))
        .apply { if (text.isNotEmpty()) setContentText(text) }
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setSilent(true)
        .setCategory(NotificationCompat.CATEGORY_PROGRESS)
        .setProgress(PROGRESS_MAX, percent ?: 0, percent == null)
        // Safety net: if updates stop (worker killed), the notification removes itself.
        .setTimeoutAfter(UPLOAD_STALE_MS)
        .setContentIntent(open)
        .build()
}

/**
 * Observes the uploads table and keeps one summary notification in step with it. A Room observer rather than a
 * foreground service, so it clears itself when rows settle or are removed.
 */
@OptIn(FlowPreview::class)
class UploadProgressNotifier(
    private val rows: Flow<List<UploadEntity>>,
    private val poster: UploadNotificationPoster,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val started = AtomicBoolean(false)

    private class Snapshot(
        val summary: UploadProgressSummary?,
        val bucket: Long,
    )

    /** Idempotent. Clears any leftover from a previous process, then follows the table. */
    fun start() {
        if (!started.compareAndSet(false, true)) return
        poster.clear()
        scope.launch {
            rows
                .map {
                    val now = clock()
                    Snapshot(summarizeUploads(it, now), now / HEARTBEAT_MS)
                }
                // Only what the user can see (counts, whole percent) re-posts; the heartbeat bucket re-posts a live
                // upload at least every HEARTBEAT_MS so the notification's own timeout never removes it early.
                .distinctUntilChangedBy { snap ->
                    snap.summary?.let { s -> listOf(s.running, s.queued, s.percent, snap.bucket) }
                }.map { it.summary }
                .sample(UPLOAD_THROTTLE_MS)
                .collect { if (it == null) poster.clear() else poster.show(it) }
        }
    }
}
