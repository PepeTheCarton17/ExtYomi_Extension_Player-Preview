package eu.kanade.tachiyomi.extension

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal const val EXTENSION_INITIALIZATION_TIMEOUT_MILLIS = 30_000L

/**
 * Runs the initial extension load away from the calling thread and exposes when it has finished.
 *
 * Extension loaders instantiate third-party classes, and some of them block (for example while
 * initializing the system WebView). Doing that inside a manager constructor kept Injekt's singleton
 * lock held, which blocked the main thread and background workers until Android raised an ANR.
 *
 * [start] must be called once after the owner has finished its own initialization so the coroutine
 * never observes half-built fields.
 */
internal class ExtensionInitialization(
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher,
    private val onFailure: (Throwable) -> Unit,
    private val block: suspend () -> Unit,
) {
    private val _isInitialized = MutableStateFlow(false)
    val isInitialized: StateFlow<Boolean> = _isInitialized.asStateFlow()

    fun start() {
        scope.launch(dispatcher) {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                onFailure(e)
            } finally {
                _isInitialized.value = true
            }
        }
    }
}

/**
 * Waits for the initial extension load with a deadline, so a third-party extension that never
 * returns from its constructor cannot leave source-dependent screens and jobs waiting forever.
 * Returns false when the wait timed out; sources can still be published with what is loaded and
 * updated later when the extension flow emits.
 */
internal suspend fun StateFlow<Boolean>.awaitInitializedOrTimeout(
    timeoutMillis: Long = EXTENSION_INITIALIZATION_TIMEOUT_MILLIS,
): Boolean = withTimeoutOrNull(timeoutMillis) { first { it } } == true
