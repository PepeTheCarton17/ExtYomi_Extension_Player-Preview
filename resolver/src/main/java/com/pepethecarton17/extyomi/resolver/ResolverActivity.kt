package com.pepethecarton17.extyomi.resolver

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.yausername.youtubedl_android.YoutubeDL
import java.util.concurrent.Executors

/**
 * Small maintenance screen for the resolver module: yt-dlp version, update channel and removal.
 * The actual resolving is done by ResolverService for ExtYomi.
 */
class ResolverActivity : Activity() {

    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var versionView: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val padding = dp(24)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(padding, padding, padding, padding)
        }
        root.addView(
            TextView(this).apply {
                text = "URL Module"
                textSize = 24f
                gravity = Gravity.CENTER
            },
        )
        root.addView(
            TextView(this).apply {
                text =
                    "Módulo de resolución externa (yt-dlp). ExtYomi lo usa para enlaces que no son vídeo, imagen o EPUB directos."
                textSize = 15f
                gravity = Gravity.CENTER
                setPadding(0, dp(16), 0, dp(16))
            },
        )
        versionView = TextView(this).apply {
            text = "Módulo ${BuildConfig.VERSION_NAME}"
            textSize = 16f
            gravity = Gravity.CENTER
        }
        root.addView(versionView)
        root.addView(
            button("Actualizar yt-dlp") {
                updateYtDlp()
            },
        )
        root.addView(
            button("Abrir ExtYomi") {
                openExtYomi()
            },
        )
        root.addView(
            button("Desinstalar módulo") {
                startActivity(
                    Intent(Intent.ACTION_DELETE, Uri.parse("package:$packageName")),
                )
            },
        )
        root.addView(
            TextView(this).apply {
                text = "Este módulo usa yt-dlp y Python, y se distribuye bajo GPL-3.0. ExtYomi no incluye este código."
                textSize = 12f
                gravity = Gravity.CENTER
                setPadding(0, dp(24), 0, 0)
            },
        )
        setContentView(root)
        refreshVersion()
    }

    private fun button(label: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(12) }
        }
    }

    private fun refreshVersion() {
        val module = "Módulo ${BuildConfig.VERSION_NAME}"
        versionView.text = module
        worker.execute {
            YtDlpMaintenance.ensureFresh(applicationContext)
            val ytdlp = runCatching { YoutubeDL.version(this) }.getOrNull()
            runOnUiThread {
                versionView.text = if (ytdlp.isNullOrBlank()) module else "$module\n yt-dlp $ytdlp"
            }
        }
    }

    private fun updateYtDlp() {
        Toast.makeText(this, "Actualizando yt-dlp…", Toast.LENGTH_SHORT).show()
        worker.execute {
            val result = runCatching {
                YoutubeDL.getInstance().init(applicationContext)
                YoutubeDL.getInstance().updateYoutubeDL(this, YoutubeDL.UpdateChannel.STABLE)
            }
            runOnUiThread {
                Toast.makeText(
                    this,
                    if (result.isSuccess) "yt-dlp actualizado" else "No se pudo actualizar yt-dlp",
                    Toast.LENGTH_LONG,
                ).show()
                refreshVersion()
            }
        }
    }

    private fun openExtYomi() {
        val packages = listOf(
            "com.pepethecarton17.extyomi.preview2",
            "com.pepethecarton17.extyomi.preview",
            "com.pepethecarton17.extyomi",
        )
        for (pkg in packages) {
            val intent = packageManager.getLaunchIntentForPackage(pkg)
            if (intent != null) {
                startActivity(intent)
                return
            }
        }
        Toast.makeText(this, "ExtYomi no está instalado", Toast.LENGTH_SHORT).show()
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        resources.displayMetrics,
    ).toInt()
}
