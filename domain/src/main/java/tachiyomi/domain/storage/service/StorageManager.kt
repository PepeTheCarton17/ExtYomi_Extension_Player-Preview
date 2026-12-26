package tachiyomi.domain.storage.service

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.net.toUri
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.util.storage.DiskUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import java.io.File

class StorageManager(
    private val context: Context,
    storagePreferences: StoragePreferences,
) {

    private val scope = CoroutineScope(Dispatchers.IO)

    private var baseDir: UniFile? = getBaseDir(storagePreferences.baseStorageDirectory().get())

    private val _changes: Channel<Unit> = Channel(Channel.UNLIMITED)
    val changes = _changes.receiveAsFlow()
        .shareIn(scope, SharingStarted.Lazily, 1)

    init {
        // Only the generator needs the `standalone` output folders. They are created on demand by
        // getStandaloneAppsDirectory(), so a generated app never creates them in its own storage.
        baseDir?.let(::initializeDirectories)
        storagePreferences.baseStorageDirectory().changes()
            .drop(1)
            .distinctUntilChanged()
            .onEach { uri ->
                baseDir = getBaseDir(uri)
                baseDir?.let(::initializeDirectories)
                _changes.send(Unit)
            }
            .launchIn(scope)
    }

    private fun getBaseDir(uri: String): UniFile? {
        return runCatching {
            val parsed = uri.toUri()
            // A SAF tree the app cannot read and write would only produce Permission Denial
            // errors; older standalone builds also answered those failures by asking the provider
            // to create `name (1)`, `name (2)`... on every launch. Treat it as unavailable instead.
            if (!hasReadWriteAccess(parsed)) return null
            UniFile.fromUri(context, parsed)
                .takeIf { it?.exists() == true }
        }.getOrNull()
    }

    private fun hasReadWriteAccess(uri: Uri): Boolean {
        if (uri.scheme != "content") return true
        val resolver = context.contentResolver
        val read = context.checkCallingOrSelfUriPermission(
            uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION,
        ) == PackageManager.PERMISSION_GRANTED
        val write = context.checkCallingOrSelfUriPermission(
            uri,
            Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        ) == PackageManager.PERMISSION_GRANTED
        if (read && write) return true
        val key = uri.toString()
        return resolver.persistedUriPermissions.any { permission ->
            permission.isReadPermission &&
                permission.isWritePermission &&
                (
                    permission.uri == uri ||
                        key.startsWith(permission.uri.toString().trimEnd('/') + "/")
                    )
        }
    }

    /**
     * Creates every folder managed by the app and removes empty, numbered leftovers. SAF providers
     * can answer `createDirectory("downloads")` with `downloads (1)` when `findFile()` cannot see
     * the existing folder; using the provider's child query directly (and never creating when the
     * folder list cannot be read) avoids stacking numbered copies on every launch.
     */
    private fun initializeDirectories(parent: UniFile) {
        parent.ensureDirectory(AUTOMATIC_BACKUPS_PATH, context)
        parent.ensureDirectory(LOCAL_SOURCE_PATH, context)
        parent.ensureDirectory(LOCAL_ANIMESOURCE_PATH, context)
        parent.ensureDirectory(LOCAL_NOVELSOURCE_PATH, context)
        parent.ensureDirectory(DOWNLOADS_PATH, context)?.let { DiskUtil.createNoMediaFile(it, context) }
        parent.ensureDirectory(MPV_CONFIG_PATH, context)?.let { mpvDir ->
            mpvDir.ensureDirectory(FONTS_PATH, context)
            mpvDir.ensureDirectory(SCRIPTS_PATH, context)
            mpvDir.ensureDirectory(SCRIPT_OPTS_PATH, context)
            mpvDir.ensureDirectory(SHADERS_PATH, context)
        }
        scope.launch {
            runCatching {
                cleanupNumberedDuplicateDirectories(parent)
                cleanupNestedNumberedDuplicates(parent)
            }.onFailure { e ->
                logcat(LogPriority.WARN, e) { "Failed to clean duplicate storage folders" }
            }
        }
    }

    fun getAutomaticBackupsDirectory(): UniFile? {
        return baseDir?.ensureDirectory(AUTOMATIC_BACKUPS_PATH, context)
    }

    fun getDownloadsDirectory(): UniFile? {
        return baseDir?.ensureDirectory(DOWNLOADS_PATH, context)
    }

    fun getStandaloneAppsDirectory(): UniFile? {
        return baseDir?.let(::createStandaloneDirectories)
    }

    /** Suggested output folder for a standalone, by content kind. */
    fun getStandaloneAppsDirectory(kind: String): UniFile? {
        val child = when (kind) {
            "anime" -> STANDALONE_ANIME_PATH
            "manga" -> STANDALONE_MANGA_PATH
            "novel" -> STANDALONE_NOVEL_PATH
            else -> return getStandaloneAppsDirectory()
        }
        return getStandaloneAppsDirectory()?.ensureDirectory(child, context)
    }

    private fun createStandaloneDirectories(parent: UniFile): UniFile? {
        val root = parent.ensureDirectory(STANDALONE_APPS_PATH, context) ?: return null
        root.ensureDirectory(STANDALONE_ANIME_PATH, context)
        root.ensureDirectory(STANDALONE_MANGA_PATH, context)
        root.ensureDirectory(STANDALONE_NOVEL_PATH, context)
        return root
    }

    fun getLocalMangaSourceDirectory(): UniFile? {
        return baseDir?.ensureDirectory(LOCAL_SOURCE_PATH, context)
    }

    fun getLocalAnimeSourceDirectory(): UniFile? {
        return baseDir?.ensureDirectory(LOCAL_ANIMESOURCE_PATH, context)
    }

    fun getLocalNovelSourceDirectory(): UniFile? {
        return baseDir?.ensureDirectory(LOCAL_NOVELSOURCE_PATH, context)
    }

    fun getFontsDirectory(): UniFile? {
        return getMPVConfigDirectory()?.ensureDirectory(FONTS_PATH, context)
    }

    fun getScriptsDirectory(): UniFile? {
        return getMPVConfigDirectory()?.ensureDirectory(SCRIPTS_PATH, context)
    }

    fun getScriptOptsDirectory(): UniFile? {
        return getMPVConfigDirectory()?.ensureDirectory(SCRIPT_OPTS_PATH, context)
    }

    fun getShadersDirectory(): UniFile? {
        return getMPVConfigDirectory()?.ensureDirectory(SHADERS_PATH, context)
    }

    fun getMPVConfigDirectory(): UniFile? {
        return baseDir?.ensureDirectory(MPV_CONFIG_PATH, context)
    }

    private fun listChildren(dir: UniFile): List<StorageChild>? {
        if (dir.uri.scheme == ContentResolver.SCHEME_CONTENT) {
            return querySafChildren(context, dir)
        }
        return rawChildren(dir)
    }

    private fun cleanupNumberedDuplicateDirectories(parent: UniFile) {
        val children = listChildren(parent) ?: return
        cleanupNumberedDuplicates(children, MANAGED_ROOT_DIRECTORIES)
        children.firstOrNull { it.isDirectory && it.name.trim() == MPV_CONFIG_PATH }?.let { mpvDir ->
            listChildren(mpvDir.file)?.let { cleanupNumberedDuplicates(it, MPV_SUB_DIRECTORIES) }
        }
        children.firstOrNull { it.isDirectory && it.name.trim() == STANDALONE_APPS_PATH }?.let { standalone ->
            listChildren(standalone.file)?.let { cleanupNumberedDuplicates(it, STANDALONE_SUB_DIRECTORIES) }
        }
    }

    private fun cleanupNumberedDuplicates(children: List<StorageChild>, names: Collection<String>) {
        for (child in children) {
            if (!child.isDirectory) continue
            val name = child.name.trim()
            if (names.none { name.isNumberedDuplicateOf(it) }) continue
            deleteIfDisposableDuplicate(child.file)
        }
    }

    /**
     * Removes empty numbered copies anywhere under the base folder, such as
     * `downloads/<source>/<title> (1)` or `local/<title> (2)` left by older builds. Only folders
     * whose matching original sibling exists and whose whole subtree has no real content are
     * touched. Runs in the background so a large downloads library does not delay startup.
     */
    private fun cleanupNestedNumberedDuplicates(root: UniFile) {
        val pending = ArrayDeque<Pair<UniFile, Int>>()
        pending.add(root to 0)
        while (pending.isNotEmpty()) {
            val (dir, depth) = pending.removeFirst()
            val children = listChildren(dir) ?: continue
            val directories = children.filter { it.isDirectory }
            if (directories.size > 1) {
                val names = directories.mapTo(mutableSetOf()) { it.name.trim() }
                for (child in directories) {
                    val name = child.name.trim()
                    val baseName = numberedDuplicateBase(name) ?: continue
                    if (baseName !in names) continue
                    deleteIfDisposableDuplicate(child.file)
                }
            }
            // Leaf folders with real files (a downloaded episode/chapter) have no nested copies
            // to look for, so skip their contents.
            val hasRealContent = children.any { !it.isDirectory && !it.name.isDisposableMarker() }
            if (depth >= MAX_CLEANUP_DEPTH || hasRealContent) continue
            for (child in directories) {
                if (runCatching { child.file.exists() }.getOrDefault(false)) {
                    pending.add(child.file to depth + 1)
                }
            }
        }
    }

    /**
     * Deletes a numbered duplicate only when its whole subtree holds nothing useful: empty
     * folders and `.nomedia` markers left behind by older startups. Any real content keeps the
     * folder untouched.
     */
    private fun deleteIfDisposableDuplicate(dir: UniFile) {
        if (!isDisposableTree(dir)) return
        deleteTreeContents(dir)
        // SAF providers can keep advertising a numbered document after the file is gone; a
        // failed delete must not abort the rest of the cleanup.
        runCatching { dir.delete() }
    }

    private fun isDisposableTree(dir: UniFile): Boolean {
        val children = listChildren(dir) ?: return false
        return children.all { child ->
            if (child.isDirectory) {
                isDisposableTree(child.file)
            } else {
                child.name.isDisposableMarker()
            }
        }
    }

    private fun deleteTreeContents(dir: UniFile): Boolean {
        val children = listChildren(dir) ?: return false
        for (child in children) {
            if (child.isDirectory && !deleteTreeContents(child.file)) return false
            val deleted = runCatching { child.file.delete() }.getOrDefault(false)
            if (!deleted && runCatching { child.file.exists() }.getOrDefault(true)) return false
        }
        return true
    }
}

