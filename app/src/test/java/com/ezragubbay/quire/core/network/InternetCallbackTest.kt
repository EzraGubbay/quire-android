package com.ezragubbay.quire.core.network

import android.net.Network
import android.net.NetworkCapabilities
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities

@RunWith(RobolectricTestRunner::class)
class InternetCallbackTest {
    private val sent = mutableListOf<Boolean>()
    private val callback = InternetCallback { sent += it }
    private val network: Network = ShadowNetwork.newInstance(1)

    private fun caps(vararg capabilities: Int): NetworkCapabilities {
        val caps = ShadowNetworkCapabilities.newInstance()
        capabilities.forEach { shadowOf(caps).addCapability(it) }
        return caps
    }

    @Test
    fun onAvailable_sendsNothing() {
        callback.onAvailable(network)

        assertEquals(emptyList<Boolean>(), sent)
    }

    @Test
    fun capabilitiesWithInternet_sendTrue() {
        callback.onCapabilitiesChanged(network, caps(NetworkCapabilities.NET_CAPABILITY_INTERNET))

        assertEquals(listOf(true), sent)
    }

    @Test
    fun capabilitiesWithoutInternet_sendFalse() {
        callback.onCapabilitiesChanged(network, caps())

        assertEquals(listOf(false), sent)
    }

    @Test
    fun onLost_sendsFalse() {
        callback.onLost(network)

        assertEquals(listOf(false), sent)
    }
}
