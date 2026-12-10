package com.ezragubbay.quire.feature.notes

import com.ezragubbay.quire.core.data.note.NoteLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WikiLinksTest {
    private val links =
        listOf(
            NoteLink("Lecture 2", "n2", "note"),
            NoteLink("Problem Set 3#4", "d3", "document"),
            NoteLink("Problem Set 3", "d3", "document"),
            NoteLink("Unwritten idea", null, null),
            NoteLink("A source", "s1", "source"),
        )

    @Test
    fun resolvedNoteBecomesALink() {
        assertEquals("See [Lecture 2](quire-wiki:Lecture%202).", linkWikiTargets("See [[Lecture 2]].", links))
    }

    @Test
    fun resolvedDocumentWithAnchorKeepsTheWholeTargetInTheUrl() {
        assertEquals(
            "[Problem Set 3#4](quire-wiki:Problem%20Set%203%234)",
            linkWikiTargets("[[Problem Set 3#4]]", links),
        )
    }

    @Test
    fun labelFormUsesTheLabelText() {
        assertEquals("[the notes](quire-wiki:Lecture%202)", linkWikiTargets("[[Lecture 2|the notes]]", links))
    }

    @Test
    fun unresolvedAndUnopenableKindsRenderAsPlainLabels() {
        assertEquals(
            "Unwritten idea and A source and x",
            linkWikiTargets("[[Unwritten idea]] and [[A source]] and [[Nope|x]]", links),
        )
    }

    @Test
    fun bracketsInLabelsAreEscaped() {
        assertEquals("a \\[b", linkWikiTargets("[[Nope|a [b]]", links))
    }

    @Test
    fun codeIsLeftAlone() {
        val md = "`[[Lecture 2]]`\n\n```\n[[Lecture 2]]\n```"
        assertEquals(md, linkWikiTargets(md, links))
    }

    @Test
    fun duplicateTargetsBothLink() {
        assertEquals(
            "[Lecture 2](quire-wiki:Lecture%202) [Lecture 2](quire-wiki:Lecture%202)",
            linkWikiTargets("[[Lecture 2]] [[Lecture 2]]", links),
        )
    }

    @Test
    fun noWikiSyntaxIsReturnedUntouched() {
        assertEquals("plain [x](y)", linkWikiTargets("plain [x](y)", links))
    }

    @Test
    fun destinationsMapBackToIds() {
        assertEquals(WikiDestination.Note("n2"), wikiDestination("quire-wiki:Lecture%202", links))
        assertEquals(WikiDestination.File("d3", 4), wikiDestination("quire-wiki:Problem%20Set%203%234", links))
        assertEquals(WikiDestination.File("d3", null), wikiDestination("quire-wiki:Problem%20Set%203", links))
    }

    @Test
    fun nonPositiveOrNonNumericAnchorGivesNoPage() {
        val l = listOf(NoteLink("D#0", "d", "document"), NoteLink("D#intro", "d", "document"))
        assertNull((wikiDestination("quire-wiki:D%230", l) as WikiDestination.File).page)
        assertNull((wikiDestination("quire-wiki:D%23intro", l) as WikiDestination.File).page)
    }

    @Test
    fun foreignOrUnknownUrlsAreNotDestinations() {
        assertNull(wikiDestination("https://example.com", links))
        assertNull(wikiDestination("quire-wiki:Nothing", links))
        assertNull(wikiDestination("quire-wiki:Unwritten%20idea", links))
        assertNull(wikiDestination("quire-wiki:A%20source", links))
    }
}