private data class StorageChild(
    val file: UniFile,
    val name: String,
    val isDirectory: Boolean,
)

private fun rawChildren(dir: UniFile): List<StorageChild>? {
    val files = runCatching { dir.listFiles() }.getOrNull() ?: return null
    return files.mapNotNull { file ->
        val name = runCatching { file.name }.getOrNull() ?: return@mapNotNull null
        StorageChild(
            file = file,
            name = name,
            isDirectory = runCatching { file.isDirectory }.getOrDefault(false),
        )
    }
}

/**
 * Reads the children of a SAF document with the provider's own child query. Unlike UniFile's
 * `listFiles()`, which returns an empty array when the query throws, this returns `null` when the
 * provider could not be listed so callers can avoid creating anything in that case.
 */
private fun querySafChildren(context: Context, parent: UniFile): List<StorageChild>? {
    val treeUri = parent.uri
    val parentDocId = documentIdOf(treeUri) ?: return null
    if (runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.isFailure) return null
    val resolver = context.contentResolver
    val childrenUri = runCatching {
        DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
    }.getOrNull() ?: return null
    val projections = listOf(
        arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        ),
        null,
    )
    for (projection in projections) {
        val rows = runCatching {
            resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                if (idIndex < 0) error("Child query has no document id column")
                val nameIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val result = mutableListOf<StorageChild>()
                while (cursor.moveToNext()) {
                    val docId = cursor.getString(idIndex) ?: continue
                    val childUri = runCatching {
                        DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                    }.getOrNull() ?: continue
                    val childFile = UniFile.fromUri(context, childUri) ?: continue
                    val rowName = if (nameIndex >= 0 && !cursor.isNull(nameIndex)) {
                        cursor.getString(nameIndex)
                    } else {
                        null
                    }
                    val displayName = rowName ?: querySafDocumentString(
                        resolver,
                        childUri,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    ) ?: continue
                    val rowMime = if (mimeIndex >= 0 && !cursor.isNull(mimeIndex)) {
                        cursor.getString(mimeIndex)
                    } else {
                        null
                    }
                    val mimeType = rowMime ?: querySafDocumentString(
                        resolver,
                        childUri,
                        DocumentsContract.Document.COLUMN_MIME_TYPE,
                    )
                    val isDirectory = when (mimeType) {
                        DocumentsContract.Document.MIME_TYPE_DIR -> true
                        null -> runCatching { childFile.isDirectory }.getOrDefault(false)
                        else -> false
                    }
                    result.add(StorageChild(childFile, displayName, isDirectory))
                }
                result
            } ?: error("Child query returned no cursor")
        }.getOrNull()
        if (rows != null) return rows
    }
    return null
}

