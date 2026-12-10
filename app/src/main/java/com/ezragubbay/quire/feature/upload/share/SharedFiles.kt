package com.ezragubbay.quire.feature.upload.share

import android.content.ClipData
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat

/** Files another app shared to Quire, waiting for a course to be chosen. */
data class SharedFiles(
    val uris: List<Uri>,
)

/** Reads a share intent into [SharedFiles], keeping only what Quire may safely stage and upload. */
object ShareIntentParser {
    val SUPPORTED_TYPES = setOf("application/pdf", "text/markdown", "text/x-markdown")
    const val MAX_FILES = 20

    /**
     * The shared `content` URIs of [intent], or null when it is not a PDF / Markdown share. The activity is exported,
     * so URIs on [ownPackage]'s own authorities (and `file:` URIs) are dropped: another app must not be able to make
     * Quire read and upload its private files.
     */
    fun parse(
        intent: Intent?,
        ownPackage: String,
    ): SharedFiles? {
        val type =
            intent
                ?.type
                ?.substringBefore(';')
                ?.trim()
                ?.lowercase()
        val uris =
            if (intent == null || type !in SUPPORTED_TYPES) {
                emptyList()
            } else {
                when (intent.action) {
                    Intent.ACTION_SEND -> listOfNotNull(streamUri(intent)) + clipUris(intent)
                    Intent.ACTION_SEND_MULTIPLE ->
                        IntentCompat
                            .getParcelableArrayListExtra(
                                intent,
                                Intent.EXTRA_STREAM,
                                Uri::class.java,
                            ).orEmpty() +
                            clipUris(intent)
                    else -> emptyList()
                }
            }
        val kept =
            uris
                .filter { it.scheme == ContentResolver.SCHEME_CONTENT && !isOwn(it, ownPackage) }
                .distinct()
                .take(MAX_FILES)
        return kept.takeIf { it.isNotEmpty() }?.let(::SharedFiles)
    }

    private fun streamUri(intent: Intent): Uri? =
        IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)

    private fun clipUris(intent: Intent): List<Uri> {
        val clip: ClipData = intent.clipData ?: return emptyList()
        return (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
    }

    private fun isOwn(
        uri: Uri,
        ownPackage: String,
    ): Boolean =
        // `content://0@<pkg>.fileprovider/...` names the same provider as a user id prefix; compare the host part.
        uri.authority
            .orEmpty()
            .substringAfterLast('@')
            .startsWith(ownPackage)
}
