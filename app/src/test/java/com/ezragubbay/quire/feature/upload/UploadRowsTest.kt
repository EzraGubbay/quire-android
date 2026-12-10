package com.ezragubbay.quire.feature.upload

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.ezragubbay.quire.core.designsystem.theme.QuireTheme
import com.ezragubbay.quire.core.upload.UploadItem
import com.ezragubbay.quire.core.upload.UploadTarget
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class UploadRowsTest {
    @get:Rule val rule = createComposeRule()

    private fun item(
        state: UploadItem.State,
        progress: Long = 0,
        size: Long = 100,
    ) = UploadItem("u1", "a.pdf", UploadTarget.DOCUMENT, state, progress, size, null)

    private fun show(item: UploadItem) {
        rule.setContent { QuireTheme { UploadSection(listOf(item), {}, {}, {}) } }
    }

    @Test
    fun uploading_announcesTheStateOnly_andShowsThePercentSeparately() {
        show(item(UploadItem.State.UPLOADING, progress = 42))

        val state = rule.onNodeWithTag("upload-state-running", useUnmergedTree = true)
        state.assertTextEquals("Uploading")
        assertTrue(SemanticsProperties.LiveRegion in state.fetchSemanticsNode().config)

        val percent = rule.onNodeWithTag("upload-progress-percent", useUnmergedTree = true)
        percent.assertTextEquals("42%")
        assertFalse(SemanticsProperties.LiveRegion in percent.fetchSemanticsNode().config)
    }

    @Test
    fun queued_hasNoPercent() {
        show(item(UploadItem.State.QUEUED))

        rule.onNodeWithTag("upload-progress-percent", useUnmergedTree = true).assertDoesNotExist()
    }
}
