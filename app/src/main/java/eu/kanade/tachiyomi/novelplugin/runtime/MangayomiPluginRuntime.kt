package eu.kanade.tachiyomi.novelplugin.runtime

import android.content.Context
import com.dokar.quickjs.QuickJs
import eu.kanade.tachiyomi.novelplugin.NovelPluginException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withTimeout

/**
 * Runs Mangayomi JavaScript extensions (`MProvider` + `Client` + `Document`).
 *
 * The fetch/cheerio/timer bindings come from [NovelPluginLibrary]; this class only evaluates the
 * Mangayomi compatibility shim before the extension and instantiates its `DefaultExtension`.
 */
internal class MangayomiPluginRuntime(
    context: Context,
    private val pluginId: String,
    private val siteUrl: String,
    private val dispatcher: CoroutineDispatcher,
) {
    private val library = NovelPluginLibrary(context, pluginId, siteUrl)

    suspend fun open(code: String, sourceJson: String): NovelPluginInstance {
        requireCodeSize(code)
        val runtime = QuickJs.create(dispatcher)
        runtime.memoryLimit = MAX_MEMORY_BYTES
        runtime.maxStackSize = MAX_STACK_BYTES
        try {
            withTimeout(EVALUATION_TIMEOUT_MS) { library.setup(runtime) }
            withTimeout(EVALUATION_TIMEOUT_MS) {
                runtime.evaluate<Any?>(MANGAYOMI_SHIM, "mangayomi-runtime.js", asModule = false)
            }
            withTimeout(EVALUATION_TIMEOUT_MS) {
                runtime.evaluate<Any?>(sanitize(code), "$pluginId.js", asModule = false)
            }
            withTimeout(EVALUATION_TIMEOUT_MS) {
                runtime.evaluate<Any?>(
                    """
                    globalThis.__extyomiMangayomiSource = $sourceJson;
                    if (typeof DefaultExtension !== 'function') {
                        throw new Error('Mangayomi extension has no DefaultExtension class');
                    }
                    globalThis.plugin = new DefaultExtension();
                    globalThis.plugin.source = globalThis.__extyomiMangayomiSource;
                    if (!globalThis.plugin) throw new Error('Mangayomi extension could not be instantiated');
                    """.trimIndent(),
                    "extyomi-mangayomi-loader.js",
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

        /**
         * Compatibility layer understood by Mangayomi extensions. `Document` is built on the same
         * cheerio bundle LNReader plugins use, so parsing stays CSS-selector compatible.
         */
        private val MANGAYOMI_SHIM = """
            (function() {
                var cheerio = require('cheerio');

                function MgElement($, node) {
                    this.$ = $;
                    this.node = node;
                }
                Object.defineProperty(MgElement.prototype, 'text', {
                    get: function() { return this.$(this.node).text(); }
                });
                Object.defineProperty(MgElement.prototype, 'innerHtml', {
                    get: function() { return this.$(this.node).html() || ''; }
                });
                Object.defineProperty(MgElement.prototype, 'outerHtml', {
                    get: function() { return this.$.html(this.node) || ''; }
                });
                Object.defineProperty(MgElement.prototype, 'getHref', {
                    get: function() { return this.$(this.node).attr('href') || ''; }
                });
                Object.defineProperty(MgElement.prototype, 'getSrc', {
                    get: function() {
                        var el = this.$(this.node);
                        return el.attr('src') || el.attr('data-src') || el.attr('data-lazy-src') || '';
                    }
                });
                MgElement.prototype.attr = function(name) {
                    var value = this.$(this.node).attr(name);
                    return value === undefined ? null : value;
                };
                MgElement.prototype.hasAttr = function(name) {
                    return this.$(this.node).attr(name) !== undefined;
                };
                MgElement.prototype.select = function(selector) {
                    var $ = this.$;
                    return $(this.node).find(selector).toArray().map(function(node) {
                        return new MgElement($, node);
                    });
                };
                MgElement.prototype.selectFirst = function(selector) {
                    var found = this.$(this.node).find(selector).first();
                    return found.length ? new MgElement(this.$, found.get(0)) : null;
                };

                function Document(input) {
                    if (input instanceof MgElement) input = input.outerHtml;
                    this.$ = cheerio.load(typeof input === 'string' ? input : String(input || ''));
                }
                Document.prototype.select = function(selector) {
                    var $ = this.$;
                    return $(selector).toArray().map(function(node) {
                        return new MgElement($, node);
                    });
                };
                Document.prototype.selectFirst = function(selector) {
                    var found = this.$(selector).first();
                    return found.length ? new MgElement(this.$, found.get(0)) : null;
                };

                function Client() {}
                Client.prototype._request = async function(method, url, headers, body) {
                    var init = { method: method, headers: headers || {} };
                    if (body !== undefined && body !== null) {
                        if (typeof body === 'string') {
                            init.body = body;
                        } else {
                            var parts = [];
                            for (var key in body) {
                                if (Object.prototype.hasOwnProperty.call(body, key)) {
                                    parts.push(encodeURIComponent(key) + '=' + encodeURIComponent(body[key]));
                                }
                            }
                            init.body = parts.join('&');
                            var hasContentType = false;
                            for (var h in init.headers) {
                                if (h.toLowerCase() === 'content-type') hasContentType = true;
                            }
                            if (!hasContentType) {
                                init.headers['Content-Type'] = 'application/x-www-form-urlencoded; charset=UTF-8';
                            }
                        }
                    }
                    var response = await fetch(url, init);
                    var text = await response.text();
                    return {
                        body: text,
                        statusCode: response.status,
                        status: response.status,
                        headers: response.headers
                    };
                };
                Client.prototype.get = function(url, headers) {
                    return this._request('GET', url, headers);
                };
                Client.prototype.post = function(url, headers, body) {
                    return this._request('POST', url, headers, body);
                };
                Client.prototype.head = function(url, headers) {
                    return this._request('HEAD', url, headers);
                };

                function MProvider() {}
                Object.defineProperty(MProvider.prototype, 'source', {
                    get: function() { return globalThis.__extyomiMangayomiSource; },
                    set: function(value) { globalThis.__extyomiMangayomiSource = value; }
                });
                Object.defineProperty(MProvider.prototype, 'baseUrl', {
                    get: function() { return this.source ? this.source.baseUrl : ''; }
                });
                MProvider.prototype.getHeaders = function() { return {}; };

                if (!String.prototype.replaceAll) {
                    String.prototype.replaceAll = function(search, replacement) {
                        if (search instanceof RegExp) return this.replace(new RegExp(search.source, 'g'), replacement);
                        return this.split(String(search)).join(String(replacement));
                    };
                }

                globalThis.Document = Document;
                globalThis.Client = Client;
                globalThis.MProvider = MProvider;
                // The Mangayomi app provides EPUB helpers; sources that need them fail with a clear
                // message instead of crashing the runtime.
                globalThis.parseEpub = async function() {
                    throw new Error('EPUB parsing is not available in ExtYomi');
                };
                globalThis.parseEpubChapter = async function() {
                    throw new Error('EPUB parsing is not available in ExtYomi');
                };
            })();
        """.trimIndent()
    }
}
