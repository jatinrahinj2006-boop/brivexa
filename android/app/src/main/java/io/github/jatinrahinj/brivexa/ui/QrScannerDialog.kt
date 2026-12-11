package io.github.jatinrahinj.brivexa.ui

import android.Manifest
import android.content.pm.PackageManager
import android.util.Log
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

private const val QR_TAG = "BrivexaQrScanner"

@Composable
fun QrScannerDialog(
    title: String,
    onDismiss: () -> Unit,
    onDecoded: (String) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var hasCameraPerm by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    // ML Kit is markedly more reliable than ZXing on CameraX frames: it handles
    // YUV/NV21 + image rotation internally via InputImage.fromMediaImage().
    val decoded = remember { AtomicBoolean(false) }
    val latestOnDecoded by rememberUpdatedState(onDecoded)
    var cameraError by remember { mutableStateOf<String?>(null) }
    var scanStatus by remember { mutableStateOf("Initializing camera…") }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasCameraPerm = granted
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPerm) {
            launcher.launch(Manifest.permission.CAMERA)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = BrivexaSurface,
        title = { Text(title, color = BrivexaText, fontWeight = FontWeight.Bold) },
        text = {
            if (!hasCameraPerm) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Camera permission is needed to scan Brivexa QR codes.", color = BrivexaMuted, fontSize = 13.sp)
                    Button(onClick = { launcher.launch(Manifest.permission.CAMERA) }) {
                        Text("Grant Camera Permission")
                    }
                }
            } else {
                val executor = remember { Executors.newSingleThreadExecutor() }
                val providerRef = remember { AtomicReference<ProcessCameraProvider?>(null) }
                val scannerRef = remember {
                    AtomicReference(
                        BarcodeScanning.getClient(
                            BarcodeScannerOptions.Builder()
                                .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                                .build()
                        )
                    )
                }
                DisposableEffect(Unit) {
                    onDispose {
                        runCatching { providerRef.get()?.unbindAll() }
                        runCatching { scannerRef.get().close() }
                        runCatching { executor.shutdown() }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(280.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(BrivexaElevated),
                        contentAlignment = Alignment.Center,
                    ) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctx ->
                                val previewView = PreviewView(ctx).apply {
                                    implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                                    scaleType = PreviewView.ScaleType.FILL_CENTER
                                }
                                val future = ProcessCameraProvider.getInstance(ctx)
                                future.addListener({
                                    val provider = runCatching { future.get() }.getOrElse { err ->
                                        cameraError = "Camera provider unavailable: ${err.message}"
                                        return@addListener
                                    }
                                    providerRef.set(provider)

                                    val preview = Preview.Builder().build().apply {
                                        setSurfaceProvider(previewView.surfaceProvider)
                                    }
                                    // 720p gives ML Kit enough pixels to decode small QR
                                    // codes that the old 640x480 ZXing path missed.
                                    val resolutionSelector = ResolutionSelector.Builder()
                                        .setResolutionStrategy(
                                            ResolutionStrategy(
                                                Size(1280, 720),
                                                ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                                            )
                                        )
                                        .build()
                                    val analysis = ImageAnalysis.Builder()
                                        .setResolutionSelector(resolutionSelector)
                                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                        .build()

                                    val scanner = scannerRef.get()
                                    val frameCount = AtomicInteger(0)
                                    analysis.setAnalyzer(executor) { imageProxy ->
                                        if (decoded.get()) {
                                            imageProxy.close()
                                            return@setAnalyzer
                                        }
                                        try {
                                            val mediaImage = imageProxy.image
                                            if (mediaImage == null) {
                                                imageProxy.close()
                                                return@setAnalyzer
                                            }
                                            val rotation = imageProxy.imageInfo.rotationDegrees
                                            val frames = frameCount.incrementAndGet()
                                            if (frames == 1) {
                                                val w = imageProxy.width
                                                val h = imageProxy.height
                                                ContextCompat.getMainExecutor(ctx).execute {
                                                    scanStatus = "Scanning · ${w}×${h} · rotation ${rotation}°"
                                                }
                                            }
                                            val inputImage = InputImage.fromMediaImage(mediaImage, rotation)
                                            scanner.process(inputImage)
                                                .addOnSuccessListener { barcodes ->
                                                    runCatching {
                                                        val value = barcodes.firstNotNullOfOrNull { it.rawValue }
                                                        if (!value.isNullOrBlank() && decoded.compareAndSet(false, true)) {
                                                            Log.d(QR_TAG, "Decoded QR payload (${value.length} chars)")
                                                            ContextCompat.getMainExecutor(ctx).execute {
                                                                scanStatus = "QR decoded"
                                                                latestOnDecoded(value)
                                                            }
                                                        }
                                                    }.onFailure { err ->
                                                        Log.w(QR_TAG, "Bad barcode callback", err)
                                                    }
                                                }
                                                .addOnFailureListener { err ->
                                                    Log.w(QR_TAG, "Barcode decode failed", err)
                                                    ContextCompat.getMainExecutor(ctx).execute {
                                                        cameraError = "Decoder error: ${err.message}"
                                                    }
                                                }
                                                .addOnCompleteListener {
                                                    imageProxy.close()
                                                }
                                        } catch (err: Throwable) {
                                            // A malformed frame must never take down the
                                            // analyzer thread (and with it the app).
                                            Log.e(QR_TAG, "Frame analysis failed", err)
                                            ContextCompat.getMainExecutor(ctx).execute {
                                                cameraError = "Decoder error: ${err.message}"
                                            }
                                            runCatching { imageProxy.close() }
                                        }
                                    }

                                    runCatching {
                                        provider.unbindAll()
                                        provider.bindToLifecycle(
                                            lifecycleOwner,
                                            CameraSelector.DEFAULT_BACK_CAMERA,
                                            preview,
                                            analysis,
                                        )
                                    }.onFailure { err ->
                                        Log.e(QR_TAG, "Camera bind failed", err)
                                        cameraError = err.message ?: "Camera unavailable"
                                    }
                                }, ContextCompat.getMainExecutor(ctx))
                                previewView
                            },
                            onRelease = {
                                runCatching { providerRef.get()?.unbindAll() }
                            },
                        )
                    }
                    Text(
                        cameraError ?: scanStatus,
                        color = if (cameraError != null) BrivexaCrimson else BrivexaMuted,
                        fontSize = 11.5.sp,
                    )
                    Text(
                        "Tip: fill about half the frame with the QR code and hold steady.",
                        color = BrivexaMuted,
                        fontSize = 10.5.sp,
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = { OutlinedButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
