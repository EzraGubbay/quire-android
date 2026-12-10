package com.ezragubbay.quire.feature.viewer.pdf

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import com.ezragubbay.quire.core.designsystem.theme.QuireTheme
import com.ezragubbay.quire.core.designsystem.theme.ThemeMode
import com.ezragubbay.quire.core.download.DownloadState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ViewerDownloadActionsTest {
    @get:Rule val rule = createComposeRule()

    private fun show(state: DownloadState) {
        rule.setContent { QuireTheme(ThemeMode.Light) { DownloadActions(state, onToggle = {}) } }
    }

    private fun inActions(tag: String) =
        rule.onNode(hasTestTag(tag) and hasAnyAncestor(hasTestTag("viewer-download-actions")), useUnmergedTree = true)

    @Test
    fun idleIndicatorAndToggleSitUnderTheActionsContainer() {
        show(DownloadState.Idle)

        inActions("download-state-idle").assertExists()
        inActions("viewer-download-toggle").assertExists()
    }

    @Test
    fun doneIndicatorSitsUnderTheActionsContainer() {
        show(DownloadState.Done("/x", 1))

        inActions("download-state-done").assertExists()
        inActions("viewer-download-toggle").assertExists()
    }
}
