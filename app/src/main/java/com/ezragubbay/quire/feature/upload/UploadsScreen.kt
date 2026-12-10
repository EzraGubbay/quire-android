package com.ezragubbay.quire.feature.upload

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ezragubbay.quire.R
import com.ezragubbay.quire.core.designsystem.component.QuireTopBar
import com.ezragubbay.quire.core.designsystem.theme.QuireTheme

/** Every pending and failed upload across courses, with Retry / Cancel / Dismiss. */
@Composable
fun UploadsScreen(
    onBack: () -> Unit,
    onOpenCourse: (String) -> Unit,
    viewModel: UploadsViewModel = hiltViewModel(),
) {
    val groups by viewModel.state.collectAsStateWithLifecycle()
    UploadsContent(
        groups = groups,
        onBack = onBack,
        onOpenCourse = onOpenCourse,
        onRetry = viewModel::retry,
        onCancel = viewModel::cancel,
        onDismiss = viewModel::dismiss,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UploadsContent(
    groups: List<UploadGroup>,
    onBack: () -> Unit,
    onOpenCourse: (String) -> Unit,
    onRetry: (String) -> Unit,
    onCancel: (String) -> Unit,
    onDismiss: (String) -> Unit,
) {
    val spacing = QuireTheme.spacing
    Scaffold(
        modifier = Modifier.fillMaxSize().testTag("screen-uploads"),
        topBar = { QuireTopBar(title = stringResource(R.string.uploads_title), onBack = onBack) },
    ) { padding ->
        if (groups.isEmpty()) {
            Box(Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    stringResource(R.string.uploads_empty),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("uploads-empty"),
                )
            }
        } else {
            LazyColumn(
                Modifier.padding(padding).fillMaxSize(),
                contentPadding = PaddingValues(horizontal = spacing.md, vertical = spacing.sm),
                verticalArrangement = Arrangement.spacedBy(spacing.sm),
            ) {
                groups.forEach { group ->
                    item(key = "group-${group.courseSlug}") {
                        Text(
                            group.courseName,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { onOpenCourse(group.courseSlug) }
                                    .padding(vertical = spacing.sm)
                                    .testTag("upload-group-${group.courseSlug}"),
                        )
                    }
                    items(group.items, key = { it.id }) { UploadRow(it, onRetry, onCancel, onDismiss) }
                }
            }
        }
    }
}
