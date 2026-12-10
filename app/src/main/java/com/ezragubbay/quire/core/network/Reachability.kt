package com.ezragubbay.quire.core.network

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.transformLatest

private const val INITIAL_BACKOFF_MS = 2_000L
private const val MAX_BACKOFF_MS = 30_000L

/**
 * Whether the server is reachable, without a forever poll.
 *
 * - Device offline: emits `false` at once and never pings.
 * - Device online (or back online): pings at once. Reachable emits `true` and then stays idle (no timer) until
 *   [failures] signals a failed request or the device connectivity changes.
 * - Unreachable: emits `false` and re-pings after [initialDelayMs], doubling up to [maxDelayMs], until reachable;
 *   success resets the backoff.
 *
 * [failures] must be a buffered hot source (e.g. a conflated channel's flow) so a signal sent while a ping is in
 * flight is not lost. Cancelling the collector cancels any pending ping or backoff delay.
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun reachability(
    deviceOnline: Flow<Boolean>,
    failures: Flow<Unit>,
    ping: suspend () -> Boolean,
    initialDelayMs: Long = INITIAL_BACKOFF_MS,
    maxDelayMs: Long = MAX_BACKOFF_MS,
): Flow<Boolean> =
    deviceOnline
        .distinctUntilChanged()
        .transformLatest { online ->
            if (!online) {
                emit(false)
            } else {
                var backoff = initialDelayMs
                while (true) {
                    val reachable = ping()
                    emit(reachable)
                    if (reachable) {
                        backoff = initialDelayMs
                        failures.first()
                    } else {
                        delay(backoff)
                        backoff = minOf(backoff * 2, maxDelayMs)
                    }
                }
            }
        }.distinctUntilChanged()
