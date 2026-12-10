package com.ezragubbay.quire.feature.downloads

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.ezragubbay.quire.push.NotificationPromptStore
import com.ezragubbay.quire.sync.OfflineSettingsStore
import kotlinx.coroutines.launch

/**
 * Whether the first pin should ask for `POST_NOTIFICATIONS`: Android 13+, not granted, the 'N new files downloaded'
 * summary is on, and we never asked from a pin before.
 */
fun shouldAskNotificationsOnPin(
    sdkInt: Int,
    granted: Boolean,
    notifyOn: Boolean,
    askedBefore: Boolean,
): Boolean = sdkInt >= Build.VERSION_CODES.TIRAMISU && !granted && notifyOn && !askedBefore

/**
 * Wraps a pin action: runs [onPin], then asks for the notification permission once if the rule allows it. A denial
 * just leaves the summary silent (no rationale UI).
 */
@Composable
fun rememberPinWithNotificationPrompt(onPin: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    return {
        onPin()
        scope.launch {
            val store = OfflineSettingsStore(context)
            val granted =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                        PackageManager.PERMISSION_GRANTED
                } else {
                    true
                }
            if (shouldAskNotificationsOnPin(
                    Build.VERSION.SDK_INT,
                    granted,
                    store.current().notify,
                    store.pinPermissionAsked(),
                )
            ) {
                store.markPinPermissionAsked()
                // Shared with the push permission card: it learns a later denial may be a blocked dialog.
                NotificationPromptStore(context).markRequested()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    request.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        }
    }
}
