package com.ezragubbay.quire.feature.courses.files

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.ezragubbay.quire.core.data.course.CourseFile
import com.ezragubbay.quire.core.designsystem.theme.FileType
import com.ezragubbay.quire.core.designsystem.theme.QuireTheme
import com.ezragubbay.quire.core.designsystem.theme.ThemeMode
import com.ezragubbay.quire.core.download.DownloadState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FilesTabTest {
    @get:Rule val rule = createComposeRule()

    private fun file(id: String) =
        CourseFile(
            fileId = id,
            courseSlug = "signals",
            title = "File $id",
            type = FileType.LECTURE,
            sessionNumber = 1,
            sessionTitle = null,
            folder = null,
            pageCount = 10,
            sizeBytes = 100L,
            hasPdf = true,
            hasOriginal = false,
            hasMarkdown = false,
            updatedAt = "2026-11-01T00:00:00Z",
        )

    private fun show(downloads: Map<String, DownloadState>) {
        val files = listOf(file("f1"), file("f2"), file("f3"))
        rule.setContent {
            QuireTheme(ThemeMode.Light) {
                FilesTab(
                    view = buildFilesView(files, emptySet(), FileSort.COURSE_ORDER),
                    noFiles = false,
                    onToggleType = {},
                    onSelectSort = {},
                    onOpenFile = {},
                    downloads = downloads,
                )
            }
        }
    }

    private fun indicator(
        tag: String,
        fileId: String,
    ) = rule.onNode(hasTestTag(tag) and hasAnyAncestor(hasTestTag("file-row-$fileId")), useUnmergedTree = true)

    @Test
    fun rowsShowTheirDownloadState() {
        show(mapOf("f1" to DownloadState.Done("/x", 1), "f3" to DownloadState.Running(1, 4)))

        rule.onNodeWithTag("file-row-f1").assertExists()
        indicator("download-state-done", "f1").assertExists()
        indicator("download-state-idle", "f1").assertDoesNotExist()
        indicator("download-state-idle", "f2").assertExists()
        indicator("download-state-running", "f3").assertExists()
    }
}
