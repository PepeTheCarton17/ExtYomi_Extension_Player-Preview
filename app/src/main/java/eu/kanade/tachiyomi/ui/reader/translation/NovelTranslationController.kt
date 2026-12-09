package eu.kanade.tachiyomi.ui.reader.translation

import com.google.android.gms.tasks.Task
import com.google.mlkit.nl.languageid.IdentifiedLanguage
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentifier
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import eu.kanade.tachiyomi.ui.reader.loader.TextPageLoader
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * A language a novel chapter can be translated to, with the label shown in the picker (always in the
 * language itself, so it stays recognisable whatever the app locale is).
 */
enum class NovelTranslationLanguage(val code: String, val label: String) {
    SPANISH("es", "Español"),
    ENGLISH("en", "English"),
    JAPANESE("ja", "日本語"),
    CHINESE("zh", "中文"),
    KOREAN("ko", "한국어"),
    FRENCH("fr", "Français"),
    GERMAN("de", "Deutsch"),
    PORTUGUESE("pt", "Português"),
    ITALIAN("it", "Italiano"),
    RUSSIAN("ru", "Русский"),
    ARABIC("ar", "العربية"),
    HINDI("hi", "हिन्दी"),
    INDONESIAN("id", "Indonesia"),
    VIETNAMESE("vi", "Tiếng Việt"),
    THAI("th", "ไทย"),
    TURKISH("tr", "Türkçe"),
    ;

    companion object {
        /** Resolves a stored BCP-47 code, falling back to the device language (or English). */
        fun fromCode(code: String?): NovelTranslationLanguage {
            val normalized = code?.trim()?.lowercase(Locale.ROOT).orEmpty()
            return entries.firstOrNull { normalized == it.code || normalized.startsWith("${it.code}-") }
                ?: default()
        }

        /** Best default target: the device language when ML Kit supports it, English otherwise. */
        fun default(locale: Locale = Locale.getDefault()): NovelTranslationLanguage {
            val language = locale.language.lowercase(Locale.ROOT)
            return entries.firstOrNull { it.code == language } ?: ENGLISH
        }
    }
}

/**
 * On-device translation of a novel chapter with ML Kit.
 *
 * The controller owns the [Translator] used for a run, detects the source language when the caller
 * doesn't provide one, splits the chapter into paragraphs (and long paragraphs into <= 800 character
 * chunks, which is what ML Kit expects) and keeps the results in memory keyed by chapter and target
 * language, so closing and reopening the translation layer doesn't retranslate.
 *
 * `com.google.mlkit:translate` is the standalone artifact, so this works on devices without Google
 * Play Services; the language model is downloaded once per pair of languages and cached by ML Kit.
 */
class NovelTranslationController {

    sealed interface State {
        /** Nothing has been requested yet (or the layer was just closed). */
        data object Idle : State

        /** The source language is being detected and/or the language model is being downloaded. */
        data object Preparing : State

        /** Translating: [translatedBlocks] of [totalBlocks] chunks are done. */
        data class Working(val translatedBlocks: Int, val totalBlocks: Int) : State

        /** Translation finished. The text is exposed through [translatedParagraphs]. */
        data class Done(val sourceLanguage: String?, val fromCache: Boolean) : State

        /** The chapter has no readable text. */
        data object EmptyChapter : State

        /** Translation failed; [message] is the (optional) technical detail. Retry is allowed. */
        data class Error(val message: String?) : State
    }

    private val mutex = Mutex()

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    private val _originalParagraphs = MutableStateFlow<List<String>>(emptyList())
    val originalParagraphs: StateFlow<List<String>> = _originalParagraphs.asStateFlow()

    private val _translatedParagraphs = MutableStateFlow<List<String>>(emptyList())
    val translatedParagraphs: StateFlow<List<String>> = _translatedParagraphs.asStateFlow()

    /** Chapter whose text is cached in [originalParagraphs]. */
    private var originalChapterKey: String? = null

