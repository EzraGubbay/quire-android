package com.ezragubbay.quire.feature.upload.share

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ezragubbay.quire.R
import com.ezragubbay.quire.core.data.course.Course
import com.ezragubbay.quire.core.designsystem.theme.QuireTheme
import com.ezragubbay.quire.feature.upload.rememberAskNotificationsOnUpload
import com.ezragubbay.quire.feature.upload.text

/** Shows the share sheet over the signed-in shell while a share is pending, and opens the chosen course. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareHost(
    viewModel: ShareViewModel,
    onOpenCourse: (String) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val askNotifications = rememberAskNotificationsOnUpload()
    LaunchedEffect(viewModel) { viewModel.openCourse.collect(onOpenCourse) }
    LaunchedEffect(viewModel) { viewModel.uploadStarted.collect { askNotifications() } }
    if (state == ShareUiState.Hidden) return
    LaunchedEffect(Unit) { viewModel.onSheetShown() }
    ModalBottomSheet(onDismissRequest = viewModel::dismiss) {
        ShareSheetContent(
            state,
            onChoose = viewModel::choose,
            onFinish = viewModel::finish,
            onCancel = viewModel::dismiss,
        )
    }
}

/** The sheet's body, stateless so it renders in tests without a bottom sheet. */
@Composable
fun ShareSheetContent(
    state: ShareUiState,
    onChoose: (String) -> Unit,
    onFinish: () -> Unit,
    onCancel: () -> Unit,
) {
    val spacing = QuireTheme.spacing
    Column(
        Modifier
            .fillMaxWidth()
            .testTag("share-sheet")
            .padding(horizontal = spacing.md)
            .padding(bottom = spacing.lg),
        verticalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        when (state) {
            ShareUiState.Hidden -> Unit
            is ShareUiState.Picking -> Picking(state, onChoose, onCancel)
            ShareUiState.Preparing -> {
                CircularProgressIndicator(Modifier.testTag("share-preparing"))
                Text(stringResource(R.string.share_preparing))
            }
            is ShareUiState.Result -> Result(state, onFinish)
        }
    }
}

@Composable
private fun ColumnScope.Picking(
    state: ShareUiState.Picking,
    onChoose: (String) -> Unit,
    onCancel: () -> Unit,
) {
    Text(
        pluralStringResource(R.plurals.share_title, state.fileCount, state.fileCount),
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.testTag("share-title"),
    )
    when {
        state.courses.isNotEmpty() ->
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                state.courses.forEach { CourseRow(it, onChoose) }
            }
        state.loading ->
            Text(stringResource(R.string.share_courses_loading), Modifier.testTag("share-courses-loading"))
        else -> Text(stringResource(R.string.share_courses_empty), Modifier.testTag("share-courses-empty"))
    }
    TextButton(onClick = onCancel, modifier = Modifier.testTag("share-cancel")) {
        Text(stringResource(R.string.share_cancel))
    }
}

@Composable
private fun CourseRow(
    course: Course,
    onChoose: (String) -> Unit,
) {
    val detail = listOfNotNull(course.code, course.semester).joinToString(" · ")
    Column(
        Modifier
            .fillMaxWidth()
            .clickable { onChoose(course.slug) }
            .padding(vertical = QuireTheme.spacing.sm)
            .testTag("share-course-${course.slug}"),
    ) {
        Text(course.name, style = MaterialTheme.typography.bodyLarge)
        if (detail.isNotEmpty()) {
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Result(
    state: ShareUiState.Result,
    onFinish: () -> Unit,
) {
    val context = LocalContext.current
    Column(Modifier.testTag("share-result"), verticalArrangement = Arrangement.spacedBy(QuireTheme.spacing.xs)) {
        Text(stringResource(R.string.share_result_title), style = MaterialTheme.typography.titleLarge)
        state.messages.forEach { Text(it.text(context)) }
    }
    TextButton(onClick = onFinish, modifier = Modifier.testTag("share-done")) {
        Text(stringResource(R.string.share_done))
    }
}
