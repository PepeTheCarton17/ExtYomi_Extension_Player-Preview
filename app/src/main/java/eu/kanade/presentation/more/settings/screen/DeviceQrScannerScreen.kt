package eu.kanade.presentation.more.settings.screen

import android.Manifest
import android.content.pm.PackageManager
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import eu.kanade.presentation.components.AppBar
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/**
 * Voyager saves screens in the activity Bundle, so the screen must stay a stateless singleton.
 * The decoded value travels through this flow instead of a non-serializable callback.
 */
object DeviceQrScannerResult {
    private val _pending = MutableStateFlow<String?>(null)
    val pending = _pending.asStateFlow()
    fun submit(text: String) {
        _pending.value = text
    }
    fun consume() {
        _pending.value = null
    }
}

/** QR scanner with a visible targeting frame, auto-detection and an explicit scan button. */
object DeviceQrScannerScreen : Screen {

    override val key: String = "device_qr_scanner"

    @Composable
    override fun Content() {
        val context = LocalContext.current
        val lifecycleOwner = LocalLifecycleOwner.current
        val navigator = LocalNavigator.currentOrThrow
        val hasCamera = remember {
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
        }
        var granted by remember {
            mutableStateOf(
                ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                    PackageManager.PERMISSION_GRANTED,
            )
        }
        val permissionLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission(),
        ) { granted = it }

        val close: () -> Unit = {
            if (navigator.canPop) navigator.pop()
        }

        if (!hasCamera) {
            ScannerNotice(
                title = stringResource(MR.strings.device_sync_join_qr),
                message = stringResource(MR.strings.device_sync_camera_unavailable),
                navigateUp = close,
            )
            return
        }