private fun querySafDocumentString(
    resolver: ContentResolver,
    documentUri: Uri,
    column: String,
): String? = runCatching {
    resolver.query(documentUri, arrayOf(column), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getString(0) else null
    }
}.getOrNull()

private fun documentIdOf(uri: Uri): String? {
    return runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()
        ?: runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
}

private fun ensureSafDirectory(context: Context, parent: UniFile, name: String): UniFile? {
    val resolver = context.contentResolver
    val children = querySafChildren(context, parent) ?: run {
        parent.logcat(LogPriority.WARN) { "Could not list SAF directory before creating '$name'" }
        return null
    }
    children.firstOrNull { it.isDirectory && it.name.trim() == name }?.let { return it.file }
    // Some providers have path-style ids that `findFile()` still resolves even when a child list
    // is incomplete; use it before asking the provider to create anything.
    runCatching { parent.findFile(name) }.getOrNull()?.takeIf { it.isDirectory }?.let { return it }

    val createdUri = createSafDirectory(context, parent, name) ?: return null
    val createdName = querySafDocumentString(
        resolver,
        createdUri,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
    )?.trim()
    if (createdName == name) {
        return UniFile.fromUri(context, createdUri)
    }

    // The provider renamed the new folder (typically `name (1)`): use the original if it exists.
    parent.logcat(LogPriority.WARN) { "SAF provider renamed '$name' to '${createdName.orEmpty()}'" }
    val existing = querySafChildren(context, parent)
        ?.firstOrNull { it.isDirectory && it.name.trim() == name }
        ?.file
        ?: runCatching { parent.findFile(name) }.getOrNull()?.takeIf { it.isDirectory }
    if (existing != null) {
        runCatching { DocumentsContract.deleteDocument(resolver, createdUri) }
        return existing
    }

    // No visible original: try to give the new folder its exact name again. If that is not
    // possible, delete it instead of leaving another numbered copy behind.
    val renamedUri = runCatching {
        DocumentsContract.renameDocument(resolver, createdUri, name)
    }.getOrNull()
    if (renamedUri != null) {
        val renamedName = querySafDocumentString(
            resolver,
            renamedUri,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        )?.trim()
        if (renamedName == name) {
            UniFile.fromUri(context, renamedUri)?.let { return it }
        }
        runCatching { DocumentsContract.deleteDocument(resolver, renamedUri) }
    }
    runCatching { DocumentsContract.deleteDocument(resolver, createdUri) }
    return null
}

