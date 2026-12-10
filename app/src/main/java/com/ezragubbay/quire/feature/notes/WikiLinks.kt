package com.ezragubbay.quire.feature.notes

import com.ezragubbay.quire.core.data.note.NoteLink
import com.ezragubbay.quire.core.markdown.outsideCode
import java.net.URLDecoder
import java.net.URLEncoder

/** URL scheme of the in-app destinations [linkWikiTargets] writes; never leaves the app. */
const val WIKI_SCHEME = "quire-wiki:"

/** Same shape as the web app's `extractWikiLinks`: `[[target]]` or `[[target|label]]`. */
private val WIKI_LINK = Regex("""\[\[([^\]|]+)(?:\|([^\]]+))?\]\]""")

/** Link kinds the app can open; any other kind (or none) renders as the plain label. */
private val OPENABLE_KINDS = setOf("note", "document")

/** Where a tapped wiki-link goes. */
sealed interface WikiDestination {
    data class Note(
        val id: String,
    ) : WikiDestination

    /** [page] is the 1-based PDF page from a `#N` anchor, when present. */
    data class File(
        val id: String,
        val page: Int?,
    ) : WikiDestination
}

/**
 * Rewrites `[[target]]` / `[[target|label]]` outside code: a link the server [links] resolved to a note or document
 * becomes a Markdown link to `quire-wiki:<encoded target>`; anything else (unresolved, other kinds) becomes its plain
 * label with the brackets dropped. Pure; no Android dependencies.
 */
fun linkWikiTargets(
    markdown: String,
    links: List<NoteLink>,
): String {
    if (!markdown.contains("[[")) return markdown
    val byTarget = links.reversed().associateBy { it.target }
    return outsideCode(markdown) { prose ->
        WIKI_LINK.replace(prose) { match ->
            val name = match.groupValues[1].trim()
            val label =
                escapeLabel(
                    match.groups[2]
                        ?.value
                        ?.trim()
                        ?.takeIf { it.isNotEmpty() } ?: name,
                )
            val link = byTarget[name]
            if (link?.resolvedId != null && link.kind in OPENABLE_KINDS) {
                "[$label]($WIKI_SCHEME${encode(name)})"
            } else {
                label
            }
        }
    }
}

/** Maps a `quire-wiki:` [url] back to the server-resolved destination, or null when it is not one the app can open. */
fun wikiDestination(
    url: String,
    links: List<NoteLink>,
): WikiDestination? {
    val target = url.takeIf { it.startsWith(WIKI_SCHEME) }?.let { decode(it.removePrefix(WIKI_SCHEME)) }
    val link = links.firstOrNull { it.target == target }
    val id = link?.resolvedId
    return when {
        target == null || id == null -> null
        link.kind == "note" -> WikiDestination.Note(id)
        link.kind == "document" ->
            WikiDestination.File(
                id,
                target.substringAfter('#', "").toIntOrNull()?.takeIf {
                    it >
                        0
                },
            )
        else -> null
    }
}

private fun escapeLabel(label: String): String = label.replace("[", "\\[").replace("]", "\\]")

private fun encode(target: String): String = URLEncoder.encode(target, "UTF-8").replace("+", "%20")

private fun decode(encoded: String): String? =
    try {
        URLDecoder.decode(encoded, "UTF-8")
    } catch (_: IllegalArgumentException) {
        null
    }
