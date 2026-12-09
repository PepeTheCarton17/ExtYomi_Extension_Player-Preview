package eu.kanade.tachiyomi.network

import android.content.Context
import com.dokar.quickjs.QuickJs
import kotlinx.coroutines.Dispatchers
import tachiyomi.core.common.util.lang.withIOContext

/**
 * Util for evaluating JavaScript in sources.
 *
 * Uses quickjs-kt so the app ships a single QuickJS native library. The novel plugin runtime
 * (LNReader-compatible JS plugins) shares the same engine and relies on its async bindings.
 */
@Suppress("UNUSED", "UNCHECKED_CAST")
class JavaScriptEngine(context: Context) {

    /**
     * Evaluate arbitrary JavaScript code and get the result as a primtive type
     * (e.g., String, Int).
     *
     * @since extensions-lib 1.4
     * @param script JavaScript to execute.
     * @return Result of JavaScript code as a primitive type.
     */
    suspend fun <T> evaluate(script: String): T = withIOContext {
        val runtime = QuickJs.create(Dispatchers.IO)
        try {
            runtime.evaluate<Any?>(script, "extension.js", asModule = false) as T
        } finally {
            runtime.close()
        }
    }
}
