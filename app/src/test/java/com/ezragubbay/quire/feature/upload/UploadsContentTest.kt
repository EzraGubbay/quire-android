package com.ezragubbay.quire.feature.upload

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.ezragubbay.quire.core.designsystem.theme.QuireTheme
import com.ezragubbay.quire.core.upload.UploadItem
import com.ezragubbay.quire.core.upload.UploadTarget
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class UploadsContentTest {
    @get:Rule val rule = createComposeRule()

    private fun item(
        id: String,
        slug: String,
        state: UploadItem.State = UploadItem.State.QUEUED,
    ) = UploadItem(id, "$id.pdf", UploadTarget.DOCUMENT, state, 0, 10, null, slug)

    private val groups =
        listOf(
            UploadGroup("a", "Course A", listOf(item("u1", "a", UploadItem.State.FAILED))),
            UploadGroup("b", "Course B", listOf(item("u2", "b"))),
        )

    private fun show(
        groups: List<UploadGroup>,
        onRetry: (String) -> Unit = {},
        onOpenCourse: (String) -> Unit = {},
    ) {
        rule.setContent { QuireTheme { UploadsContent(groups, {}, onOpenCourse, onRetry, {}, {}) } }
    }

    @Test
    fun empty_showsEmptyState() {
        show(emptyList())
        rule.onNodeWithTag("uploads-empty").assertExists()
    }

    @Test
    fun groupsRenderHeadersAndRows() {
        show(groups)
        rule.onNodeWithTag("upload-group-a").assertExists()
        rule.onNodeWithTag("upload-group-b").assertExists()
        rule.onNodeWithTag("upload-row-u1").assertExists()
        rule.onNodeWithTag("upload-row-u2").assertExists()
        rule.onNodeWithTag("uploads-empty").assertDoesNotExist()
    }

    @Test
    fun retryAndHeaderTapsAreForwarded() {
        val retried = mutableListOf<String>()
        val opened = mutableListOf<String>()
        show(groups, onRetry = { retried += it }, onOpenCourse = { opened += it })

        rule.onNodeWithTag("action-retry-upload").performClick()
        rule.onNodeWithTag("upload-group-b").performClick()

        assertEquals(listOf("u1"), retried)
        assertEquals(listOf("b"), opened)
    }
}
