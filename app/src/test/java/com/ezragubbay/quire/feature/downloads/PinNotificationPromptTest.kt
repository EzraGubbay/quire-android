package com.ezragubbay.quire.feature.downloads

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PinNotificationPromptTest {
    private fun ask(
        sdk: Int = 34,
        granted: Boolean = false,
        notify: Boolean = true,
        asked: Boolean = false,
    ) = shouldAskNotificationsOnPin(sdk, granted, notify, asked)

    @Test fun asksOnTheFirstPin_onAndroid13Plus_whenMissing() = assertTrue(ask())

    @Test fun asksOnExactlyAndroid13() = assertTrue(ask(sdk = 33))

    @Test fun neverBeforeAndroid13() = assertFalse(ask(sdk = 32))

    @Test fun neverWhenAlreadyGranted() = assertFalse(ask(granted = true))

    @Test fun neverWhenTheSummaryIsOff() = assertFalse(ask(notify = false))

    @Test fun neverAfterAskedBefore() = assertFalse(ask(asked = true))
}