        if (!granted) {
            LaunchedEffect(Unit) {
                permissionLauncher.launch(Manifest.permission.CAMERA)
            }
            Scaffold(
                topBar = {
                    AppBar(
                        title = stringResource(MR.strings.device_sync_join_qr),
                        navigateUp = close,
                    )
                },
            ) { paddingValues ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                        .padding(MaterialTheme.padding.medium),
                    verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = stringResource(MR.strings.device_sync_camera_permission_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                    )
                    Button(onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }) {
                        Text(stringResource(MR.strings.device_sync_camera_permission))
                    }
                }
            }
            return
        }

        val previewView = remember { PreviewView(context) }
        val mainExecutor = remember { ContextCompat.getMainExecutor(context) }
        val analyzerExecutor = remember { Executors.newSingleThreadExecutor() }
        val analyzer = remember {
            ImageAnalysis.Builder()
                .setResolutionSelector(
                    ResolutionSelector.Builder()
                        .setResolutionStrategy(
                            ResolutionStrategy(
                                Size(1280, 720),
                                ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                            ),
                        )
                        .build(),
                )
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
        }
        var cameraProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
        var cameraStarting by remember { mutableStateOf(true) }
        var cameraError by remember { mutableStateOf(false) }
        var message by remember { mutableStateOf<String?>(null) }
        val disposed = remember { AtomicBoolean(false) }
        val done = remember { mutableStateOf(false) }
        val lastDecoded = remember { mutableStateOf<String?>(null) }
        val noQr = stringResource(MR.strings.device_sync_no_qr)
        val cameraErrorText = stringResource(MR.strings.device_sync_camera_error)

        fun finish(text: String) {
            if (disposed.get() || done.value) return
            done.value = true
            DeviceQrScannerResult.submit(text)
            close()
        }

        LaunchedEffect(Unit) {
            val provider = suspendCancellableCoroutine<ProcessCameraProvider?> { continuation ->
                val future = ProcessCameraProvider.getInstance(context)
                future.addListener(
                    {
                        val value = runCatching { future.get() }.getOrNull()
                        if (continuation.isActive) continuation.resume(value)
                    },
                    mainExecutor,
                )
            }
            if (provider == null) {
                cameraStarting = false
                cameraError = true
                return@LaunchedEffect
            }
            cameraProvider = provider
            val preview = Preview.Builder().build().also { cameraPreview ->
                cameraPreview.setSurfaceProvider(previewView.surfaceProvider)
            }
            analyzer.setAnalyzer(analyzerExecutor) { image ->
                if (disposed.get()) {
                    image.close()
                    return@setAnalyzer
                }
                val decoded = runCatching { decode(image) }.getOrNull()
                image.close()
                if (decoded != null) {
                    mainExecutor.execute {
                        if (!disposed.get() && !done.value) {
                            lastDecoded.value = decoded
                            finish(decoded)
                        }
                    }
                }
            }
            val bound = runCatching {
                provider.unbindAll()
                var success = false
                var lastFailure: Throwable? = null
                listOf(CameraSelector.DEFAULT_BACK_CAMERA, CameraSelector.DEFAULT_FRONT_CAMERA).forEach { selector ->
                    if (!success) {
                        val result = runCatching {
                            provider.bindToLifecycle(lifecycleOwner, selector, preview, analyzer)
                        }
                        if (result.isSuccess) success = true else lastFailure = result.exceptionOrNull()
                    }
                }
                if (!success) throw lastFailure ?: IllegalStateException("No camera")
            }
            if (bound.isFailure) {
                analyzer.clearAnalyzer()
                cameraError = true
            }
            cameraStarting = false
        }

        DisposableEffect(Unit) {
            onDispose {
                disposed.set(true)
                analyzer.clearAnalyzer()
                cameraProvider?.unbindAll()
                analyzerExecutor.shutdownNow()
            }
        }

        Scaffold(
            topBar = {
                AppBar(
                    title = stringResource(MR.strings.device_sync_join_qr),
                    navigateUp = close,
                )
            },
        ) { paddingValues ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
            ) {
                if (cameraError) {
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(MaterialTheme.padding.medium),
                        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = cameraErrorText,
                            style = MaterialTheme.typography.bodyMedium,
                            textAlign = TextAlign.Center,
                        )
                        Button(onClick = close) {
                            Text(stringResource(MR.strings.action_cancel))
                        }
                    }
                } else {
                    AndroidView({ previewView }, modifier = Modifier.fillMaxSize())
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.7f)
                            .aspectRatio(1f)
                            .align(Alignment.Center)
                            .border(
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface),
                                shape = MaterialTheme.shapes.medium,
                            ),
                    )
                }
                if (cameraStarting && !cameraError) {
                    CircularProgressIndicator(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .size(MaterialTheme.padding.large),
                    )
                }
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(MaterialTheme.padding.medium),
                    verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (!cameraError) {
                        Text(
                            text = stringResource(MR.strings.device_sync_scan_hint),
                            style = MaterialTheme.typography.bodyMedium,
                            textAlign = TextAlign.Center,
                        )
                        message?.let {
                            Text(
                                text = it,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                                textAlign = TextAlign.Center,
                            )
                        }
                        Button(
                            onClick = {
                                val decoded = lastDecoded.value
                                if (decoded != null && !done.value) {
                                    finish(decoded)
                                } else {
                                    message = noQr
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(MR.strings.device_sync_scan))
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun ScannerNotice(
        title: String,
        message: String,
        navigateUp: () -> Unit,
    ) {
        Scaffold(
            topBar = {
                AppBar(
                    title = title,
                    navigateUp = navigateUp,
                )
            },
        ) { paddingValues ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .padding(MaterialTheme.padding.medium),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }

    private fun decode(image: ImageProxy): String? {
        val plane = image.planes.firstOrNull() ?: return null
        val width = image.width
        val height = image.height
        val data = ByteArray(width * height)
        for (y in 0 until height) {
            plane.buffer.position(y * plane.rowStride)
            plane.buffer.get(data, y * width, width)
        }
        val hints = mapOf(
            DecodeHintType.TRY_HARDER to true,
            DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
        )
        // ZXing is sensitive to rotation; try all four orientations of the Y plane.
        listOf(0, 90, 180, 270).forEach { degrees ->
            val (bytes, decodedWidth, decodedHeight) = rotate(data, width, height, degrees)
            val result = runCatching {
                MultiFormatReader().apply { setHints(hints) }.decode(
                    BinaryBitmap(
                        HybridBinarizer(
                            PlanarYUVLuminanceSource(
                                bytes,
                                decodedWidth,
                                decodedHeight,
                                0,
                                0,
                                decodedWidth,
                                decodedHeight,
                                false,
                            ),
                        ),
                    ),
                )
            }.getOrNull()
            if (result != null) return result.text
        }
        return null
    }

    private fun rotate(
        data: ByteArray,
        width: Int,
        height: Int,
        degrees: Int,
    ): Triple<ByteArray, Int, Int> = when (degrees) {
        90 -> {
            val out = ByteArray(width * height)
            for (y in 0 until height) {
                for (x in 0 until width) {
                    out[x * height + (height - 1 - y)] = data[y * width + x]
                }
            }
            Triple(out, height, width)
        }
        270 -> {
            val out = ByteArray(width * height)
            for (y in 0 until height) {
                for (x in 0 until width) {
                    out[(width - 1 - x) * height + y] = data[y * width + x]
                }
            }
            Triple(out, height, width)
        }
        180 -> Triple(data.reversedArray(), width, height)
        else -> Triple(data, width, height)
    }
}
