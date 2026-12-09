package eu.kanade.tachiyomi.novelplugin.runtime

import eu.kanade.tachiyomi.novelplugin.InstalledNovelPlugin
import eu.kanade.tachiyomi.novelplugin.NovelPluginDescriptor
import eu.kanade.tachiyomi.novelplugin.NovelPluginRuntimeKind
import eu.kanade.tachiyomi.novelplugin.runtime.ShosetsuPluginRuntime
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

class ShosetsuPluginRuntimeTest {

    private val script = """
        local function listing(data, page)
            return {
                Novel {
                    title = "Novel " .. tostring(page),
                    link = "/novel/" .. tostring(page),
                    imageURL = "https://example.com/cover.jpg",
                },
            }
        end

        return {
            id = 1,
            name = "Test",
            baseURL = "https://example.com",
            hasSearch = true,
            listings = { Listing("All", true, listing) },
            search = function(data)
                return { Novel { title = "Search " .. tostring(data[0]), link = "/search" } }
            end,
            parseNovel = function(url, loadChapters)
                return NovelInfo {
                    title = "Novel",
                    authors = { "Author" },
                    genres = { "Drama" },
                    status = NovelStatus.ONGOING,
                    chapters = AsList({
                        NovelChapter { title = "Chapter 1", link = "/ch/1", order = 1 },
                        NovelChapter { title = "Chapter 2", link = "/ch/2", order = 2 },
                    }),
                }
            end,
            getPassage = function(url)
                return "<p>Hello " .. url .. "</p>"
            end,
        }
    """.trimIndent()

    @Test
    fun `runs listing, search, details and passage`() = runBlocking {
        val runtime = ShosetsuPluginRuntime(installed(), OkHttpClient())
        try {
            runtime.open(script)

            val popular = runtime.popular(1)
            assertEquals(1, popular.novels.size)
            assertEquals("Novel 1", popular.novels.single().title)
            assertEquals("/novel/1", popular.novels.single().link)
            assertEquals(true, popular.hasNextPage)
            assertEquals("https://example.com", runtime.siteUrl)

            assertEquals("Search x", runtime.search("x", 1).novels.single().title)

            val details = runtime.details("/novel/1", loadChapters = true)
            assertEquals("Novel", details.title)
            assertEquals(listOf("Author"), details.authors)
            assertEquals(listOf("Drama"), details.genres)
            assertEquals(0, details.status)
            assertEquals(2, details.chapters.size)
            assertEquals("/ch/2", details.chapters[1].link)

            assertEquals("<p>Hello /ch/1</p>", runtime.passage("/ch/1"))
        } finally {
            runtime.close()
        }
    }

    @Test
    fun `loads a library and parses html over http`() = runBlocking {
        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val worker = thread(isDaemon = true, name = "shosetsu-test-http") {
            while (!server.isClosed) {
                try {
                    server.accept().use { socket ->
                        val requestLine = socket.getInputStream().bufferedReader().readLine()
                        val path = requestLine?.split(" ")?.getOrNull(1).orEmpty()
                        val body = when {
                            path == "/lib/Common.lua" -> "return { label = \"FromLib\" }"
                            path == "/page" -> "<html><body><h1>Hello</h1></body></html>"
                            else -> "not found"
                        }.toByteArray()
                        val status = if (path == "/lib/Common.lua" || path == "/page") "200 OK" else "404 Not Found"
                        val header = "HTTP/1.1 $status\r\n" +
                            "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                        socket.getOutputStream().apply {
                            write(header.toByteArray())
                            write(body)
                            flush()
                        }
                    }
                } catch (_: Exception) {
                    if (server.isClosed) break
                }
            }
        }
        val base = "http://127.0.0.1:${server.localPort}/"
        try {
            val runtime = ShosetsuPluginRuntime(installed(base), OkHttpClient())
            try {
                runtime.open(
                    """
                    local Common = Require("Common")
                    local api = "${base.trimEnd('/')}"
                    return {
                        id = 1,
                        name = "Test",
                        baseURL = "https://example.com",
                        listings = {
                            Listing("All", false, function()
                                local doc = GETDocument(api .. "/page")
                                local requested = RequestDocument(
                                    RequestBuilder():url(api .. "/page"):addHeader("X-Test", "1"):build()
                                )
                                local posted = RequestDocument(
                                    POST(api .. "/page", nil, FormBodyBuilder():add("q", "x"):build())
                                )
                                return {
                                    Novel {
                                        title = Common.label .. " " ..
                                            doc:selectFirst("h1"):text() ..
                                            requested:selectFirst("h1"):text() ..
                                            posted:selectFirst("h1"):text(),
                                        link = "/x",
                                    },
                                }
                            end),
                        },
                    }
                    """.trimIndent(),
                )

                assertEquals("FromLib HelloHelloHello", runtime.popular(1).novels.single().title)
            } finally {
                runtime.close()
            }
        } finally {
            server.close()
            worker.join(1_000)
        }
    }

    private fun installed(repoBase: String = "https://example.com/"): InstalledNovelPlugin = InstalledNovelPlugin(
        descriptor = NovelPluginDescriptor(
            id = "shosetsu-1",
            name = "Test",
            lang = "en",
            version = "1",
            url = "src/en/Test.lua",
            runtime = NovelPluginRuntimeKind.SHOSETSU,
            metadata = mapOf("repoBase" to repoBase),
        ),
        repositoryUrl = "https://example.com/index.json",
        installedAt = 0,
        codeSha256 = "0".repeat(64),
    )
}
