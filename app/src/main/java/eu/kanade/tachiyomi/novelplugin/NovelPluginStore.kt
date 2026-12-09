package eu.kanade.tachiyomi.novelplugin

import android.content.Context
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * File-backed plugin store. Deliberately avoids Room/Storio: installed plugin metadata is
 * disposable and can always be re-downloaded from its repository.
 *
 * Layout (under no-backup storage so metadata/code never enters cloud backups):
 *   novel_plugins/<id>.json
 *   novel_plugins/<id>-<sha256>.js
 */
internal class NovelPluginStore(
    context: Context,
    private val json: Json,
) {
    private val root = File(context.noBackupFilesDir, "novel_plugins")

    fun installed(): List<InstalledNovelPlugin> {
        if (!root.isDirectory) return emptyList()
        val metadataFiles = root.listFiles { file -> file.isFile && file.extension == "json" }.orEmpty()
        return metadataFiles
            .mapNotNull { metadata ->
                runCatching {
                    pluginRequire(metadata.length() in 1L..MAX_METADATA_BYTES) {
                        "Plugin metadata is empty or too large"
                    }
                    val installed = json.decodeFromString<InstalledNovelPlugin>(metadata.readText())
                    // Installed plugins are already on disk; tolerate legacy http repos/code so an
                    // old plugin is not silently dropped (new installs still require HTTPS).
                    installed.descriptor.validate(installed.repositoryUrl, requireHttps = false)
                    pluginRequire(isSafeCodeFile(installed)) { "Unsafe plugin code path" }
                    val code = File(root, installed.codeFile)
                    pluginRequire(code.isFile && code.length() in 1L..MAX_PLUGIN_BYTES) {
                        "Plugin code is missing or too large"
                    }
                    pluginRequire(sha256Hex(code.readBytes()) == installed.codeSha256.lowercase()) {
                        "Plugin code checksum does not match"
                    }
                    installed
                }.onFailure {
                    logcat(LogPriority.WARN, it) {
                        "Ignoring installed novel plugin metadata ${metadata.name}"
                    }
                }.getOrNull()
            }
            .distinctBy { it.descriptor.id }
            .sortedWith(compareBy({ it.descriptor.normalizedLanguage() }, { it.descriptor.name }))
    }

    fun readCode(plugin: InstalledNovelPlugin): String {
        requireValidPluginId(plugin.descriptor.id)
        pluginRequire(isSafeCodeFile(plugin)) { "Unsafe plugin code path" }
        val file = File(root, plugin.codeFile)
        pluginRequire(file.isFile && file.length() in 1L..MAX_PLUGIN_BYTES) {
            "Plugin ${plugin.descriptor.id} code is missing or too large"
        }
        val bytes = file.readBytes()
        pluginRequire(sha256Hex(bytes) == plugin.codeSha256.lowercase()) {
            "Plugin ${plugin.descriptor.id} checksum does not match"
        }
        return bytes.toString(Charsets.UTF_8)
    }

    fun install(
        descriptor: NovelPluginDescriptor,
        repositoryUrl: String,
        code: ByteArray,
    ): InstalledNovelPlugin {
        descriptor.validate(repositoryUrl)
        pluginRequire(code.size in 1..MAX_PLUGIN_BYTES.toInt()) { "Plugin code is empty or too large" }
        pluginRequire(code.toString(Charsets.UTF_8).isNotBlank()) { "Plugin code is blank" }
        val hash = sha256Hex(code)
        descriptor.sha256?.let {
            pluginRequire(hash.equals(it, ignoreCase = true)) {
                "Plugin ${descriptor.id} does not match its published sha256"
            }
        }

        val installed = InstalledNovelPlugin(
            descriptor = descriptor,
            repositoryUrl = repositoryUrl,
            installedAt = System.currentTimeMillis(),
            codeSha256 = hash,
        )
        pluginRequire(isSafeCodeFile(installed)) { "Unsafe plugin code path" }

        // The previous file of THIS plugin, so updates do not accumulate old versions. Never scan
        // by id prefix: ids such as `mtlnovel` and `mtlnovel-fr` would delete each other's code.
        val previous = readInstalledMetadata(descriptor.id)
            ?.takeIf { it.descriptor.id == descriptor.id }
            ?.takeIf(::isSafeCodeFile)
            ?.takeIf { it.codeFile != installed.codeFile }

        val codeFile = File(root, installed.codeFile)
        val codeAlreadyValid = codeFile.isFile &&
            codeFile.length() == code.size.toLong() &&
            runCatching { sha256Hex(codeFile.readBytes()) == hash }.getOrDefault(false)
        if (!codeAlreadyValid) {
            atomicWrite(codeFile, code)
        }

        try {
            atomicWrite(
                File(root, "${descriptor.id}.json"),
                json.encodeToString(installed).toByteArray(Charsets.UTF_8),
            )
        } catch (error: Exception) {
            if (!codeAlreadyValid) codeFile.delete()
            throw error
        }

        // Only after the new metadata is committed, drop the superseded file.
        previous?.let { old -> File(root, old.codeFile).takeIf(File::isFile)?.delete() }

        return installed
    }

    fun uninstall(pluginId: String) {
        requireValidPluginId(pluginId)
        // Resolve the exact file from metadata instead of matching by name prefix.
        readInstalledMetadata(pluginId)
            ?.takeIf { it.descriptor.id == pluginId }
            ?.takeIf(::isSafeCodeFile)
            ?.let { plugin -> File(root, plugin.codeFile).takeIf(File::isFile)?.delete() }
        File(root, "$pluginId.json").takeIf(File::exists)?.delete()
    }

    /** Raw metadata read used for cleanup; it does not require the code file to exist. */
    private fun readInstalledMetadata(pluginId: String): InstalledNovelPlugin? {
        val metadata = File(root, "$pluginId.json")
        if (!metadata.isFile || metadata.length() !in 1L..MAX_METADATA_BYTES) return null
        return runCatching {
            json.decodeFromString<InstalledNovelPlugin>(metadata.readText())
        }.getOrNull()
    }

    private fun isSafeCodeFile(plugin: InstalledNovelPlugin): Boolean {
        val id = plugin.descriptor.id
        val checksum = plugin.codeSha256.lowercase()
        return CHECKSUM_PATTERN.matches(checksum) && plugin.codeFile == "$id-$checksum.js"
    }

    private fun atomicWrite(
        target: File,
        bytes: ByteArray,
    ) {
        root.mkdirs()
        val temporary = File.createTempFile(".${target.name}.", ".tmp", root)
        try {
            FileOutputStream(temporary).use { output ->
                output.write(bytes)
                output.fd.sync()
            }
            val source = temporary.toPath()
            val destination = target.toPath()
            try {
                Files.move(
                    source,
                    destination,
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(source, destination, StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (error: Exception) {
            throw NovelPluginException("Unable to write ${target.name}", error)
        } finally {
            temporary.delete()
        }
    }

    companion object {
        const val MAX_PLUGIN_BYTES = 8L * 1024 * 1024
        private const val MAX_METADATA_BYTES = 1L * 1024 * 1024
        private val CHECKSUM_PATTERN = Regex("[a-f0-9]{64}")
    }
}