    /** LRU cache of translations, keyed by `<chapter key>|<target language>`. */
    private val translationCache = object : LinkedHashMap<String, List<String>>(CACHE_INITIAL_CAPACITY, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<String>>): Boolean {
            return size > MAX_CACHE_ENTRIES
        }
    }

    private var languageIdentifier: LanguageIdentifier? = null

    private var activeTranslator: Translator? = null

    /**
     * Translates a single page in place and returns the translated HTML, or null when there is
     * nothing to translate. Used by the reader to show the translation inside the page instead of a
     * blocking overlay.
     */
    suspend fun translatePage(
        chapterKey: String,
        pageIndex: Int,
        html: String,
        target: NovelTranslationLanguage,
    ): String? {
        val paragraphs = htmlToParagraphs(html)
        if (paragraphs.isEmpty()) return null
        val translated = translateBlocks(paragraphs, target, "$chapterKey#$pageIndex|${target.code}")
            ?: return null
        // Some sources include a "Traducción:" heading in the chapter body; it looked like the
        // translator added it, so drop it from the first paragraph.
        val cleaned = translated.toMutableList()
        cleaned.getOrNull(0)?.let { first ->
            cleaned[0] = first.replace(TRANSLATION_LABEL_REGEX, "")
        }
        return cleaned.filter { it.isNotBlank() }.joinToString(separator = "") { paragraph ->
            "<p>" + TextNode(paragraph).outerHtml() + "</p>"
        }
    }

    /** Shared translation core: detect the source, download the model and translate the blocks. */
    private suspend fun translateBlocks(
        paragraphs: List<String>,
        target: NovelTranslationLanguage,
        cacheKey: String,
    ): List<String>? = mutex.withLock {
        translationCache[cacheKey]?.let { return@withLock it }
        val source = detectSourceLanguage(paragraphs) ?: return@withLock null
        // Nothing to do when the text is already in the target language.
        if (source == target.code) return@withLock paragraphs

        var translator: Translator? = null
        try {
            val chunksPerParagraph = paragraphs.map { splitIntoChunks(it, MAX_CHUNK_LENGTH) }
            val client = Translation.getClient(buildOptions(source, target.code)).also {
                translator = it
                activeTranslator = it
            }
            client.downloadModelIfNeeded().awaitResult()
            val translated = ArrayList<String>(paragraphs.size)
            for (chunks in chunksPerParagraph) {
                val translatedChunks = ArrayList<String>(chunks.size)
                for (chunk in chunks) {
                    translatedChunks += client.translate(chunk).awaitResult()
                }
                translated += translatedChunks.joinToString(" ")
            }
            translationCache[cacheKey] = translated
            translated
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } finally {
            translator?.close()
            if (activeTranslator === translator) {
                activeTranslator = null
            }
        }
    }

    /**
     * Loads the chapter's text and translates it to [target]. Serialised with a mutex so two runs
     * never share an ML Kit translator; cancelling the calling coroutine cancels the run.
     */
    suspend fun translate(
        chapterKey: String,
        pages: List<ReaderPage>,
        loader: TextPageLoader,
        target: NovelTranslationLanguage,
        sourceLanguage: String? = null,
    ) = mutex.withLock {
        _state.value = State.Preparing
        _translatedParagraphs.value = emptyList()

        var translator: Translator? = null

        try {
            val paragraphs = loadChapterParagraphs(chapterKey, pages, loader)
            if (paragraphs.isEmpty()) {
                _state.value = State.EmptyChapter
                return@withLock
            }

            val cacheKey = "$chapterKey|${target.code}"
            translationCache[cacheKey]?.let { cached ->
                _translatedParagraphs.value = cached
                _state.value = State.Done(sourceLanguage = null, fromCache = true)
                return@withLock
            }

            val source = sourceLanguage ?: detectSourceLanguage(paragraphs)
            if (source == null) {
                _state.value = State.Error(message = null)
                return@withLock
            }

            // Nothing to do when the chapter is already in the target language.
            if (source == target.code) {
                _translatedParagraphs.value = paragraphs
                _state.value = State.Done(sourceLanguage = source, fromCache = false)
                return@withLock
            }

            val chunksPerParagraph = paragraphs.map { splitIntoChunks(it, MAX_CHUNK_LENGTH) }
            val totalBlocks = chunksPerParagraph.sumOf { it.size }
            val client = Translation.getClient(buildOptions(source, target.code)).also {
                translator = it
                activeTranslator = it
            }
            client.downloadModelIfNeeded().awaitResult()

            var translatedBlocks = 0
            val translated = ArrayList<String>(paragraphs.size)
            for (chunks in chunksPerParagraph) {
                val translatedChunks = ArrayList<String>(chunks.size)
                for (chunk in chunks) {
                    translatedChunks += client.translate(chunk).awaitResult()
                    translatedBlocks++
                    _state.value = State.Working(translatedBlocks, totalBlocks)
                }
                translated += translatedChunks.joinToString(" ")
            }

            translationCache[cacheKey] = translated
            _translatedParagraphs.value = translated
            _state.value = State.Done(sourceLanguage = source, fromCache = false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.value = State.Error(e.message)
        } finally {
            // Close the translator this run created: a newer run may already have replaced the
            // active one (e.g. when the target language changes mid-translation).
            translator?.close()
            if (activeTranslator === translator) {
                activeTranslator = null
            }
        }
    }

    /** Clears the visible state but keeps the in-memory caches (closing the layer). */
    fun reset() {
        _state.value = State.Idle
        _translatedParagraphs.value = emptyList()
    }

    /** Releases the ML Kit clients. Safe to call more than once. */
    fun close() {
        closeTranslator()
        languageIdentifier?.close()
        languageIdentifier = null
    }

    private fun closeTranslator() {
        activeTranslator?.close()
        activeTranslator = null
    }

    private fun buildOptions(source: String, target: String): TranslatorOptions {
        return TranslatorOptions.Builder()
            .setSourceLanguage(TranslateLanguage.fromLanguageTag(source) ?: source)
            .setTargetLanguage(TranslateLanguage.fromLanguageTag(target) ?: target)
            .build()
    }

    /** Reads (and caches) the chapter text as a list of plain-text paragraphs. */
    private suspend fun loadChapterParagraphs(
        chapterKey: String,
        pages: List<ReaderPage>,
        loader: TextPageLoader,
    ): List<String> {
        if (originalChapterKey == chapterKey) {
            _originalParagraphs.value.takeIf { it.isNotEmpty() }?.let { return it }
        }

        val paragraphs = withContext(Dispatchers.IO) {
            val result = ArrayList<String>()
            for (page in pages) {
                val rawText = try {
                    loader.getPageText(page)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // An online section may fail to download; keep the rest of the chapter usable.
                    ""
                }
                if (rawText.isNotBlank()) {
                    result += htmlToParagraphs(rawText)
                }
            }
            result
        }

        originalChapterKey = chapterKey
        _originalParagraphs.value = paragraphs
        return paragraphs
    }

    /** Detects the chapter language from a sample of its text, restricted to languages ML Kit knows. */
    private suspend fun detectSourceLanguage(paragraphs: List<String>): String? {
        val sample = paragraphs
            .asSequence()
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .take(SOURCE_SAMPLE_LENGTH)
        if (sample.isBlank()) return null

        val client = languageIdentifier
            ?: LanguageIdentification.getClient().also { languageIdentifier = it }
        val candidates: List<IdentifiedLanguage> = try {
            client.identifyPossibleLanguages(sample).awaitResult()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return null
        }

        return candidates.firstNotNullOfOrNull { language ->
            TranslateLanguage.fromLanguageTag(language.languageTag)
        }
    }
}

