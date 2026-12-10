package com.ezragubbay.quire.feature.viewer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ezragubbay.quire.R
import com.ezragubbay.quire.core.download.DownloadState

/**
 * The `download-state-*` indicator for [state]: nothing while idle, a progress ring while running, a check once
 * downloaded and a warning when failed. Shared by the viewer's top bar and the Files tab rows.
 */
@Composable
fun DownloadStateIndicator(
    state: DownloadState,
    modifier: Modifier = Modifier,
) {
    val indicator = DownloadToggle.indicatorFor(state)
    Box(modifier.testTag(indicator.tag), contentAlignment = Alignment.Center) {
        when (indicator) {
            DownloadIndicator.Idle -> Spacer(Modifier.size(20.dp)) // non-zero footprint so the node is displayed
            DownloadIndicator.Running -> {
                val fraction = (state as? DownloadState.Running)?.fraction
                if (fraction != null) {
                    CircularProgressIndicator(progress = { fraction }, modifier = Modifier.size(20.dp))
                } else {
                    CircularProgressIndicator(Modifier.size(20.dp))
                }
            }
            DownloadIndicator.Done ->
                Icon(
                    Icons.Filled.Check,
                    contentDescription = stringResource(R.string.viewer_downloaded),
                )
            DownloadIndicator.Failed ->
                Icon(
                    Icons.Filled.Warning,
                    contentDescription = stringResource(R.string.viewer_download_failed),
                )
        }
    }
}