private fun createSafDirectory(context: Context, parent: UniFile, name: String): Uri? {
    val treeUri = parent.uri
    val parentDocId = documentIdOf(treeUri) ?: return null
    val parentDocumentUri = runCatching {
        DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
    }.getOrNull() ?: return null
    return runCatching {
        DocumentsContract.createDocument(
            context.contentResolver,
            parentDocumentUri,
            DocumentsContract.Document.MIME_TYPE_DIR,
            name,
        )
    }.getOrNull()
}

internal fun String.isNumberedDuplicateOf(base: String): Boolean {
    if (!startsWith(base)) return false
    val suffix = substring(base.length)
    return suffix.matches(NUMBERED_SUFFIX_REGEX)
}

internal fun numberedDuplicateBase(name: String): String? {
    val match = NUMBERED_DUPLICATE_REGEX.matchEntire(name) ?: return null
    return match.groupValues[1].trim().ifEmpty { null }
}

private fun String.isDisposableMarker(): Boolean =
    this == NOMEDIA_FILE || (startsWith("$NOMEDIA_FILE (") && endsWith(")"))

/**
 * Returns the directory with exactly [name], creating it only when it does not exist.
 *
 * For SAF trees the provider's own child query is used instead of `UniFile.listFiles()` /
 * `findFile()`, because some providers hide existing folders from those helpers and then answer
 * `createDirectory("downloads")` with `downloads (1)`. A numbered copy is never returned or kept:
 * the original is looked up again, or the new folder is renamed/deleted. If the parent cannot be
 * listed (permission lost, provider error), nothing is created.
 */