/** ML Kit exposes `Task`; bridge it to a cancellable coroutine without extra dependencies. */
private suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { continuation ->
    addOnSuccessListener { result ->
        if (continuation.isActive) continuation.resume(result)
    }
    addOnFailureListener { error ->
        if (continuation.isActive) continuation.resumeWithException(error)
    }
    addOnCanceledListener {
        if (continuation.isActive) continuation.cancel()
    }
}

/**
 * Turns a chapter section into plain-text paragraphs: block-level tags start a new paragraph, `<br>`
 * ends the current one, and inline text is whitespace-normalised. Sections without markup (plain
 * text novels) keep one paragraph per line.
 */
private fun htmlToParagraphs(html: String): List<String> {
    val document = Jsoup.parse(html)
    document.select("script, style, noscript, head, title, nav").remove()
    val body = document.body() ?: return emptyList()

    if (body.children().isEmpty()) {
        return body.wholeText()
            .lineSequence()
            .map { normalizeWhitespace(it) }
            .filter { it.isNotEmpty() }
            .toList()
    }

    val paragraphs = ArrayList<String>()
    val buffer = StringBuilder()

    fun flush() {
        val text = normalizeWhitespace(buffer.toString())
        buffer.clear()
        if (text.isNotEmpty()) {
            paragraphs += text
        }
    }

    fun walk(node: Node) {
        when (node) {
            is TextNode -> buffer.append(node.text())
            is Element -> {
                val tag = node.normalName()
                when {
                    tag == "br" -> flush()
                    tag in BLOCK_TAGS -> {
                        flush()
                        node.childNodes().forEach(::walk)
                        flush()
                    }
                    else -> node.childNodes().forEach(::walk)
                }
            }
        }
    }

    body.childNodes().forEach(::walk)
    flush()
    return paragraphs
}

