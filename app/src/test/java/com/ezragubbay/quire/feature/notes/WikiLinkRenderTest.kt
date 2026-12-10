package com.ezragubbay.quire.feature.notes

import android.graphics.Color
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.ezragubbay.quire.core.data.note.NoteLink
import com.ezragubbay.quire.core.markdown.buildMarkwon
import com.ezragubbay.quire.core.network.NoteDetailDto
import com.ezragubbay.quire.core.network.QuireJson
import com.ezragubbay.quire.core.network.VendoredContract
import io.noties.markwon.core.spans.LinkSpan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WikiLinkRenderTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val note = QuireJson.decodeFromString<NoteDetailDto>(VendoredContract.text("getNote.200.json"))
    private val links = note.links.map { NoteLink(it.target, it.resolvedId, it.kind) }

    @Test
    fun resolvedLinksAreTappableAndRouteThroughTheCallback() {
        val tapped = mutableListOf<String>()
        val markwon =
            buildMarkwon(context, Color.BLACK, 42f) {
                tapped += it
                true
            }
        val tv = TextView(context)
        val tail = linkWikiTargets(note.markdown, links).substringAfter("See ")
        markwon.setMarkdown(tv, "See $tail")

        val spans = (tv.text as android.text.Spanned).let { it.getSpans(0, it.length, LinkSpan::class.java) }
        assertEquals(2, spans.size)
        spans.forEach { it.onClick(tv) }

        assertEquals(2, tapped.size)
        val destinations = tapped.map { wikiDestination(it, links) }
        assertTrue(WikiDestination.Note(links[0].resolvedId!!) in destinations)
        assertTrue(WikiDestination.File(links[1].resolvedId!!, 4) in destinations)
        assertTrue(tv.text.toString().contains("Unwritten idea"))
        assertTrue(!tv.text.toString().contains("[["))
    }
}