fun UniFile.ensureDirectory(name: String, context: Context? = null): UniFile? {
    val scheme = uri.scheme
    if (scheme == null || scheme == ContentResolver.SCHEME_FILE) {
        val dir = DiskUtil.resolveStorageFile(this) ?: return null
        if (!dir.isDirectory) return null
        val child = File(dir, name)
        if (child.isDirectory) return UniFile.fromFile(child)
        if (child.exists()) return null
        if (!child.mkdir() && !child.isDirectory) return null
        return UniFile.fromFile(child)
    }
    if (scheme == ContentResolver.SCHEME_CONTENT && context != null) {
        return ensureSafDirectory(context, this, name)
    }
    val children = rawChildren(this) ?: return null
    children.firstOrNull { it.isDirectory && it.name.trim() == name }?.let { return it.file }
    return null
}

private const val NOMEDIA_FILE = ".nomedia"
private const val MAX_CLEANUP_DEPTH = 5
private val NUMBERED_SUFFIX_REGEX = Regex("""\s*\(\d+\)""")
private val NUMBERED_DUPLICATE_REGEX = Regex("""^(.*\S)\s*\(\d+\)$""")

private val MANAGED_ROOT_DIRECTORIES = listOf(
    AUTOMATIC_BACKUPS_PATH,
    DOWNLOADS_PATH,
    STANDALONE_APPS_PATH,
    LOCAL_SOURCE_PATH,
    LOCAL_ANIMESOURCE_PATH,
    LOCAL_NOVELSOURCE_PATH,
    MPV_CONFIG_PATH,
)

private val MPV_SUB_DIRECTORIES = listOf(
    FONTS_PATH,
    SCRIPTS_PATH,
    SCRIPT_OPTS_PATH,
    SHADERS_PATH,
)

private val STANDALONE_SUB_DIRECTORIES = listOf(
    STANDALONE_ANIME_PATH,
    STANDALONE_MANGA_PATH,
    STANDALONE_NOVEL_PATH,
)

private const val AUTOMATIC_BACKUPS_PATH = "autobackup"
private const val DOWNLOADS_PATH = "downloads"
private const val STANDALONE_APPS_PATH = "standalone"
private const val STANDALONE_ANIME_PATH = "anime"
private const val STANDALONE_MANGA_PATH = "manga"
private const val STANDALONE_NOVEL_PATH = "novelas"
private const val LOCAL_SOURCE_PATH = "local"
private const val LOCAL_ANIMESOURCE_PATH = "localanime"
private const val LOCAL_NOVELSOURCE_PATH = "localnovel"
private const val MPV_CONFIG_PATH = "mpv-config"
private const val FONTS_PATH = "fonts"
const val SCRIPTS_PATH = "scripts"
const val SCRIPT_OPTS_PATH = "script-opts"
private const val SHADERS_PATH = "shaders"