private fun normalizeWhitespace(text: String): String = text.replace(WHITESPACE_REGEX, " ").trim()

/**
 * Splits [text] into chunks of at most [maxLength] characters, preferring sentence boundaries and
 * then word boundaries, so a long paragraph can be translated without cutting words in half.
 */
internal fun splitIntoChunks(text: String, maxLength: Int = MAX_CHUNK_LENGTH): List<String> {
    val normalized = normalizeWhitespace(text)
    if (normalized.isEmpty()) return emptyList()
    if (normalized.length <= maxLength) return listOf(normalized)

    val chunks = ArrayList<String>()
    val current = StringBuilder()

    fun flush() {
        val value = current.toString().trim()
        current.clear()
        if (value.isNotEmpty()) {
            chunks += value
        }
    }

    fun append(piece: String) {
        val candidateLength = if (current.isEmpty()) piece.length else current.length + 1 + piece.length
        if (candidateLength <= maxLength) {
            if (current.isNotEmpty()) current.append(' ')
            current.append(piece)
        } else {
            flush()
            if (piece.length <= maxLength) {
                current.append(piece)
            } else {
                chunks += splitByWords(piece, maxLength)
            }
        }
    }

    SENTENCE_SEPARATOR_REGEX.split(normalized).forEach { sentence ->
        val trimmed = sentence.trim()
        if (trimmed.isNotEmpty()) {
            append(trimmed)
        }
    }
    flush()
    return chunks
}

private fun splitByWords(text: String, maxLength: Int): List<String> {
    val chunks = ArrayList<String>()
    val current = StringBuilder()

    fun flush() {
        if (current.isNotEmpty()) {
            chunks += current.toString()
            current.clear()
        }
    }

    text.split(WORD_SEPARATOR_REGEX).forEach { word ->
        when {
            word.length > maxLength -> {
                flush()
                var index = 0
                while (index < word.length) {
                    val end = minOf(index + maxLength, word.length)
                    chunks += word.substring(index, end)
                    index = end
                }
            }
            current.isEmpty() -> current.append(word)
            current.length + 1 + word.length <= maxLength -> current.append(' ').append(word)
            else -> {
                flush()
                current.append(word)
            }
        }
    }
    flush()
    return chunks
}

private const val MAX_CHUNK_LENGTH = 800
private const val MAX_CACHE_ENTRIES = 8
private const val CACHE_INITIAL_CAPACITY = 8
private const val SOURCE_SAMPLE_LENGTH = 2_000

private val WHITESPACE_REGEX = Regex("[\\s\\u00A0]+")
private val TRANSLATION_LABEL_REGEX = Regex(
    "^\\s*(traducci[oó]n|translation)\\s*:\\s*",
    RegexOption.IGNORE_CASE,
)
private val WORD_SEPARATOR_REGEX = Regex("\\s+")

/** Splits after sentence-ending punctuation without dropping any character of the text. */
private val SENTENCE_SEPARATOR_REGEX = Regex("(?<=[.!?…。！？])\\s+")

/** HTML elements that start a new paragraph in the extracted chapter text. */
private val BLOCK_TAGS = setOf(
    "address", "article", "aside", "blockquote", "dd", "div", "dl", "dt", "figcaption", "figure",
    "footer", "h1", "h2", "h3", "h4", "h5", "h6", "header", "hr", "li", "main", "ol", "p", "pre",
    "section", "table", "tbody", "td", "tfoot", "th", "thead", "tr", "ul",
)
