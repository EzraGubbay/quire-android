package com.ezragubbay.quire.feature.upload.share

import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.ezragubbay.quire.core.data.course.Course
import com.ezragubbay.quire.core.designsystem.theme.QuireTheme
import com.ezragubbay.quire.core.upload.UploadRejection
import com.ezragubbay.quire.feature.upload.UploadMessage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ShareSheetContentTest {
    @get:Rule val rule = createComposeRule()

    private fun course(slug: String) =
        Course(slug, "id-$slug", "Course $slug", "0001", "Winter 2026", 20261, "lecture", 0)

    private fun show(
        state: ShareUiState,
        onChoose: (String) -> Unit = {},
        onFinish: () -> Unit = {},
    ) {
        rule.setContent { QuireTheme { ShareSheetContent(state, onChoose, onFinish, {}) } }
    }

    @Test
    fun picking_listsCourses_andTapChooses() {
        val chosen = mutableListOf<String>()
        show(ShareUiState.Picking(2, listOf(course("a"), course("b")), loading = false), onChoose = { chosen += it })

        rule.onNodeWithTag("share-title").assertTextContains("Upload 2 files to", substring = true)
        rule.onNodeWithTag("share-course-a").assertExists()
        rule.onNodeWithTag("share-course-b").performClick()
        assertEquals(listOf("b"), chosen)
    }

    @Test
    fun picking_singleFileTitle() {
        show(ShareUiState.Picking(1, listOf(course("a")), loading = false))
        rule.onNodeWithTag("share-title").assertTextContains("Upload 1 file to", substring = true)
    }

    @Test
    fun picking_loadingAndEmptyStates() {
        show(ShareUiState.Picking(1, emptyList(), loading = true))
        rule.onNodeWithTag("share-courses-loading").assertExists()
        rule.onNodeWithTag("share-courses-empty").assertDoesNotExist()
    }

    @Test
    fun picking_empty() {
        show(ShareUiState.Picking(1, emptyList(), loading = false))
        rule.onNodeWithTag("share-courses-empty").assertExists()
    }

    @Test
    fun preparing_showsProgress() {
        show(ShareUiState.Preparing)
        rule.onNodeWithTag("share-preparing").assertExists()
    }

    @Test
    fun result_namesRefusal_andDoneFinishes() {
        var finished = 0
        show(
            ShareUiState.Result(listOf(UploadMessage.Rejected("a.png", UploadRejection.UNSUPPORTED)), "a"),
            onFinish = { finished++ },
        )

        rule.onNodeWithTag("share-result").assertExists()
        rule.onNodeWithText("a.png: only PDF or Markdown files can be uploaded").assertExists()
        rule.onNodeWithTag("share-done").performClick()
        assertEquals(1, finished)
    }
}
