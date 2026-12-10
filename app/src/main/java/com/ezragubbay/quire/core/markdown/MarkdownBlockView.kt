package com.ezragubbay.quire.core.markdown

import android.content.Context
import android.graphics.Typeface
import android.text.Spanned
import android.util.TypedValue
import android.widget.TextView
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.res.ResourcesCompat
import com.ezragubbay.quire.R
import io.noties.markwon.AbstractMarkwonPlugin
import io.noties.markwon.LinkResolverDef
import io.noties.markwon.Markwon
import io.noties.markwon.MarkwonConfiguration
import io.noties.markwon.ext.latex.JLatexMathPlugin
import io.noties.markwon.ext.tables.TablePlugin
import io.noties.markwon.inlineparser.MarkwonInlineParserPlugin

/** URL scheme of the in-app destinations `linkWikiTargets` writes; never leaves the app. */
const val WIKI_SCHEME = "quire-wiki:"

/**
 * Shared Markwon block renderer: the notes reader and chat answers both render each [NoteBlock] through this view with
 * one [rememberMarkwon] instance, so neither feature owns the other's renderer.
 *
 * [transform], when set, decorates the rendered [Spanned] (e.g. citation chips); null keeps plain `setMarkdown`.
 */
@Composable
internal fun BlockView(
    markwon: Markwon,
    markdown: String,
    modifier: Modifier,
    description: String? = null,
    transform: ((Spanned) -> Spanned)? = null,
) {
    val color = MaterialTheme.colorScheme.onSurface.toArgb()
    val body = MaterialTheme.typography.bodyLarge
    val textSizeSp = body.fontSize.value
    val lineHeightPx = with(LocalDensity.current) { body.lineHeight.toPx() }
    val typeface = rememberReadingTypeface()
    AndroidView(
        modifier = modifier,
        factory = { ctx -> TextView(ctx) },
        update = { tv ->
            tv.setTextColor(color)
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp)
            tv.setLineSpacing(0f, 1f)
            tv.minHeight = 0
            if (lineHeightPx > 0f) tv.setLineHeight(lineHeightPx.toInt())
            typeface?.let { tv.typeface = it }
            if (description != null) tv.contentDescription = description
            if (transform == null) {
                markwon.setMarkdown(tv, markdown)
            } else {
                // Same as setMarkdown (plugin before/afterSetText still run), plus a decorate hook.
                markwon.setParsedMarkdown(tv, transform(markwon.toMarkdown(markdown)))
            }
        },
    )
}

/** Markwon with JLaTeXMath (block + inline) coloured by the theme's `onSurface`; rebuilt on theme or density change. */
@Composable
internal fun rememberMarkwon(onLink: ((String) -> Boolean)? = null): Markwon {
    val context = LocalContext.current
    val currentOnLink = onLink?.let { rememberUpdatedState(it) }
    val color = MaterialTheme.colorScheme.onSurface.toArgb()
    val textPx =
        with(LocalDensity.current) {
            MaterialTheme.typography.bodyLarge.fontSize
                .toPx()
        }
    return remember(context, color, textPx, currentOnLink != null) {
        buildMarkwon(context, color, textPx, currentOnLink?.let { state -> { url: String -> state.value(url) } })
    }
}

internal fun buildMarkwon(
    context: Context,
    color: Int,
    textPx: Float,
    onLink: ((String) -> Boolean)? = null,
): Markwon =
    Markwon
        .builder(context)
        .usePlugin(MarkwonInlineParserPlugin.create())
        .usePlugin(TablePlugin.create(context))
        .apply { if (onLink != null) usePlugin(WikiLinkPlugin(onLink)) }
        .usePlugin(
            JLatexMathPlugin.create(textPx) { builder ->
                builder.inlinesEnabled(true)
                builder.theme().textColor(color)
            },
        ).build()

/** Routes `quire-wiki:` links to [onLink]; whatever it declines, and every other link, goes to the default resolver. */
private class WikiLinkPlugin(
    private val onLink: (String) -> Boolean,
) : AbstractMarkwonPlugin() {
    override fun configureConfiguration(builder: MarkwonConfiguration.Builder) {
        val default = LinkResolverDef()
        builder.linkResolver { view, link ->
            if (!(link.startsWith(WIKI_SCHEME) && onLink(link))) default.resolve(view, link)
        }
    }
}

@Composable
private fun rememberReadingTypeface(): Typeface? {
    val context = LocalContext.current
    return remember(context) { ResourcesCompat.getFont(context, R.font.literata) }
}
