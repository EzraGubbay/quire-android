package com.ezragubbay.quire.feature.upload.share

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ShareIntentParserTest {
    private val own = "com.example.quire"

    private fun content(name: String) = Uri.parse("content://docs.example/$name")

    private fun send(
        type: String,
        vararg uris: Uri,
    ) = Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uris.first())

    private fun sendMultiple(
        type: String,
        uris: List<Uri>,
    ) = Intent(Intent.ACTION_SEND_MULTIPLE)
        .setType(type)
        .putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))

    @Test
    fun singleSend() {
        val uri = content("a.pdf")
        assertEquals(listOf(uri), ShareIntentParser.parse(send("application/pdf", uri), own)?.uris)
    }

    @Test
    fun multipleSend() {
        val uris = listOf(content("a.md"), content("b.md"))
        assertEquals(uris, ShareIntentParser.parse(sendMultiple("text/markdown", uris), own)?.uris)
    }

    @Test
    fun clipDataOnly() {
        val uri = content("a.pdf")
        val intent = Intent(Intent.ACTION_SEND).setType("application/pdf")
        intent.clipData = ClipData.newRawUri("shared", uri)
        assertEquals(listOf(uri), ShareIntentParser.parse(intent, own)?.uris)
    }

    @Test
    fun unsupportedTypeIsNull() {
        assertNull(ShareIntentParser.parse(send("image/png", content("a.png")), own))
    }

    @Test
    fun typeWithParametersIsAccepted() {
        val uri = content("a.md")
        assertEquals(listOf(uri), ShareIntentParser.parse(send("text/markdown; charset=utf-8", uri), own)?.uris)
    }

    @Test
    fun fileSchemeIsDropped() {
        assertNull(ShareIntentParser.parse(send("application/pdf", Uri.parse("file:///sdcard/a.pdf")), own))
    }

    @Test
    fun ownAuthorityIsDropped() {
        val mine = Uri.parse("content://$own.fileprovider/x.pdf")
        val theirs = content("b.pdf")
        val result = ShareIntentParser.parse(sendMultiple("application/pdf", listOf(mine, theirs)), own)
        assertEquals(listOf(theirs), result?.uris)
        assertNull(ShareIntentParser.parse(send("application/pdf", mine), own))
    }

    @Test
    fun duplicatesCollapse() {
        val uri = content("a.pdf")
        assertEquals(listOf(uri), ShareIntentParser.parse(sendMultiple("application/pdf", listOf(uri, uri)), own)?.uris)
    }

    @Test
    fun capsAtMaxFiles() {
        val uris = (1..25).map { content("f$it.pdf") }
        assertEquals(
            ShareIntentParser.MAX_FILES,
            ShareIntentParser.parse(sendMultiple("application/pdf", uris), own)?.uris?.size,
        )
    }

    @Test
    fun otherActionAndNullAreNull() {
        val view = Intent(Intent.ACTION_VIEW).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, content("a.pdf"))
        assertNull(ShareIntentParser.parse(view, own))
        assertNull(ShareIntentParser.parse(null, own))
    }

    @Test
    fun ownAuthorityWithAUserIdPrefixIsDropped() {
        val mine = Uri.parse("content://0@$own.fileprovider/x.pdf")
        val theirs = content("a.pdf")

        val result = ShareIntentParser.parse(sendMultiple("application/pdf", listOf(mine, theirs)), own)

        assertEquals(listOf(theirs), result?.uris)
    }
}
