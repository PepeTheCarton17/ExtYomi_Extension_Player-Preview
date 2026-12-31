package eu.kanade.tachiyomi.extension

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ExtensionInitializationTest {

    private fun createScope(scheduler: TestCoroutineScheduler) =
        CoroutineScope(SupervisorJob() + StandardTestDispatcher(scheduler))

    @Test
    fun `start queues the load instead of running it synchronously`() {
        val scheduler = TestCoroutineScheduler()
        val scope = createScope(scheduler)
        try {
            var started = false
            val initialization = ExtensionInitialization(
                scope = scope,
                dispatcher = StandardTestDispatcher(scheduler),
                onFailure = {},
                block = { started = true },
            )

            assertFalse(started)
            initialization.start()
            assertFalse(started)
            assertFalse(initialization.isInitialized.value)

            scheduler.advanceUntilIdle()
            assertTrue(started)
            assertTrue(initialization.isInitialized.value)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `isInitialized waits until the load finishes`() {
        val scheduler = TestCoroutineScheduler()
        val scope = createScope(scheduler)
        try {
            val gate = CompletableDeferred<Unit>()
            val initialization = ExtensionInitialization(
                scope = scope,
                dispatcher = StandardTestDispatcher(scheduler),
                onFailure = {},
                block = { gate.await() },
            )

            initialization.start()
            scheduler.advanceUntilIdle()
            assertFalse(initialization.isInitialized.value)

            gate.complete(Unit)
            scheduler.advanceUntilIdle()
            assertTrue(initialization.isInitialized.value)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `failure is reported and still marks the load as finished`() {
        val scheduler = TestCoroutineScheduler()
        val scope = createScope(scheduler)
        try {
            var failure: Throwable? = null
            val error = IllegalStateException("broken extension")
            val initialization = ExtensionInitialization(
                scope = scope,
                dispatcher = StandardTestDispatcher(scheduler),
                onFailure = { failure = it },
                block = { throw error },
            )

            initialization.start()
            scheduler.advanceUntilIdle()

            assertEquals(error, failure)
            assertTrue(initialization.isInitialized.value)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `waiters stop waiting after the timeout when a load never finishes`() = runBlocking {
        val initialized = MutableStateFlow(false)
        assertFalse(initialized.awaitInitializedOrTimeout(timeoutMillis = 10))
    }

    @Test
    fun `waiters continue as soon as initialization finishes`() = runBlocking {
        val initialized = MutableStateFlow(false)
        launch {
            yield()
            initialized.value = true
        }
        assertTrue(initialized.awaitInitializedOrTimeout(timeoutMillis = 1_000))
    }
}
