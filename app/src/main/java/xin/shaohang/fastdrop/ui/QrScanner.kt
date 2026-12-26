package xin.shaohang.fastdrop.ui

import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BinaryBitmap
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.util.concurrent.Executors

@Composable
fun QrScanner(onText: (String) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val callback by rememberUpdatedState(onText)
    val view = remember {
        PreviewView(context).apply {
            // TextureView-based mode respects Compose clipping.
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }

    DisposableEffect(owner) {
        val executor = Executors.newSingleThreadExecutor()
        val main = ContextCompat.getMainExecutor(context)
        val future = ProcessCameraProvider.getInstance(context)
        var disposed = false
        future.addListener({
            if (disposed) return@addListener
            runCatching {
                val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
                @Suppress("DEPRECATION")
                val analysis = ImageAnalysis.Builder()
                    .setTargetResolution(Size(1280, 720))
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                var lastText = ""
                var lastAt = 0L
                analysis.setAnalyzer(executor) { image ->
                    val text = decode(image) ?: return@setAnalyzer
                    val now = System.currentTimeMillis()
                    if (text != lastText || now - lastAt > 2_000) {
                        lastText = text
                        lastAt = now
                        main.execute { callback(text) }
                    }
                }
                future.get().apply {
                    unbindAll()
                    bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                }
            }
        }, main)
        onDispose {
            disposed = true
            if (future.isDone) runCatching { future.get().unbindAll() }
            executor.shutdown()
        }
    }

    AndroidView(factory = { view }, modifier = modifier)
}

/** QR finder patterns work at any rotation, so the luminance plane is read as is. */
private fun decode(image: ImageProxy): String? = image.use {
    val plane = it.planes[0]
    val buffer = plane.buffer
    val luminance = ByteArray(it.width * it.height)
    for (row in 0 until it.height) {
        buffer.position(row * plane.rowStride)
        buffer.get(luminance, row * it.width, it.width)
    }
    val source = PlanarYUVLuminanceSource(luminance, it.width, it.height, 0, 0, it.width, it.height, false)
    runCatching { QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source))).text }.getOrNull()
}
