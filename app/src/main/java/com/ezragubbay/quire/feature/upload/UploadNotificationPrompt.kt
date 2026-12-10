package com.ezragubbay.quire.feature.upload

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
import kotlinx.coroutines.launch

/**
 * Whether starting an upload should ask for `POST_NOTIFICATIONS`: Android 13+, not granted, and we never asked from an
 * upload before.
 */
fun shouldAskNotificationsOnUpload(
    sdkInt: Int,
    granted: Boolean,
    askedBefore: Boolean,
): Boolean = sdkInt >= Build.VERSION_CODES.TIRAMISU && !granted && !askedBefore

/**
 * Returns a function to call right after the user commits to an upload (the picker returned files, or a course was
 * chosen for a share): it asks for the notification permission once per install if the rule allows it. A denial shows
 * no rationale UI; the uploads still run and show in the Uploads list.
 */
@Composable
fun rememberAskNotificationsOnUpload(): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    return {
        scope.launch {
            val store = NotificationPromptStore(context)
            val granted =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                        PackageManager.PERMISSION_GRANTED
                } else {
                    true
                }
            if (shouldAskNotificationsOnUpload(Build.VERSION.SDK_INT, granted, store.uploadPermissionAsked())) {
                store.markUploadPermissionAsked()
                // Shared with the push permission card: it learns a later denial may be a blocked dialog.
                store.markRequested()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    request.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        }
    }
}
