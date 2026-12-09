package eu.kanade.tachiyomi.novelplugin.runtime

import android.content.Context
import com.dokar.quickjs.QuickJs
import eu.kanade.tachiyomi.novelplugin.NovelPluginException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withTimeout
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat

/**
 * Runs IReader's self-contained Kotlin/JS source bundle.
 *
 * The bundle exports `IReaderSources` (UMD) with `SourceBridge` and an `initXxx()` per source.
 * `initXxx()` registers the source; `SourceBridge.getPopular/getBookDetails/getChapters/
 * getContentText` then return JSON strings, so the Kotlin side does not need to understand IReader's
 * internal Kotlin/JS models.
 */
internal class IReaderPluginRuntime(
    context: Context,
    private val pluginId: String,
    private val dispatcher: CoroutineDispatcher,
) {
    private val library = NovelPluginLibrary(context, pluginId, siteUrl = "")

    @Volatile var siteUrl: String = ""
        private set

    suspend fun open(
        bundle: String,
        initFunction: String,
        bridgeId: String,
    ): NovelPluginInstance {
        if (bundle.length !in 1..MAX_BUNDLE_CHARS) {
            throw NovelPluginException("IReader bundle is empty or too large")
        }
        if (!INIT_FUNCTION_PATTERN.matches(initFunction)) {
            throw NovelPluginException("Invalid IReader init function")
        }
        if (!BRIDGE_ID_PATTERN.matches(bridgeId)) {
            throw NovelPluginException("Invalid IReader source id")
        }
        val runtime = QuickJs.create(dispatcher)
        runtime.memoryLimit = MAX_MEMORY_BYTES
        runtime.maxStackSize = MAX_STACK_BYTES
        try {
            withTimeout(EVALUATION_TIMEOUT_MS) { library.setup(runtime) }
            withTimeout(EVALUATION_TIMEOUT_MS) {
                runtime.evaluate<Any?>(
                    """
                    (function() {
                        var __module = { exports: {} };
                        (function(module, exports) {
                        $bundle
                        })(__module, __module.exports);
                        globalThis.__extyomiIReader = __module.exports || globalThis.IReaderSources;
                        if (!globalThis.__extyomiIReader) {
                            throw new Error('IReader bundle did not export IReaderSources');
                        }
                        if (typeof globalThis.__extyomiIReader.initializeBundle === 'function') {
                            globalThis.__extyomiIReader.initializeBundle();
                        }
                        var init = globalThis.__extyomiIReader['$initFunction'];
                        if (typeof init !== 'function') {
                            throw new Error('IReader bundle has no $initFunction');
                        }
                        init();
                        if (!globalThis.__extyomiIReader.SourceBridge) {
                            throw new Error('IReader bundle has no SourceBridge');
                        }
                    })();
                    """.trimIndent(),
                    "$pluginId-bundle.js",
                    asModule = false,
                )
            }
            val info = runCatching {
                runtime.evaluate<String?>(
                    "String(globalThis.__extyomiIReader.SourceBridge.getSourceInfo(\"$bridgeId\"))",
                    "$pluginId-source-info.js",
                    asModule = false,
                )
            }.getOrNull()
            Regex("\"baseUrl\"\\s*:\\s*\"([^\"]+)\"")
                .find(info.orEmpty())
                ?.groupValues
                ?.getOrNull(1)
                ?.let {
                    library.updateSiteUrl(it)
                    siteUrl = it.trim().trimEnd('/')
                }
            return NovelPluginInstance(runtime, library)
        } catch (error: Throwable) {
            logger.warn(error)
            runtime.close()
            library.cleanup()
            throw error
        }
    }

    private val logger = object {
        fun warn(error: Throwable) =
            logcat(LogPriority.WARN, error) { "IReader runtime $pluginId failed to start" }
    }

    companion object {
        private const val MAX_BUNDLE_CHARS = 4 * 1024 * 1024
        private const val MAX_MEMORY_BYTES = 128L * 1024 * 1024
        private const val MAX_STACK_BYTES = 4L * 1024 * 1024
        private const val EVALUATION_TIMEOUT_MS = 120_000L
        private val INIT_FUNCTION_PATTERN = Regex("[A-Za-z_][A-Za-z0-9_]*")
        private val BRIDGE_ID_PATTERN = Regex("[A-Za-z0-9._-]{1,128}")
    }
}
