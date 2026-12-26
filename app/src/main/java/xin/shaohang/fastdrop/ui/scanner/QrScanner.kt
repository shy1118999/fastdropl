package xin.shaohang.fastdrop.ui.scanner

import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as ComposeSize
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import xin.shaohang.fastdrop.R
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

@Composable
fun QrScanner(
    onQr: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val lastEmitAt = remember { AtomicLong(0L) }
    val executor = remember { Executors.newSingleThreadExecutor() }
    var previewReady by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner) {
        onDispose {
            executor.shutdown()
            try {
                ProcessCameraProvider.getInstance(context).get().unbindAll()
            } catch (_: Exception) {
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF0B1220)),
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                val previewView = PreviewView(ctx).apply {
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                    implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                }
                previewView.previewStreamState.observe(lifecycleOwner) { state ->
                    previewReady = state == PreviewView.StreamState.STREAMING
                }
                val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
                cameraProviderFuture.addListener(
                    {
                        val cameraProvider = cameraProviderFuture.get()
                        val preview = Preview.Builder().build().also {
                            it.surfaceProvider = previewView.surfaceProvider
                        }
                        val analysis = ImageAnalysis.Builder()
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
                            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                            .build()
                        analysis.setAnalyzer(executor, QrAnalyzer { text ->
                            val now = System.currentTimeMillis()
                            val previous = lastEmitAt.get()
                            if (now - previous >= 1200L && lastEmitAt.compareAndSet(previous, now)) {
                                previewView.post { onQr(text) }
                            }
                        })
                        try {
                            cameraProvider.unbindAll()
                            cameraProvider.bindToLifecycle(
                                lifecycleOwner,
                                CameraSelector.DEFAULT_BACK_CAMERA,
                                preview,
                                analysis,
                            )
                        } catch (_: Exception) {
                        }
                    },
                    ContextCompat.getMainExecutor(ctx),
                )
                previewView
            },
        )
        if (previewReady) {
            ScanFrameOverlay()
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFF0B1220)),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(28.dp),
                    color = Color.White,
                    strokeWidth = 2.5.dp,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.camera_opening),
                    color = Color.White.copy(alpha = 0.88f),
                    fontSize = 13.sp,
                )
            }
        }
    }
}

@Composable
private fun ScanFrameOverlay() {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val side = size.minDimension * 0.46f
        val left = (size.width - side) / 2f
        val top = (size.height - side) / 2f - 8.dp.toPx()
        val scrim = Color.Black.copy(alpha = 0.42f)
        drawRect(scrim, size = ComposeSize(size.width, top))
        drawRect(scrim, topLeft = Offset(0f, top + side), size = ComposeSize(size.width, size.height - top - side))
        drawRect(scrim, topLeft = Offset(0f, top), size = ComposeSize(left, side))
        drawRect(scrim, topLeft = Offset(left + side, top), size = ComposeSize(size.width - left - side, side))
        val stroke = 4.dp.toPx()
        val arm = side * 0.22f
        val radius = 16.dp.toPx()
        val frameColor = Color(0xFF99F6E4)
        drawRoundRect(
            color = Color.White.copy(alpha = 0.55f),
            topLeft = Offset(left, top),
            size = ComposeSize(side, side),
            cornerRadius = CornerRadius(radius, radius),
            style = Stroke(width = 1.5.dp.toPx()),
        )
        fun corner(x: Float, y: Float, dx: Float, dy: Float) {
            drawLine(frameColor, Offset(x, y + dy * arm), Offset(x, y), stroke, StrokeCap.Round)
            drawLine(frameColor, Offset(x, y), Offset(x + dx * arm, y), stroke, StrokeCap.Round)
        }
        corner(left, top, 1f, 1f)
        corner(left + side, top, -1f, 1f)
        corner(left, top + side, 1f, -1f)
        corner(left + side, top + side, -1f, -1f)
    }
}

private class QrAnalyzer(
    private val onQr: (String) -> Unit,
) : ImageAnalysis.Analyzer {
    private val lastDecodeAt = AtomicLong(0L)
    private val reader = MultiFormatReader().apply {
        setHints(
            mapOf(
                DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                DecodeHintType.TRY_HARDER to false,
                DecodeHintType.CHARACTER_SET to "UTF-8",
            ),
        )
    }

    override fun analyze(image: ImageProxy) {
        try {
            val nowDecode = System.currentTimeMillis()
            if (nowDecode - lastDecodeAt.get() >= 350L) {
                lastDecodeAt.set(nowDecode)
                decodeQr(image)
            }
        } catch (_: Exception) {
        } finally {
            reader.reset()
            image.close()
        }
    }

    private fun decodeQr(image: ImageProxy) {
        val plane = image.planes[0]
        val buffer = plane.buffer.duplicate()
        val width = image.width
        val height = image.height
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        val bytes = ByteArray(width * height)
        if (pixelStride == 1 && rowStride == width) {
            buffer.get(bytes, 0, minOf(buffer.remaining(), bytes.size))
        } else if (pixelStride == 1) {
            val row = ByteArray(rowStride)
            var offset = 0
            for (y in 0 until height) {
                buffer.position(y * rowStride)
                val toRead = minOf(rowStride, buffer.remaining())
                if (toRead <= 0) break
                buffer.get(row, 0, toRead)
                System.arraycopy(row, 0, bytes, offset, width)
                offset += width
            }
        } else {
            val row = ByteArray(rowStride)
            var offset = 0
            for (y in 0 until height) {
                buffer.position(y * rowStride)
                val toRead = minOf(rowStride, buffer.remaining())
                if (toRead <= 0) break
                buffer.get(row, 0, toRead)
                var src = 0
                for (x in 0 until width) {
                    bytes[offset++] = row[src]
                    src += pixelStride
                }
            }
        }
        val source = PlanarYUVLuminanceSource(
            bytes,
            width,
            height,
            0,
            0,
            width,
            height,
            false,
        )
        val binary = BinaryBitmap(HybridBinarizer(source))
        val result = reader.decodeWithState(binary)
        val text = result.text
        if (!text.isNullOrBlank()) {
            onQr(text)
        }
    }
}
