package eu.kanade.tachiyomi.novelplugin.runtime

import eu.kanade.tachiyomi.novelplugin.InstalledNovelPlugin
import eu.kanade.tachiyomi.novelplugin.NovelPluginException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.jsoup.Jsoup
import org.luaj.vm2.Globals
import org.luaj.vm2.LuaError
import org.luaj.vm2.LuaTable
import org.luaj.vm2.LuaValue
import org.luaj.vm2.Varargs
import org.luaj.vm2.lib.VarArgFunction
import org.luaj.vm2.lib.jse.CoerceJavaToLua
import org.luaj.vm2.lib.jse.JsePlatform
import java.net.URLEncoder
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Runs Shosetsu Lua extensions.
 *
 * Shosetsu extensions are Lua scripts that return a table with either a modern `listings` /
 * `parseNovel(url, loadChapters)` / `getPassage(url)` API or the older
 * `getPopular` / `search` / `getNovelDetails` / `getChapterText` functions. The runtime provides the
 * same primitives Shosetsu injects (jsoup `Document`/`Element`, OkHttp builders, `NovelInfo`,
 * `NovelChapter`, `Listing`, `Require`, `map`/`mapNotNil`, filters and `dkjson`).
 *
 * Only a sandboxed subset is exposed: `luajava`, `io` and the process/file functions of `os` are
 * removed before user code runs.
 */
