package tachiyomi.domain.storage.service

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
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
     * Creates every folder managed by the app and removes empty, numbered leftovers from older
     * runs. `UniFile.findFile()` is not reliable for every SAF provider: it builds a child URI from
     * `<parentId>/<name>`, which fails for providers with opaque document ids. When that happens,
     * `createDirectory()` asks the provider for "downloads" again and it answers "downloads (1)",
     * then "downloads (2)", and so on. Looking at the actual children avoids that.
     */
    private fun initializeDirectories(parent: UniFile) {
        parent.ensureDirectory(AUTOMATIC_BACKUPS_PATH)
        parent.ensureDirectory(LOCAL_SOURCE_PATH)
        parent.ensureDirectory(LOCAL_ANIMESOURCE_PATH)
        parent.ensureDirectory(LOCAL_NOVELSOURCE_PATH)
        parent.ensureDirectory(DOWNLOADS_PATH)?.let { DiskUtil.createNoMediaFile(it, context) }
        parent.ensureDirectory(MPV_CONFIG_PATH)?.let { mpvDir ->
            mpvDir.ensureDirectory(FONTS_PATH)
            mpvDir.ensureDirectory(SCRIPTS_PATH)
            mpvDir.ensureDirectory(SCRIPT_OPTS_PATH)
            mpvDir.ensureDirectory(SHADERS_PATH)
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
        return baseDir?.ensureDirectory(AUTOMATIC_BACKUPS_PATH)
    }

    fun getDownloadsDirectory(): UniFile? {
        return baseDir?.ensureDirectory(DOWNLOADS_PATH)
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
        return getStandaloneAppsDirectory()?.ensureDirectory(child)
    }

    private fun createStandaloneDirectories(parent: UniFile): UniFile? {
        val root = parent.ensureDirectory(STANDALONE_APPS_PATH) ?: return null
        root.ensureDirectory(STANDALONE_ANIME_PATH)
        root.ensureDirectory(STANDALONE_MANGA_PATH)
        root.ensureDirectory(STANDALONE_NOVEL_PATH)
        return root
    }

    fun getLocalMangaSourceDirectory(): UniFile? {
        return baseDir?.ensureDirectory(LOCAL_SOURCE_PATH)
    }

    fun getLocalAnimeSourceDirectory(): UniFile? {
        return baseDir?.ensureDirectory(LOCAL_ANIMESOURCE_PATH)
    }

    fun getLocalNovelSourceDirectory(): UniFile? {
        return baseDir?.ensureDirectory(LOCAL_NOVELSOURCE_PATH)
    }

    fun getFontsDirectory(): UniFile? {
        return getMPVConfigDirectory()?.ensureDirectory(FONTS_PATH)
    }

    fun getScriptsDirectory(): UniFile? {
        return getMPVConfigDirectory()?.ensureDirectory(SCRIPTS_PATH)
    }

    fun getScriptOptsDirectory(): UniFile? {
        return getMPVConfigDirectory()?.ensureDirectory(SCRIPT_OPTS_PATH)
    }

    fun getShadersDirectory(): UniFile? {
        return getMPVConfigDirectory()?.ensureDirectory(SHADERS_PATH)
    }

    fun getMPVConfigDirectory(): UniFile? {
        return baseDir?.ensureDirectory(MPV_CONFIG_PATH)
    }

    private fun cleanupNumberedDuplicateDirectories(parent: UniFile) {
        cleanupNumberedDuplicates(parent, MANAGED_ROOT_DIRECTORIES)
        parent.findExistingDirectory(MPV_CONFIG_PATH)?.let {
            cleanupNumberedDuplicates(it, MPV_SUB_DIRECTORIES)
        }
        parent.findExistingDirectory(STANDALONE_APPS_PATH)?.let {
            cleanupNumberedDuplicates(it, STANDALONE_SUB_DIRECTORIES)
        }
    }

    private fun cleanupNumberedDuplicates(parent: UniFile, names: Collection<String>) {
        val children = runCatching { parent.listFiles() }.getOrNull() ?: return
        for (child in children) {
            if (!child.isDirectory) continue
            val name = child.name ?: continue
            if (names.none { name.isNumberedDuplicateOf(it) }) continue
            deleteIfDisposableDuplicate(child)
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
            val children = runCatching { dir.listFiles() }.getOrNull() ?: continue
            val directories = children.filter { it.isDirectory }
            if (directories.size > 1) {
                val names = directories.mapNotNullTo(mutableSetOf()) { it.name?.trim() }
                for (child in directories) {
                    val name = child.name?.trim() ?: continue
                    val baseName = numberedDuplicateBase(name) ?: continue
                    if (baseName !in names) continue
                    deleteIfDisposableDuplicate(child)
                }
            }
            // Leaf folders with real files (a downloaded episode/chapter) have no nested copies
            // to look for, so skip their contents.
            val hasRealContent = children.any { !it.isDirectory && it.name?.isDisposableMarker() != true }
            if (depth >= MAX_CLEANUP_DEPTH || hasRealContent) continue
            for (child in directories) {
                if (runCatching { child.exists() }.getOrDefault(false)) {
                    pending.add(child to depth + 1)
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
        if (!dir.isDirectory) return false
        val children = runCatching { dir.listFiles() }.getOrNull() ?: return false
        return children.all { child ->
            if (child.isDirectory) {
                isDisposableTree(child)
            } else {
                child.name?.isDisposableMarker() == true
            }
        }
    }

    private fun deleteTreeContents(dir: UniFile): Boolean {
        val children = runCatching { dir.listFiles() }.getOrNull() ?: return false
        for (child in children) {
            if (child.isDirectory && !deleteTreeContents(child)) return false
            val deleted = runCatching { child.delete() }.getOrDefault(false)
            if (!deleted && runCatching { child.exists() }.getOrDefault(true)) return false
        }
        return true
    }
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

private fun UniFile.findExistingDirectory(name: String): UniFile? {
    return runCatching { listFiles() }.getOrNull()
        ?.firstOrNull { it.isDirectory && it.name?.trim() == name }
        ?: runCatching { findFile(name) }.getOrNull()?.takeIf { it.isDirectory }
}

/**
 * Returns the directory with exactly [name], creating it only when it does not exist.
 *
 * `listFiles()` is checked before `findFile()` because the latter builds a child URI from the
 * parent document id and fails on SAF providers with opaque ids. Some providers still answer
 * `createDirectory("downloads")` with `downloads (1)` when the name is already taken. A numbered
 * copy is never returned: the real folder is looked up again, or the empty copy is deleted so
 * every later call cannot stack `downloads (2)`, `downloads (3)`... (the original may be hidden
 * from the provider's child listing). If the parent cannot be listed (for example after losing
 * its URI permission), nothing is created.
 */
fun UniFile.ensureDirectory(name: String): UniFile? {
    val children = runCatching { listFiles() }.getOrNull() ?: return null
    children.firstOrNull { it.isDirectory && it.name?.trim() == name }?.let { return it }
    findExistingDirectory(name)?.let { return it }
    val created = runCatching { createDirectory(name) }.getOrNull() ?: return null
    val createdName = created.name?.trim()
    if (createdName == name) return created
    if (createdName != null && createdName.isNumberedDuplicateOf(name)) {
        val existing = findExistingDirectory(name)
        runCatching { created.delete() }
        return existing
    }
    val existing = findExistingDirectory(name)
    if (existing != null) {
        runCatching { created.delete() }
        return existing
    }
    return created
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
