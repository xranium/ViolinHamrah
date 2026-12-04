package com.violinassistant.omr.ui

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.view.ViewGroup
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.violinassistant.omr.util.ImageInputHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun CameraScannerView(
    engineBadge: String,
    onBitmapCaptured: (Bitmap) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var hasCameraPerm by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var torchOn by remember { mutableStateOf(false) }
    var showGuide by remember { mutableStateOf(true) }
    var pdfState by remember { mutableStateOf<Pair<Uri, Int>?>(null) }
    var statusError by remember { mutableStateOf<String?>(null) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    val imageCapture = remember { ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).build() }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasCameraPerm = granted
    }
    val galleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            scope.launch {
                val bmp = withContext(Dispatchers.IO) { ImageInputHelper.decodeBitmapFromUri(context, uri) }
                if (bmp != null) onBitmapCaptured(bmp) else statusError = "تصویر قابل خواندن نبود."
            }
        }
    }
    val pdfLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val count = withContext(Dispatchers.IO) { ImageInputHelper.getPdfPageCount(context, uri) }
                if (count > 1) pdfState = uri to count
                else if (count == 1) {
                    val bmp = withContext(Dispatchers.IO) { ImageInputHelper.renderPdfPage(context, uri, 0) }
                    if (bmp != null) onBitmapCaptured(bmp) else statusError = "خطا در خواندن فایل PDF."
                } else {
                    statusError = "فایل PDF معتبر نبود."
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPerm) permLauncher.launch(Manifest.permission.CAMERA)
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        if (hasCameraPerm) {
            AndroidView(
                factory = { ctx ->
                    PreviewView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                        val providerFuture = ProcessCameraProvider.getInstance(ctx)
                        providerFuture.addListener({
                            val provider = providerFuture.get()
                            val preview = Preview.Builder().build().also { it.setSurfaceProvider(surfaceProvider) }
                            runCatching {
                                provider.unbindAll()
                                camera = provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, imageCapture)
                            }
                        }, ContextCompat.getMainExecutor(ctx))
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Column(
                modifier = Modifier.fillMaxSize().padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("برای اسکن برگه نت از دوربین، دسترسی دوربین را تایید کنید یا از گالری/PDF استفاده کنید.", color = Color.White)
                Spacer(Modifier.height(12.dp))
                Button(onClick = { permLauncher.launch(Manifest.permission.CAMERA) }) { Text("تایید دسترسی دوربین") }
            }
        }

        // Alignment guide overlay for level horizontal staves
        Canvas(modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 96.dp)) {
            drawRect(color = Color.White.copy(alpha = 0.35f), style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx()))
            for (r in listOf(0.28f, 0.50f, 0.72f)) {
                val y = size.height * r
                drawLine(Color(0xFF10B981).copy(alpha = 0.45f), Offset(16f, y), Offset(size.width - 16f, y), strokeWidth = 1.5.dp.toPx())
            }
        }

        // Top Bar
        Row(
            modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.background(Color.Black.copy(0.45f), CircleShape)) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "بازگشت", tint = Color.White)
            }
            Surface(color = Color.Black.copy(0.55f), shape = RoundedCornerShape(16.dp)) {
                Text(engineBadge, color = Color.White, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconButton(
                    onClick = {
                        torchOn = !torchOn
                        camera?.cameraControl?.enableTorch(torchOn)
                    },
                    modifier = Modifier.background(Color.Black.copy(0.45f), CircleShape)
                ) {
                    Icon(if (torchOn) Icons.Rounded.FlashOn else Icons.Rounded.FlashOff, "فلاش", tint = Color.White)
                }
                IconButton(onClick = { showGuide = true }, modifier = Modifier.background(Color.Black.copy(0.45f), CircleShape)) {
                    Icon(Icons.AutoMirrored.Rounded.HelpOutline, "راهنمای عکاسی", tint = Color.White)
                }
            }
        }

        if (statusError != null) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 72.dp, start = 20.dp, end = 20.dp)
            ) {
                Text(statusError!!, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.padding(12.dp))
            }
        }

        // Bottom controls: Gallery, Shutter, PDF
        Row(
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(horizontal = 28.dp, vertical = 20.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(
                onClick = { galleryLauncher.launch("image/*") },
                colors = ButtonDefaults.outlinedButtonColors(containerColor = Color.Black.copy(0.55f), contentColor = Color.White)
            ) {
                Icon(Icons.Rounded.PhotoLibrary, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("گالری")
            }

            IconButton(
                onClick = {
                    val out = File(context.cacheDir, "omr_cap_${System.currentTimeMillis()}.jpg")
                    val opts = ImageCapture.OutputFileOptions.Builder(out).build()
                    imageCapture.takePicture(opts, ContextCompat.getMainExecutor(context), object : ImageCapture.OnImageSavedCallback {
                        override fun onImageSaved(res: ImageCapture.OutputFileResults) {
                            scope.launch {
                                val bmp = withContext(Dispatchers.IO) { ImageInputHelper.decodeBitmapFromUri(context, Uri.fromFile(out)) ?: BitmapFactory.decodeFile(out.absolutePath) }
                                if (bmp != null) onBitmapCaptured(bmp) else statusError = "ثبت تصویر ناموفق بود."
                            }
                        }
                        override fun onError(exc: ImageCaptureException) { statusError = "خطا در دوربین: ${exc.message}" }
                    })
                },
                enabled = hasCameraPerm,
                modifier = Modifier.size(72.dp).background(Color.White, CircleShape).border(4.dp, Color(0xFF10B981), CircleShape)
            ) {
                Icon(Icons.Rounded.CameraAlt, "ثبت عکس", tint = Color.Black, modifier = Modifier.size(30.dp))
            }

            OutlinedButton(
                onClick = { pdfLauncher.launch(arrayOf("application/pdf")) },
                colors = ButtonDefaults.outlinedButtonColors(containerColor = Color.Black.copy(0.55f), contentColor = Color.White)
            ) {
                Icon(Icons.Rounded.PictureAsPdf, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("PDF")
            }
        }
    }

    if (showGuide) PhotoCaptureGuideSheet(onDismiss = { showGuide = false })
    pdfState?.let { (uri, count) ->
        PdfPagePickerDialog(
            pdfUri = uri,
            pageCount = count,
            onPageSelected = { bmp -> pdfState = null; onBitmapCaptured(bmp) },
            onDismiss = { pdfState = null }
        )
    }
}