internal class ShosetsuPluginRuntime(
    private val installed: InstalledNovelPlugin,
    private val client: OkHttpClient,
) : AutoCloseable {
    private val plugin = installed.descriptor
    private val pluginId = plugin.id
    private val repoBase = plugin.metadata["repoBase"].orEmpty()
    private val json = kotlinx.serialization.json.Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
    }
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "Shosetsu-$pluginId").apply { isDaemon = true }
    }
    private val dispatcher: CoroutineDispatcher = executor.asCoroutineDispatcher()
    private val mutex = Mutex()
    private val closed = AtomicBoolean(false)

    private lateinit var globals: Globals
    private lateinit var extension: LuaTable
    private val libraries = HashMap<String, LuaValue>()

    val siteUrl: String
        get() = runCatching { extension.get("baseURL").optjstring("") }
            .getOrNull()
            ?.trim()
            ?.trimEnd('/')
            ?.takeIf(String::isNotBlank)
            ?: plugin.site.trim().trimEnd('/')

    suspend fun open(script: String) = withContext(dispatcher) {
        if (closed.get()) throw NovelPluginException("Plugin $pluginId is closed")
        if (script.length !in 1..MAX_SCRIPT_CHARS) {
            throw NovelPluginException("Shosetsu script is empty or too large")
        }
        try {
            globals = createGlobals()
            installBindings()
            val value = load(script, "$pluginId.lua")
            extension = value as? LuaTable
                ?: throw NovelPluginException("Shosetsu script $pluginId did not return a table")
            if (!extension.get("id").isnumber() && !extension.get("id").isstring()) {
                throw NovelPluginException("Shosetsu script $pluginId has no id")
            }
            if (extension.get("name").optjstring("").isBlank()) {
                throw NovelPluginException("Shosetsu script $pluginId has no name")
            }
            Unit
        } catch (error: Throwable) {
            close()
            throw error
        }
    }

    suspend fun popular(page: Int): ShosetsuPage = withLua {
        val function = extension.get("getPopular")
        if (!function.isfunction()) {
            val listing = listings().firstOrNull()
                ?: return@withLua ShosetsuPage(emptyList(), false)
            callListing(listing, "", page)
        } else {
            val novels = novels(function.invoke(LuaValue.valueOf(page)).arg1())
            ShosetsuPage(novels, novels.isNotEmpty())
        }
    }

    suspend fun latest(page: Int): ShosetsuPage = withLua {
        val function = extension.get("getLatest")
        if (function.isfunction()) {
            val novels = novels(function.invoke(LuaValue.valueOf(page)).arg1())
            return@withLua ShosetsuPage(novels, novels.isNotEmpty())
        }
        val all = listings()
        val listing = all.getOrNull(1)
            ?: all.firstOrNull()
            ?: return@withLua ShosetsuPage(emptyList(), false)
        callListing(listing, "", page)
    }

    suspend fun search(query: String, page: Int): ShosetsuPage = withLua {
        val function = extension.get("search")
        if (function.isfunction()) {
            val data = searchData(query, page)
            val result = runCatching {
                function.invoke(data, LuaValue.valueOf(page)).arg1()
            }.getOrElse {
                function.invoke(LuaValue.valueOf(query), LuaValue.valueOf(page)).arg1()
            }
            val novels = novels(result)
            return@withLua ShosetsuPage(novels, novels.isNotEmpty())
        }
        if (!extension.get("hasSearch").optboolean(true)) return@withLua ShosetsuPage(emptyList(), false)
        val listing = listings().firstOrNull() ?: return@withLua ShosetsuPage(emptyList(), false)
        callListing(listing, query, page)
    }

    suspend fun details(url: String, loadChapters: Boolean): ShosetsuNovelInfo = withLua {
        val function = extension.get("parseNovel").takeIf(LuaValue::isfunction)
            ?: extension.get("getNovelDetails").takeIf(LuaValue::isfunction)
            ?: throw NovelPluginException("Plugin $pluginId has no parseNovel function")
        val value = function.invoke(
            LuaValue.valueOf(url),
            LuaValue.valueOf(loadChapters),
        ).arg1()
        val table = value as? LuaTable
            ?: throw NovelPluginException("Plugin $pluginId returned an invalid novel")
        val chapters = mutableListOf<ShosetsuChapter>()
        chapters += chapters(table.get("chapters"))
        if (chapters.isEmpty()) {
            val legacy = extension.get("getChapters")
            if (legacy.isfunction()) {
                chapters += chapters(legacy.invoke(LuaValue.valueOf(url)).arg1())
            }
        }
        ShosetsuNovelInfo(
            title = table.get("title").optjstring("").takeIf(String::isNotBlank),
            imageUrl = table.get("imageURL").optjstring("").takeIf(String::isNotBlank),
            description = table.get("description").optjstring("").takeIf(String::isNotBlank),
            authors = strings(table.get("authors")) + strings(table.get("author")),
            genres = strings(table.get("genres")),
            status = table.get("status").optint(-1),
            chapters = chapters,
        )
    }

    suspend fun passage(url: String): String = withLua {
        val function = extension.get("getPassage").takeIf(LuaValue::isfunction)
            ?: extension.get("getChapterText").takeIf(LuaValue::isfunction)
            ?: throw NovelPluginException("Plugin $pluginId has no getPassage function")
        val value = function.invoke(LuaValue.valueOf(url)).arg1()
        when {
            value.isnil() -> ""
            value.isstring() -> value.tojstring()
            else -> runCatching { value.method("html").call().tojstring() }
                .getOrElse { value.tojstring() }
        }
    }

    private suspend fun <T> withLua(block: () -> T): T = withContext(dispatcher) {
        if (closed.get()) throw NovelPluginException("Plugin $pluginId is closed")
        mutex.withLock { block() }
    }

    private fun callListing(listing: LuaValue, query: String, page: Int): ShosetsuPage {
        val function = listing.get("func")
        if (!function.isfunction()) return ShosetsuPage(emptyList(), false)
        val data = searchData(query, page)
        val result = function.invoke(data, LuaValue.valueOf(page)).arg1()
        val novels = novels(result)
        val increments = listing.get("increments").optboolean(false)
        return ShosetsuPage(novels, increments && novels.isNotEmpty())
    }

    private fun searchData(query: String, page: Int): LuaTable = LuaTable().apply {
        set(0, LuaValue.valueOf(query))
        set(1, LuaValue.valueOf(page))
        set("query", LuaValue.valueOf(query))
        set("page", LuaValue.valueOf(page))
    }

    private fun listings(): List<LuaValue> =
        extension.get("listings").toList().filter(LuaValue::istable)

    private fun novels(value: LuaValue): List<ShosetsuNovel> = value.toList().mapNotNull { entry ->
        val table = entry as? LuaTable ?: return@mapNotNull null
        val title = table.get("title").optjstring("").takeIf(String::isNotBlank) ?: return@mapNotNull null
        val link = (
            table.get("link").optjstring("").ifBlank {
                table.get("url").optjstring("")
            }
            ).takeIf(String::isNotBlank) ?: return@mapNotNull null
        ShosetsuNovel(
            title = title,
            link = link,
            imageUrl = table.get("imageURL").optjstring("").takeIf(String::isNotBlank),
        )
    }

    private fun chapters(value: LuaValue): List<ShosetsuChapter> = value.toList().mapNotNull { entry ->
        val table = entry as? LuaTable ?: return@mapNotNull null
        val link = (
            table.get("link").optjstring("").ifBlank {
                table.get("url").optjstring("")
            }
            ).takeIf(String::isNotBlank) ?: return@mapNotNull null
        val title = table.get("title").optjstring("").takeIf(String::isNotBlank)
            ?: link.substringAfterLast('/').ifBlank { link }
        ShosetsuChapter(
            title = title,
            link = link,
            order = table.get("order").optdouble(0.0),
            release = table.get("release").optjstring("").takeIf(String::isNotBlank),
        )
    }

    private fun strings(value: LuaValue): List<String> = when {
        value.isnil() -> emptyList()
        value.isstring() -> listOf(value.tojstring()).filter(String::isNotBlank)
        else -> value.toList().mapNotNull { it.optjstring("").takeIf(String::isNotBlank) }
    }

    private fun LuaValue.toList(): List<LuaValue> {
        if (isnil()) return emptyList()
        if (istable()) {
            val table = checktable()
            val count = table.length()
            return (1..count).map { table.get(it) }
        }
        val data = touserdata() as? List<*> ?: return emptyList()
        return data.map { item -> item?.let(CoerceJavaToLua::coerce) ?: LuaValue.NIL }
    }

    private fun createGlobals(): Globals {
        val globals = JsePlatform.standardGlobals()
        // Shosetsu extensions never need raw Java reflection or filesystem/process access.
        globals.set("luajava", LuaValue.NIL)
        globals.set("io", LuaValue.NIL)
        (globals.get("package").get("loaded") as? LuaTable)?.set("luajava", LuaValue.NIL)
        (globals.get("package").get("preload") as? LuaTable)?.set("luajava", LuaValue.NIL)
        val os = globals.get("os")
        if (os.istable()) {
            listOf("execute", "exit", "remove", "rename", "tmpname", "setlocale").forEach {
                os.set(it, LuaValue.NIL)
            }
        }
        globals.load(PRELUDE, "shosetsu-prelude.lua").call()
        return globals
    }

    private fun installBindings() {
        globals.set("Require", function { args -> requireLibrary(args.checkjstring(1)) })
        globals.set("GETDocument", function { args -> document(args.checkjstring(1)) })
        globals.set("Document", function { args -> CoerceJavaToLua.coerce(Jsoup.parse(args.checkjstring(1))) })
        globals.set(
            "RequestDocument",
            function { args ->
                val request = args.checkRequest(1)
                CoerceJavaToLua.coerce(Jsoup.parse(execute(request).body().string(), request.url))
            },
        )
        globals.set(
            "GET",
            function { args ->
                CoerceJavaToLua.coerce(
                    ShosetsuRequest(
                        url = args.checkjstring(1),
                        method = "GET",
                        headers = args.optHeaders(2),
                        body = null,
                    ),
                )
            },
        )
        globals.set(
            "POST",
            function { args ->
                val bodyValue = args.arg(3)
                val body = when {
                    bodyValue.isuserdata() -> bodyValue.touserdata() as? ShosetsuBody ?: ShosetsuBody("")
                    else -> ShosetsuBody(bodyValue.optjstring(""))
                }
                CoerceJavaToLua.coerce(
                    ShosetsuRequest(
                        url = args.checkjstring(1),
                        method = "POST",
                        headers = args.optHeaders(2),
                        body = body,
                    ),
                )
            },
        )
        globals.set(
            "Request",
            function { args ->
                CoerceJavaToLua.coerce(execute(args.checkRequest(1)))
            },
        )
        globals.set("RequestBuilder", function { _ -> CoerceJavaToLua.coerce(ShosetsuRequestBuilder()) })
        globals.set("HeadersBuilder", function { _ -> CoerceJavaToLua.coerce(ShosetsuHeadersBuilder()) })
        globals.set("FormBodyBuilder", function { _ -> CoerceJavaToLua.coerce(ShosetsuFormBodyBuilder()) })
        globals.set("DefaultCacheControl", function { _ -> CoerceJavaToLua.coerce(ShosetsuCacheControl()) })
        globals.set("DEFAULT_CACHE_CONTROL", function { _ -> CoerceJavaToLua.coerce(ShosetsuCacheControl()) })
        globals.set("DEFAULT_HEADERS", function { _ -> CoerceJavaToLua.coerce(ShosetsuHeaders(emptyList())) })
        globals.set("DEFAULT_BODY", function { _ -> CoerceJavaToLua.coerce(ShosetsuBody("")) })
        globals.set(
            "MediaType",
            function { args ->
                CoerceJavaToLua.coerce(ShosetsuMediaType(args.optjstring(1, "text/plain")))
            },
        )
        globals.set(
            "RequestBody",
            function { args ->
                val type = args.arg(2).let { value ->
                    when {
                        value.isstring() -> value.tojstring()
                        value.isuserdata() -> (value.touserdata() as? ShosetsuMediaType)?.value
                        else -> null
                    }
                }
                CoerceJavaToLua.coerce(
                    ShosetsuBody(args.optjstring(1, ""), type),
                )
            },
        )
        globals.set("dkjson", jsonLibrary())
    }

    private fun jsonLibrary(): LuaTable = LuaTable().apply {
        set(
            "encode",
            function { args ->
                LuaValue.valueOf(json.encodeToString(JsonElement.serializer(), luaToJson(args.arg(1))))
            },
        )
        set(
            "decode",
            function { args ->
                jsonToLua(runCatching { json.parseToJsonElement(args.checkjstring(1)) }.getOrNull())
            },
        )
        set("GET", function { args -> LuaValue.valueOf(fetchText(args.checkjstring(1))) })
        set(
            "POST",
            function { args ->
                val request = ShosetsuRequest(
                    url = args.checkjstring(1),
                    method = "POST",
                    headers = args.optHeaders(2),
                    body = ShosetsuBody(args.optjstring(3, "")),
                )
                LuaValue.valueOf(execute(request).body().string())
            },
        )
    }

    private fun requireLibrary(name: String): LuaValue {
        val clean = name.removeSuffix(".lua")
        if (!LIBRARY_NAME.matches(clean)) throw LuaError("Invalid Shosetsu library name: $name")
        libraries[clean]?.let { return it }
        val body = LIBRARY_PATHS.firstNotNullOfOrNull { path ->
            runCatching { fetchText(repoBase + path.replace("{name}", clean)) }.getOrNull()
        } ?: throw LuaError("Shosetsu library '$clean' was not found in $repoBase")
        val value = try {
            load(body, "lib/$clean.lua")
        } catch (error: Throwable) {
            throw LuaError("Shosetsu library '$clean' failed: ${error.message}")
        }
        libraries[clean] = value
        return value
    }

    private fun document(url: String): LuaValue {
        val html = fetchText(url, acceptHtml = true)
        return CoerceJavaToLua.coerce(Jsoup.parse(html, url))
    }

    private fun fetchText(url: String, acceptHtml: Boolean = false): String {
        val parsed = url.trim()
        if (!parsed.startsWith("https://") && !parsed.startsWith("http://")) {
            throw NovelPluginException("Shosetsu plugin $pluginId requested a non-http URL")
        }
        val request = Request.Builder()
            .url(parsed)
            .header("User-Agent", USER_AGENT)
            .header("Accept", if (acceptHtml) "text/html,application/xhtml+xml" else "*/*")
            .apply {
                runCatching { android.webkit.CookieManager.getInstance().getCookie(parsed) }
                    .getOrNull()
                    ?.takeIf(String::isNotBlank)
                    ?.let { header("Cookie", it) }
            }
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw NovelPluginException("HTTP ${response.code} from ${request.url.host}")
            }
            response.body.byteStream().use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > MAX_RESPONSE_BYTES) {
                        throw NovelPluginException("Response from ${request.url.host} is too large")
                    }
                    output.write(buffer, 0, read)
                }
                return output.toString(Charsets.UTF_8.name())
            }
        }
    }

    private fun execute(request: ShosetsuRequest): ShosetsuResponse {
        val builder = Request.Builder().url(request.url)
        request.headers.values.forEach { (name, value) -> builder.addHeader(name, value) }
        runCatching { android.webkit.CookieManager.getInstance().getCookie(request.url) }
            .getOrNull()
            ?.takeIf(String::isNotBlank)
            ?.let { builder.header("Cookie", it) }
        when (request.method.uppercase()) {
            "POST" -> {
                val body = request.body
                val media = body?.mediaType?.toMediaTypeOrNull()
                builder.post(body?.string()?.toRequestBody(media) ?: EMPTY_BODY)
            }
            else -> builder.get()
        }
        client.newCall(builder.build()).execute().use { response ->
            return ShosetsuResponse(
                status = response.code,
                headers = ShosetsuHeaders(
                    response.headers.names().flatMap { name ->
                        response.headers.values(name).map { value -> name to value }
                    },
                ),
                responseBody = ShosetsuBody(response.body.string()),
            )
        }
    }

    private fun load(source: String, name: String): LuaValue =
        globals.load(source, name).call()

    private fun function(body: (Varargs) -> LuaValue): VarArgFunction =
        object : VarArgFunction() {
            override fun invoke(args: Varargs): Varargs = body(args)
        }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching {
            executor.execute {
                runCatching { libraries.clear() }
                executor.shutdown()
            }
        }.onFailure { executor.shutdownNow() }
    }

    private fun luaToJson(value: LuaValue): JsonElement = when {
        value.isnil() -> JsonNull
        value.isboolean() -> JsonPrimitive(value.toboolean())
        value.isnumber() -> {
            val number = value.todouble()
            if (number == number.toLong().toDouble()) JsonPrimitive(number.toLong()) else JsonPrimitive(number)
        }
        value.isstring() -> JsonPrimitive(value.tojstring())
        value.istable() -> {
            val table = value.checktable()
            val length = table.length()
            val keys = mutableListOf<LuaValue>()
            var key = LuaValue.NIL
            while (true) {
                val next = table.next(key)
                if (next.arg1().isnil()) break
                key = next.arg1()
                keys += key
            }
            val isArray = keys.isNotEmpty() && keys.all { it.isint() && it.toint() in 1..length }
            if (isArray) {
                JsonArray((1..length).map { luaToJson(table.get(it)) })
            } else {
                JsonObject(
                    keys.mapNotNull { entry ->
                        val name = entry.tojstring()
                        if (name.isBlank()) null else name to luaToJson(table.get(entry))
                    }.toMap(),
                )
            }
        }
        else -> JsonPrimitive(value.tojstring())
    }

    private fun jsonToLua(value: JsonElement?): LuaValue = when (value) {
        null, JsonNull -> LuaValue.NIL
        is JsonArray -> LuaTable().apply {
            value.forEachIndexed { index, entry -> set(index + 1, jsonToLua(entry)) }
        }
        is JsonObject -> LuaTable().apply {
            value.forEach { (key, entry) -> set(key, jsonToLua(entry)) }
        }
        is JsonPrimitive -> when {
            value.isString -> LuaValue.valueOf(value.content)
            value.content.toBooleanStrictOrNull() != null -> LuaValue.valueOf(value.content.toBoolean())
            value.content.toDoubleOrNull() != null -> LuaValue.valueOf(value.content.toDouble())
            else -> LuaValue.valueOf(value.content)
        }
    }

    private fun Varargs.checkRequest(index: Int): ShosetsuRequest {
        val value = arg(index)
        return value.touserdata() as? ShosetsuRequest
            ?: throw LuaError("Expected an HTTP request")
    }

    private fun Varargs.optHeaders(index: Int): ShosetsuHeaders {
        val value = arg(index)
        return when {
            value.isnil() -> ShosetsuHeaders(emptyList())
            value.isuserdata() -> value.touserdata() as? ShosetsuHeaders ?: ShosetsuHeaders(emptyList())
            value.istable() -> ShosetsuHeaders(
                value.checktable().let { table ->
                    buildList {
                        var key = LuaValue.NIL
                        while (true) {
                            val next = table.next(key)
                            if (next.arg1().isnil()) break
                            key = next.arg1()
                            add(key.tojstring() to next.arg(2).tojstring())
                        }
                    }
                },
            )
            else -> ShosetsuHeaders(emptyList())
        }
    }

    private fun Varargs.optMediaType(index: Int): okhttp3.MediaType? {
        val value = arg(index)
        val raw = when {
            value.isnil() -> null
            value.isstring() -> value.tojstring()
            value.isuserdata() -> (value.touserdata() as? ShosetsuMediaType)?.value
            else -> null
        }
        return raw?.toMediaTypeOrNull()
    }

    class ShosetsuNovel(
        val title: String,
        val link: String,
        val imageUrl: String?,
    )

    class ShosetsuPage(
        val novels: List<ShosetsuNovel>,
        val hasNextPage: Boolean,
    )

    class ShosetsuChapter(
        val title: String,
        val link: String,
        val order: Double,
        val release: String?,
    )

    class ShosetsuNovelInfo(
        val title: String?,
        val imageUrl: String?,
        val description: String?,
        val authors: List<String>,
        val genres: List<String>,
        val status: Int,
        val chapters: List<ShosetsuChapter>,
    )

    class ShosetsuRequest(
        val url: String,
        val method: String,
        val headers: ShosetsuHeaders,
        val body: ShosetsuBody?,
    )

    class ShosetsuResponse(
        private val status: Int,
        val headers: ShosetsuHeaders,
        private val responseBody: ShosetsuBody,
    ) {
        fun code(): Int = status
        fun isSuccessful(): Boolean = status in 200..299
        fun body(): ShosetsuBody = responseBody
        fun header(name: String): String? = headers.get(name)
    }

    class ShosetsuBody(
        private val text: String,
        val mediaType: String? = null,
    ) {
        fun string(): String = text
        fun bytes(): ByteArray = text.toByteArray()
        fun contentLength(): Long = text.toByteArray().size.toLong()
        fun contentType(): String? = mediaType
    }

    class ShosetsuHeaders(val values: List<Pair<String, String>>) {
        fun get(name: String): String? =
            values.firstOrNull { it.first.equals(name, ignoreCase = true) }?.second
    }

    class ShosetsuHeadersBuilder {
        private val values = mutableListOf<Pair<String, String>>()
        fun add(name: String, value: String): ShosetsuHeadersBuilder {
            values += name to value
            return this
        }
        fun set(name: String, value: String): ShosetsuHeadersBuilder {
            values.removeAll { it.first.equals(name, ignoreCase = true) }
            values += name to value
            return this
        }
        fun get(name: String): String? =
            values.firstOrNull { it.first.equals(name, ignoreCase = true) }?.second
        fun build(): ShosetsuHeaders = ShosetsuHeaders(values.toList())
    }

    class ShosetsuFormBodyBuilder {
        private val values = mutableListOf<Pair<String, String>>()
        fun add(name: String, value: String): ShosetsuFormBodyBuilder {
            values += name to value
            return this
        }
        fun addEncoded(name: String, value: String): ShosetsuFormBodyBuilder {
            values += name to value
            return this
        }
        fun build(): ShosetsuBody = ShosetsuBody(
            values.joinToString("&") { (name, value) ->
                "${URLEncoder.encode(name, "UTF-8")}=${URLEncoder.encode(value, "UTF-8")}"
            },
            "application/x-www-form-urlencoded",
        )
    }

    class ShosetsuRequestBuilder {
        private var url = ""
        private var method = "GET"
        private val headers = mutableListOf<Pair<String, String>>()
        private var body: ShosetsuBody? = null

        fun url(value: String): ShosetsuRequestBuilder {
            url = value
            return this
        }
        fun addHeader(name: String, value: String): ShosetsuRequestBuilder {
            headers += name to value
            return this
        }
        fun headers(value: ShosetsuHeaders): ShosetsuRequestBuilder {
            headers += value.values
            return this
        }
        fun get(): ShosetsuRequestBuilder {
            method = "GET"
            return this
        }
        fun post(value: LuaValue): ShosetsuRequestBuilder {
            method = "POST"
            body = when {
                value.isstring() -> ShosetsuBody(value.tojstring())
                value.isuserdata() -> value.touserdata() as? ShosetsuBody
                else -> null
            }
            return this
        }
        fun build(): ShosetsuRequest = ShosetsuRequest(url, method, ShosetsuHeaders(headers.toList()), body)
    }

    class ShosetsuMediaType(val value: String)

    class ShosetsuCacheControl

    companion object {
        private const val MAX_SCRIPT_CHARS = 2 * 1024 * 1024
        private const val MAX_RESPONSE_BYTES = 16 * 1024 * 1024
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
        private val LIBRARY_NAME = Regex("[A-Za-z0-9_.-]{1,80}")
        private val LIBRARY_PATHS = listOf(
            "lib/{name}.lua",
            "libraries/{name}.lua",
            ".dist/lib/{name}.lua",
            "{name}.lua",
        )
        private val EMPTY_BODY = ByteArray(0).toRequestBody(null)

        private val PRELUDE = """
            QUERY = 0
            PAGE = 1
            KEY_NOVEL_URL = 1
            KEY_CHAPTER_URL = 2

            ChapterType = { STRING = 0, HTML = 1 }
            -- Shosetsu's own enum: PUBLISHING=0, COMPLETED=1, PAUSED=2, UNKNOWN=-1.
            -- Aliases keep older scripts that use IReader-style names working.
            NovelStatus = {
                PUBLISHING = 0,
                COMPLETED = 1,
                PAUSED = 2,
                UNKNOWN = -1,
                ONGOING = 0,
                PUBLISHING_FINISHED = 1,
                ON_HIATUS = 2,
                CANCELLED = -1,
                LICENSED = -1,
            }
            setmetatable(NovelStatus, { __call = function(_, value) return value end })

            local function apply(target, values)
                if type(values) == "table" then
                    for key, value in pairs(values) do target[key] = value end
                end
                return target
            end

            local NovelMeta = {}
            NovelMeta.__index = NovelMeta
            function NovelMeta:setTitle(value) self.title = value end
            function NovelMeta:setLink(value) self.link = value end
            function NovelMeta:setImageURL(value) self.imageURL = value end
            local function NovelFactory(values) return apply(setmetatable({}, NovelMeta), values) end
            Novel = setmetatable({}, { __call = function(_, values) return NovelFactory(values) end })

            local ChapterMeta = {}
            ChapterMeta.__index = ChapterMeta
            function ChapterMeta:setRelease(value) self.release = value end
            function ChapterMeta:setTitle(value) self.title = value end
            function ChapterMeta:setLink(value) self.link = value end
            function ChapterMeta:setOrder(value) self.order = value end
            local function ChapterFactory(values) return apply(setmetatable({}, ChapterMeta), values) end
            Chapter = setmetatable({}, { __call = function(_, values) return ChapterFactory(values) end })

            local InfoMeta = {}
            InfoMeta.__index = InfoMeta
            function InfoMeta:setTitle(value) self.title = value end
            function InfoMeta:setAlternativeTitles(value) self.alternativeTitles = value end
            function InfoMeta:setImageURL(value) self.imageURL = value end
            function InfoMeta:setDescription(value) self.description = value end
            function InfoMeta:setGenres(value) self.genres = value end
            function InfoMeta:setAuthors(value) self.authors = value end
            function InfoMeta:setStatus(value) self.status = value end
            function InfoMeta:setTags(value) self.tags = value end
            function InfoMeta:setArtists(value) self.artists = value end
            function InfoMeta:setLanguage(value) self.language = value end
            function InfoMeta:setChapters(value) self.chapters = value end
            local function InfoFactory(values) return apply(setmetatable({}, InfoMeta), values) end
            Info = setmetatable({}, { __call = function(_, values) return InfoFactory(values) end })
            NovelInfo = Info
            NovelChapter = Chapter

            function Listing(name, increments, func)
                return { name = name, increments = increments, func = func }
            end

            function List() return {} end
            function AsList(value)
                if type(value) == "table" then return value end
                local result = {}
                if value ~= nil and type(value) == "userdata" then
                    local size = value:size()
                    for index = 0, size - 1 do result[#result + 1] = value:get(index) end
                end
                return result
            end
            function Reverse(value)
                if type(value) ~= "table" then return value end
                local size = #value
                for index = 1, math.floor(size / 2) do
                    value[index], value[size + 1 - index] = value[size + 1 - index], value[index]
                end
                return value
            end

            local function each(value, callback)
                if value == nil then return end
                if type(value) == "table" then
                    for index = 1, #value do callback(value[index], index) end
                elseif type(value) == "userdata" then
                    local size = value:size()
                    for index = 0, size - 1 do callback(value:get(index), index + 1) end
                end
            end

            function map(value, callback)
                local result = {}
                each(value, function(entry, index) result[#result + 1] = callback(entry, index) end)
                return result
            end
            function mapNotNil(value, callback)
                local result = {}
                each(value, function(entry, index)
                    local mapped = callback(entry, index)
                    if mapped ~= nil and mapped ~= false then result[#result + 1] = mapped end
                end)
                return result
            end
            function filter(value, callback)
                local result = {}
                each(value, function(entry, index)
                    if callback(entry, index) then result[#result + 1] = entry end
                end)
                return result
            end
            function map2flat(value, first, second)
                local result = {}
                each(value, function(entry)
                    each(first(entry), function(mapped)
                        local final = second(mapped)
                        if final ~= nil and final ~= false then result[#result + 1] = final end
                    end)
                end)
                return result
            end
            function first(value, callback)
                local found = nil
                each(value, function(entry, index)
                    if found == nil and callback(entry, index) then found = entry end
                end)
                return found
            end
            function flatten(value, callback)
                local result = {}
                each(value, function(entry)
                    each(callback(entry), function(inner) result[#result + 1] = inner end)
                end)
                return result
            end
            function wrap(target, callback)
                return function(...) return callback(target, ...) end
            end

            function pageOfElem(element)
                if element == nil then return "" end
                if type(element) == "string" then return element end
                local ok, html = pcall(function() return element:html() end)
                if ok and html ~= nil then return html end
                return tostring(element)
            end

            function TextFilter(id, name) return { id = id, name = name, type = "text" } end
            function PasswordFilter(id, name) return { id = id, name = name, type = "password" } end
            function SwitchFilter(id, name) return { id = id, name = name, type = "switch" } end
            function CheckboxFilter(id, name) return { id = id, name = name, type = "checkbox" } end
            function TriStateFilter(id, name) return { id = id, name = name, type = "tristate" } end
            function RadioGroupFilter(id, name, values) return { id = id, name = name, values = values } end
            function DropdownFilter(id, name, values) return { id = id, name = name, values = values } end
            function FilterList() return {} end
            function FilterGroup() return {} end
            function GenreGroup() return {} end
            function GenreCheckBoxFilter() return {} end

            table.unpack = table.unpack or unpack
            loadstring = loadstring or load
        """.trimIndent()
    }
}
