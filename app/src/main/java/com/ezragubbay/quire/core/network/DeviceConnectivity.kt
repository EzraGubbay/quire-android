package com.ezragubbay.quire.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import javax.inject.Inject

/** Whether the device has a network with internet capability (says nothing about the Quire server). */
interface DeviceConnectivity {
    val online: Flow<Boolean>
}

/** [DeviceConnectivity] over the default-network callback. Uses INTERNET, not VALIDATED: emulators often lack it. */
class AndroidDeviceConnectivity
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
    ) : DeviceConnectivity {
        override val online: Flow<Boolean> =
            callbackFlow {
                val manager = context.getSystemService(ConnectivityManager::class.java)
                val callback = InternetCallback { trySend(it) }
                trySend(manager.hasInternet(manager.activeNetwork))
                manager.registerDefaultNetworkCallback(callback)
                awaitClose { manager.unregisterNetworkCallback(callback) }
            }.distinctUntilChanged()

        private fun ConnectivityManager.hasInternet(network: Network?): Boolean =
            network != null &&
                getNetworkCapabilities(network)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }

/**
 * Reports internet capability of the default network. `onAvailable` is deliberately not overridden: on API 29+ it
 * is always followed by `onCapabilitiesChanged`, and at that moment the capabilities may not be populated yet, so
 * answering from it could flash a wrong value.
 */
internal class InternetCallback(
    private val send: (Boolean) -> Unit,
) : ConnectivityManager.NetworkCallback() {
    override fun onCapabilitiesChanged(
        network: Network,
        capabilities: NetworkCapabilities,
    ) {
        send(capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET))
    }

    override fun onLost(network: Network) {
        send(false)
    }
}

@Module
@InstallIn(SingletonComponent::class)
internal interface DeviceConnectivityModule {
    @Binds
    fun deviceConnectivity(impl: AndroidDeviceConnectivity): DeviceConnectivity
}
