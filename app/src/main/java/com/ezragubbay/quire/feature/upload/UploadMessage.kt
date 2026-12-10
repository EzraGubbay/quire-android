package com.ezragubbay.quire.feature.upload

import android.content.Context
import androidx.annotation.StringRes
import com.ezragubbay.quire.R
import com.ezragubbay.quire.core.upload.EnqueueResult
import com.ezragubbay.quire.core.upload.UploadItem
import com.ezragubbay.quire.core.upload.UploadLimits
import com.ezragubbay.quire.core.upload.UploadRejection
import com.ezragubbay.quire.core.upload.UploadTarget
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/** A one-shot note about a pick: a refused file, or a PDF that went to Documents instead of Notes. */
sealed interface UploadMessage {
    data class Rejected(
        val displayName: String,
        val reason: UploadRejection,
        val limitBytes: Long = 0,
    ) : UploadMessage

    data class SavedToDocuments(
        val displayName: String,
    ) : UploadMessage
}

/** The messages an [EnqueueResult] calls for, refusals first. */
fun EnqueueResult.messages(): List<UploadMessage> =
    rejections.map { UploadMessage.Rejected(it.displayName, it.reason, it.limitBytes) } +
        savedToDocuments.map { UploadMessage.SavedToDocuments(it) }

/**
 * Display names of uploads the server routed to Documents: ids seen as [UploadTarget.AUTO] that are later reported as
 * [UploadTarget.DOCUMENT]. Each id emits once; AUTO to NOTE emits nothing, and ids that disappear are forgotten.
 */
fun Flow<List<UploadItem>>.routedToDocuments(): Flow<String> =
    flow {
        val pendingAuto = mutableSetOf<String>()
        collect { items ->
            pendingAuto.retainAll(items.map { it.id }.toSet())
            for (item in items) {
                when (item.target) {
                    UploadTarget.AUTO -> pendingAuto += item.id
                    UploadTarget.DOCUMENT -> if (pendingAuto.remove(item.id)) emit(item.displayName)
                    UploadTarget.NOTE -> pendingAuto.remove(item.id)
                }
            }
        }
    }

@StringRes
internal fun rejectionRes(reason: UploadRejection): Int =
    when (reason) {
        UploadRejection.UNSUPPORTED -> R.string.upload_reject_unsupported
        UploadRejection.NOT_A_PDF -> R.string.upload_reject_not_pdf
        UploadRejection.PDF_TOO_LARGE -> R.string.upload_reject_pdf_large
        UploadRejection.MARKDOWN_TOO_LARGE -> R.string.upload_reject_markdown_large
        UploadRejection.NOT_UTF8 -> R.string.upload_reject_not_utf8
        UploadRejection.EMPTY -> R.string.upload_reject_empty
        UploadRejection.UNREADABLE -> R.string.upload_reject_unreadable
    }

private const val BYTES_PER_MB = 1024L * 1024

/**
 * The cap, in MB (MiB, as the text always said), to show for a too-large [reason]: the one the stager enforced, or the
 * built-in fallback when none was recorded.
 */
internal fun uploadLimitMb(
    reason: UploadRejection,
    limitBytes: Long,
): Int {
    val bytes =
        when {
            limitBytes > 0 -> limitBytes
            reason == UploadRejection.PDF_TOO_LARGE -> UploadLimits.FALLBACK.pdfMaxBytes
            else -> UploadLimits.FALLBACK.markdownMaxBytes
        }
    return (bytes / BYTES_PER_MB).toInt()
}

/** The user-facing sentence for this message. */
fun UploadMessage.text(context: Context): String =
    when (this) {
        is UploadMessage.Rejected ->
            context.getString(rejectionRes(reason), displayName, uploadLimitMb(reason, limitBytes))
        is UploadMessage.SavedToDocuments -> context.getString(R.string.upload_saved_to_documents, displayName)
    }
