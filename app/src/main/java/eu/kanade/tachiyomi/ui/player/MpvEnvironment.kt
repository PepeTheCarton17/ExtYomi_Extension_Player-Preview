package eu.kanade.tachiyomi.ui.player

import android.content.Context
import android.content.res.AssetManager
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.ui.player.settings.AdvancedPlayerPreferences
import `is`.xyz.mpv.MPVLib
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.domain.storage.service.ensureDirectory
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Shared libmpv environment for the player and for any other surface that wants to play video with
 * the same engine (the Home hero preview). The files live under `filesDir/mpv`, exactly where the
 * player has always used them, so both callers get identical scripts, shaders, fonts and CA bundle.
 */
object MpvEnvironment {
    const val MPV_DIR = "mpv"
    private const val MPV_FONTS_DIR = "fonts"
    private const val MPV_SCRIPTS_DIR = "scripts"
    private const val MPV_SCRIPTS_OPTS_DIR = "script-opts"
    private const val MPV_SHADERS_DIR = "shaders"

    /** The surface that created the (single, process-wide) libmpv instance. */
    @Volatile
    private var owner: AniyomiMPVView? = null

    /**
     * Writes the shared mpv configuration (user mpv.conf/input.conf, scripts, shaders and the bundled
     * assets) and returns the directory to use as libmpv's config dir.
     */
    fun prepare(
        context: Context,
        advancedPreferences: AdvancedPlayerPreferences,
        storageManager: StorageManager,
    ): UniFile {
        val mpvDir = UniFile.fromFile(context.filesDir)!!.ensureDirectory(MPV_DIR)!!

        val mpvConfFile = mpvDir.createFile("mpv.conf")!!
        advancedPreferences.mpvConf().get().let { mpvConfFile.writeText(it) }
        val mpvInputFile = mpvDir.createFile("input.conf")!!
        advancedPreferences.mpvInput().get().let { mpvInputFile.writeText(it) }

        copyUserFiles(context, mpvDir, advancedPreferences, storageManager)
        copyAssets(context, mpvDir)

        return mpvDir
    }

    /**
     * Starts libmpv for [view]. libmpv here is a process-wide instance, so callers must release it
     * (view.destroy()) before another surface, such as the player, initializes its own.
     *
     * Serialized with [releaseIfOwner]: the hero and the player can hand libmpv over at the same
     * moment (long-press to open the player), and initializing while the previous instance is still
     * being destroyed crashed the process.
     */
    @Synchronized
    fun start(
        view: AniyomiMPVView,
        context: Context,
        configDir: UniFile,
        verboseLogging: Boolean,
        force: Boolean = false,
    ): Boolean {
        // mpv_initialize aborts the process if the global engine is already initialized. A second
        // surface (the Home hero composing behind the player) must never try to initialize it.
        val previous = owner
        if (previous === view) {
            // Reinitializing the same surface: release the old instance first.
            runCatching { view.destroy() }
            owner = null
        } else if (previous != null) {
            if (!force) {
                logcat(LogPriority.WARN) {
                    "MpvEnvironment: refusing to start, another surface owns libmpv"
                }
                return false
            }
            runCatching { previous.destroy() }
            owner = null
        }
        view.initialize(
            configDir = configDir.filePath!!,
            cacheDir = context.cacheDir.path,
            logLvl = if (verboseLogging) "info" else "warn",
        )
        // These options need an initialized instance; setting them before it logged
        // "mpv is not initialized" and silently dropped them.
        MPVLib.setOptionString("sub-ass-force-margins", "yes")
        MPVLib.setOptionString("sub-use-margins", "yes")
        owner = view
        return true
    }

    /** True while [view] is the surface that owns the current libmpv instance. */
    fun isOwner(view: AniyomiMPVView): Boolean = owner === view

    /**
     * Destroys libmpv only if [view] still owns it. A surface that was detached while another one
     * (the player) already created its own instance must never stop or destroy that one.
     */
    @Synchronized
    fun releaseIfOwner(view: AniyomiMPVView) {
        if (owner !== view) return
        // Destroy before clearing the owner: a concurrent start waits for this to finish and then
        // initializes a fresh instance, instead of initializing one that this call destroys.
        runCatching { view.destroy() }
        owner = null
    }

    private fun UniFile.writeText(text: String) {
        this.openOutputStream().use {
            it.write(text.toByteArray())
        }
    }

    private fun copyUserFiles(
        context: Context,
        mpvDir: UniFile,
        advancedPreferences: AdvancedPlayerPreferences,
        storageManager: StorageManager,
    ) {
        // First, delete all present scripts
        val scriptsDir = { mpvDir.ensureDirectory(MPV_SCRIPTS_DIR) }
        val scriptOptsDir = { mpvDir.ensureDirectory(MPV_SCRIPTS_OPTS_DIR) }
        val shadersDir = { mpvDir.ensureDirectory(MPV_SHADERS_DIR) }

        scriptsDir()?.delete()
        scriptOptsDir()?.delete()
        shadersDir()?.delete()

        // Then, copy the user files from the Aniyomi directory
        if (advancedPreferences.mpvUserFiles().get()) {
            storageManager.getScriptsDirectory()?.listFiles()?.forEach { file ->
                val outFile = scriptsDir()?.createFile(file.name)
                outFile?.let {
                    file.openInputStream().copyTo(it.openOutputStream())
                }
            }
            storageManager.getScriptOptsDirectory()?.listFiles()?.forEach { file ->
                val outFile = scriptOptsDir()?.createFile(file.name)
                outFile?.let {
                    file.openInputStream().copyTo(it.openOutputStream())
                }
            }
            storageManager.getShadersDirectory()?.listFiles()?.forEach { file ->
                val outFile = shadersDir()?.createFile(file.name)
                outFile?.let {
                    file.openInputStream().copyTo(it.openOutputStream())
                }
            }
        }

        // Copy over the bridge file
        val luaFile = scriptsDir()?.createFile("aniyomi.lua")
        val luaBridge = context.assets.open("aniyomi.lua")
        luaFile?.openOutputStream()?.bufferedWriter()?.use { scriptLua ->
            luaBridge.bufferedReader().use { scriptLua.write(it.readText()) }
        }
    }

    private fun copyAssets(context: Context, mpvDir: UniFile) {
        val assetManager = context.assets
        val files = arrayOf("cacert.pem")
        for (filename in files) {
            var ins: InputStream? = null
            var out: OutputStream? = null
            try {
                ins = assetManager.open(filename, AssetManager.ACCESS_STREAMING)
                val outFile = mpvDir.findFile(filename)
                    ?: mpvDir.createFile(filename)
                    ?: throw IOException("Could not create $filename")
                // Note that .available() officially returns an *estimated* number of bytes available
                // this is only true for generic streams, asset streams return the full file size
                if (outFile.length() == ins.available().toLong()) {
                    logcat(LogPriority.VERBOSE) { "Skipping copy of asset file (exists same size): $filename" }
                    continue
                }
                out = outFile.openOutputStream()
                ins.copyTo(out)
                logcat(LogPriority.WARN) { "Copied asset file: $filename" }
            } catch (e: IOException) {
                logcat(LogPriority.ERROR, e) { "Failed to copy asset file: $filename" }
            } finally {
                ins?.close()
                out?.close()
            }
        }
    }

    /** Fonts directory used by libmpv for both subtitles and the OSD. */
    fun fontsDirectory(configDir: UniFile): UniFile = configDir.ensureDirectory(MPV_FONTS_DIR)!!
}
