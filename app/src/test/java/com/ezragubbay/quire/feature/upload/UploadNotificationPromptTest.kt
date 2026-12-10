package com.ezragubbay.quire.feature.upload

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UploadNotificationPromptTest {
    private fun ask(
        sdk: Int = 34,
        granted: Boolean = false,
        asked: Boolean = false,
    ) = shouldAskNotificationsOnUpload(sdk, granted, asked)

    @Test fun asksOnTheFirstUpload_onAndroid13Plus_whenMissing() = assertTrue(ask())

    @Test fun asksOnExactlyAndroid13() = assertTrue(ask(sdk = 33))

    @Test fun neverBeforeAndroid13() = assertFalse(ask(sdk = 32))

    @Test fun neverWhenAlreadyGranted() = assertFalse(ask(granted = true))

    @Test fun neverAfterAskedBefore() = assertFalse(ask(asked = true))
}
