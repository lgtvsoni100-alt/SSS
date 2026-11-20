package com.soniscanningsolutions.instantx

import android.Manifest
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.camera.core.ImageProxy
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import java.util.concurrent.Executors

@Composable
internal fun ScanScreen(paused: Boolean, animations: Boolean, onScan: (String) -> Unit, onManual: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    var permission by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var position by remember { mutableFloatStateOf(0.5f) }
    val latestPaused by rememberUpdatedState(paused)
    val latestScan by rememberUpdatedState(onScan)
    val permissionRequest = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { permission = it }
    val previewView = remember(context) { PreviewView(context).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE } }
    LaunchedEffect(animations, paused) {
        if (!animations || paused) return@LaunchedEffect
        var previous = withFrameNanos { it }
        while (true) withFrameNanos { frame ->
            position = (position + (frame - previous) / 2_400_000_000f) % 1f
            previous = frame
        }
    }

    if (permission) DisposableEffect(previewView, lifecycle) {
        val worker = Executors.newSingleThreadExecutor()
        val scanner = MultiFormatReader().apply { setHints(mapOf(DecodeHintType.TRY_HARDER to true)) }
        val executor = ContextCompat.getMainExecutor(context)
        val future = ProcessCameraProvider.getInstance(context)
        var disposed = false
        var provider: ProcessCameraProvider? = null
        var lastValue: String? = null
        var lastSeen = 0L
        val preview = Preview.Builder().build().apply { surfaceProvider = previewView.surfaceProvider }
        val analyzer = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
        analyzer.setAnalyzer(worker) { frame ->
            try {
                val barcode = decodeFrame(frame, scanner)
                if (barcode != null) executor.execute {
                    val now = SystemClock.elapsedRealtime()
                    if (!disposed && !latestPaused) {
                        if (barcode != lastValue || now - lastSeen > 1800) latestScan(barcode)
                        lastSeen = now
                        lastValue = barcode
                    }
                }
            } catch (_: RuntimeException) {
                executor.execute { if (!disposed) cameraError = "Barcode recognition is unavailable." }
            } finally { frame.close() }
        }
        future.addListener({
            if (!disposed) runCatching {
                provider = future.get().also {
                    it.bindToLifecycle(lifecycle, CameraSelector.DEFAULT_BACK_CAMERA, preview, analyzer)
                }
            }.onFailure { cameraError = "The back camera is unavailable. You can enter items manually." }
        }, executor)
        onDispose {
            disposed = true
            analyzer.clearAnalyzer()
            provider?.unbind(preview, analyzer)
            worker.shutdown()
        }
    }

    Column(Modifier.fillMaxSize().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("SCAN", style = MaterialTheme.typography.headlineSmall)
        if (permission && cameraError == null) {
            Box(Modifier.fillMaxWidth().weight(1f)) {
                AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
                val color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f)
                Canvas(Modifier.fillMaxSize()) {
                    val barHeight = 8.dp.toPx()
                    val travel = 1f - kotlin.math.abs(2f * position - 1f)
                    drawRect(color, Offset(0f, (size.height - barHeight).coerceAtLeast(0f) * travel),
                        Size(size.width, barHeight))
                }
            }
        } else {
            Text(cameraError ?: "Enable the camera to read item QR codes and barcodes.")
            if (!permission) Action("Enable Camera") { permissionRequest.launch(Manifest.permission.CAMERA) }
        }
        Action("Enter Item Manually", onClick = onManual)
    }
}

private fun decodeFrame(frame: ImageProxy, reader: MultiFormatReader): String? {
    val plane = frame.planes.first()
    val buffer = plane.buffer
    val width = frame.width
    val height = frame.height
    val luminance = ByteArray(width * height)
    for (y in 0 until height) {
        val row = y * plane.rowStride
        if (plane.pixelStride == 1) {
            buffer.position(row)
            buffer.get(luminance, y * width, width)
        } else {
            for (x in 0 until width) luminance[y * width + x] = buffer.get(row + x * plane.pixelStride)
        }
    }
    fun decode(data: ByteArray, w: Int, h: Int): String? = try {
        val source = PlanarYUVLuminanceSource(data, w, h, 0, 0, w, h, false)
        reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text
    } catch (_: ReaderException) {
        null
    } finally { reader.reset() }
    val native = decode(luminance, width, height)
    if (native != null || frame.imageInfo.rotationDegrees % 180 == 0) return native
    val rotated = ByteArray(luminance.size)
    for (y in 0 until height) for (x in 0 until width) {
        rotated[x * height + height - y - 1] = luminance[y * width + x]
    }
    return decode(rotated, height, width)
}
