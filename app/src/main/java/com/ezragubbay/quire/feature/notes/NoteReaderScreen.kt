package com.ezragubbay.quire.feature.notes

import android.content.Context
import android.graphics.Typeface
import android.text.Spanned
import android.util.TypedValue
import android.widget.TextView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.res.ResourcesCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ezragubbay.quire.R
import com.ezragubbay.quire.core.data.note.NoteLink
import com.ezragubbay.quire.core.designsystem.component.ErrorState
import com.ezragubbay.quire.core.designsystem.component.QuirePullToRefresh
import com.ezragubbay.quire.core.markdown.NoteBlock
import io.noties.markwon.AbstractMarkwonPlugin
import io.noties.markwon.LinkResolverDef
import io.noties.markwon.Markwon
import io.noties.markwon.MarkwonConfiguration
import io.noties.markwon.ext.latex.JLatexMathPlugin
import io.noties.markwon.ext.tables.TablePlugin
import io.noties.markwon.inlineparser.MarkwonInlineParserPlugin

const val NOTE_READER_TAG = "screen-note-reader"
const val NOTE_MARKDOWN_TAG = "note-markdown"
const val NOTE_MATH_TAG = "note-math"
const val NOTE_STALE_TAG = "note-saved-copy"

/** Read-only note reader: the note's Markdown rendered block by block (ADR 0002). */
@Composable
fun NoteReaderScreen(
    onBack: () -> Unit,
    onOpenNote: (String) -> Unit,
    onOpenFile: (String, Int?) -> Unit,
    viewModel: NoteReaderViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    NoteReaderContent(
        state,
        onBack,
        onRetry = viewModel::retry,
        onRefresh = viewModel::refresh,
        onOpenNote = onOpenNote,
        onOpenFile = onOpenFile,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NoteReaderContent(
    state: NoteReaderUiState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onRefresh: () -> Unit = onRetry,
    onOpenNote: (String) -> Unit = {},
    onOpenFile: (String, Int?) -> Unit = { _, _ -> },
) {
    Scaffold(
        modifier = Modifier.testTag(NOTE_READER_TAG),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        (state as? NoteReaderUiState.Ready)?.title ?: stringResource(R.string.note_reader_title),
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("note-reader-back")) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.note_reader_back),
                        )
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (state) {
                NoteReaderUiState.Loading ->
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                NoteReaderUiState.Error ->
                    ErrorState(message = stringResource(R.string.note_reader_error), onRetry = onRetry)
                is NoteReaderUiState.Ready ->
                    QuirePullToRefresh(isRefreshing = state.refreshing, onRefresh = onRefresh) {
                        Column(Modifier.fillMaxSize()) {
                            if (state.stale) {
                                Text(
                                    stringResource(R.string.note_reader_saved_copy),
                                    modifier =
                                        Modifier
                                            .padding(horizontal = 16.dp, vertical = 4.dp)
                                            .testTag(NOTE_STALE_TAG),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            NoteBody(state.blocks, state.links, onOpenNote, onOpenFile, Modifier.weight(1f))
                        }
                    }
            }
        }
    }
}

/** The root content column; present only once content is on screen. Layout direction is left to platform BiDi. */
@Composable
private fun NoteBody(
    blocks: List<NoteBlock>,
    links: List<NoteLink>,
    onOpenNote: (String) -> Unit,
    onOpenFile: (String, Int?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val markwon =
        rememberMarkwon { url ->
            when (val destination = wikiDestination(url, links)) {
                is WikiDestination.Note -> onOpenNote(destination.id)
                is WikiDestination.File -> onOpenFile(destination.id, destination.page)
                null -> return@rememberMarkwon false
            }
            true
        }
    Column(
        modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag(NOTE_MARKDOWN_TAG),
    ) {
        blocks.forEach { block ->
            when (block) {
                is NoteBlock.Text -> BlockView(markwon, block.markdown, Modifier.fillMaxWidth())
                is NoteBlock.Math ->
                    BlockView(
                        markwon = markwon,
                        markdown = "$$\n${block.latex}\n$$",
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag(NOTE_MATH_TAG)
                                .semantics { contentDescription = block.latex },
                        description = block.latex,
                    )
            }
        }
    }
}

/** [transform], when set, decorates the rendered [Spanned] (e.g. citation chips); null keeps plain `setMarkdown`. */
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
