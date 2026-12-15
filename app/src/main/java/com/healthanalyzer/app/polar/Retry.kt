package com.healthanalyzer.app.polar

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/**
 * Runs [block] up to [attempts] times, waiting [delayMs] (after [onRetry]) between tries, and
 * returns its first result. A failure (a timeout included) leads to another try; the last
 * try's failure is thrown. Cancelling the caller stops it at once. Pure JVM.
 */
internal suspend fun <T> withRetries(
    attempts: Int,
    delayMs: Long,
    onRetry: suspend (nextAttempt: Int) -> Unit = {},
    block: suspend () -> T,
): T {
    require(attempts >= 1)
    for (attempt in 1 until attempts) {
        try {
            return block()
        } catch (e: TimeoutCancellationException) {
            // The block's own timeout is retried; one around the caller (it is cancelled too) is not.
            currentCoroutineContext().ensureActive()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Tried again below.
        }
        onRetry(attempt + 1)
        delay(delayMs)
    }
    return block()
}
