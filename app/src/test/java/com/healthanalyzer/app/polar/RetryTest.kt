package com.healthanalyzer.app.polar

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class RetryTest {
    @Test fun firstSuccessIsReturnedWithoutRetrying() = runBlocking {
        var calls = 0
        val result = withRetries(2, 0) { calls++; "done" }
        assertEquals("done", result)
        assertEquals(1, calls)
    }

    @Test fun failureIsTriedAgain() = runBlocking {
        var calls = 0
        val retries = mutableListOf<Int>()
        val result = withRetries(2, 0, onRetry = { retries += it }) {
            calls++
            if (calls == 1) throw IllegalStateException("strap busy")
            "imported"
        }
        assertEquals("imported", result)
        assertEquals(listOf(2), retries)
    }

    @Test fun ownTimeoutIsTriedAgain() = runBlocking {
        var calls = 0
        val result = withRetries(2, 0) {
            calls++
            if (calls == 1) withTimeout(1) { delay(1_000) }
            "imported"
        }
        assertEquals("imported", result)
    }

    @Test fun lastFailureIsThrown() = runBlocking {
        var calls = 0
        try {
            withRetries(2, 0) { calls++; throw IllegalStateException("try $calls") }
            fail("expected a failure")
        } catch (e: IllegalStateException) {
            assertEquals("try 2", e.message)
        }
        assertEquals(2, calls)
    }

    @Test fun cancellationIsNotRetried() = runBlocking {
        var calls = 0
        try {
            withRetries(2, 0) { calls++; throw CancellationException("stopped") }
            fail("expected cancellation")
        } catch (e: CancellationException) {
            assertTrue(e.message == "stopped")
        }
        assertEquals(1, calls)
    }

    @Test fun callersTimeoutIsNotRetried() = runBlocking {
        var calls = 0
        try {
            withTimeout(50) {
                withRetries(3, 0) { calls++; delay(1_000) }
            }
            fail("expected the caller's timeout")
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            // Expected.
        }
        assertEquals(1, calls)
    }
}
