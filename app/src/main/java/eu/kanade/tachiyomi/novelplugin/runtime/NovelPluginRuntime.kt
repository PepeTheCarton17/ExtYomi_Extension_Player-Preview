/*
 * Adapted from Hayai (https://github.com/HayaiApp/hayai, Apache-2.0) and LNReader
 * (https://github.com/LNReader/lnreader, MIT).
 */
package eu.kanade.tachiyomi.novelplugin.runtime

import android.content.Context
import com.dokar.quickjs.QuickJs
import eu.kanade.tachiyomi.novelplugin.NovelPluginException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withTimeout

internal class NovelPluginRuntime(
    context: Context,
    private val pluginId: String,
    private val siteUrl: String,
    private val dispatcher: CoroutineDispatcher,
) {
    private val library = NovelPluginLibrary(context, pluginId, siteUrl)

    suspend fun open(code: String): NovelPluginInstance {
        requireCodeSize(code)
        val runtime = QuickJs.create(dispatcher)
        // Bound each plugin VM: a malicious or buggy plugin must not take the whole app down.
        runtime.memoryLimit = MAX_MEMORY_BYTES
        runtime.maxStackSize = MAX_STACK_BYTES
        try {
            withTimeout(EVALUATION_TIMEOUT_MS) { library.setup(runtime) }
            withTimeout(EVALUATION_TIMEOUT_MS) {
                runtime.evaluate<Any?>(sanitize(code), "$pluginId.js", asModule = false)
            }
            withTimeout(EVALUATION_TIMEOUT_MS) {
                runtime.evaluate<Any?>(
                    """
                    globalThis.__extyomiPluginClass =
                        (typeof exports !== 'undefined' && exports.default) ||
                        (typeof module !== 'undefined' && module.exports && (module.exports.default || module.exports));
                    if (!globalThis.__extyomiPluginClass) throw new Error('Plugin has no default export');
                    globalThis.plugin = typeof globalThis.__extyomiPluginClass === 'function'
                        ? new globalThis.__extyomiPluginClass()
                        : globalThis.__extyomiPluginClass;
                    if (!globalThis.plugin) throw new Error('Plugin could not be instantiated');
                    """.trimIndent(),
                    "extyomi-plugin-loader.js",
                    asModule = false,
                )
            }
            return NovelPluginInstance(runtime, library)
        } catch (error: Throwable) {
            runtime.close()
            library.cleanup()
            throw error
        }
    }

    private fun requireCodeSize(code: String) {
        if (code.length !in 1..MAX_CODE_CHARS) {
            throw NovelPluginException("Plugin $pluginId code is empty or exceeds the 8 MB limit")
        }
    }

    private fun sanitize(code: String): String =
        code
            .removePrefix("\uFEFF")
            .replace("\u0000", "")
            .replace(Regex("[\u0001-\u0008\u000B\u000C\u000E-\u001F]"), "")
            .replace("\r\n", "\n")
            .replace('\r', '\n')

    companion object {
        private const val MAX_CODE_CHARS = 8 * 1024 * 1024
        private const val MAX_MEMORY_BYTES = 64L * 1024 * 1024
        private const val MAX_STACK_BYTES = 4L * 1024 * 1024
        private const val EVALUATION_TIMEOUT_MS = 60_000L
    }
}

internal class NovelPluginInstance(
    private val runtime: QuickJs,
    private val library: NovelPluginLibrary,
) : AutoCloseable {
    suspend fun evaluate(script: String): Any? =
        withTimeout(60_000L) {
            runtime.evaluate<Any?>(script, "extyomi-plugin-call.js", asModule = false)
        }

    suspend fun execute(script: String): Any? = evaluate(script)

    override fun close() {
        runtime.close()
        library.cleanup()
    }
}
