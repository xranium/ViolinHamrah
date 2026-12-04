package com.violinassistant.omr.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.violinassistant.omr.util.ImageInputHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun PdfPagePickerDialog(
    pdfUri: Uri,
    pageCount: Int,
    onPageSelected: (Bitmap) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var pageIndex by remember { mutableStateOf(0) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var isRendering by remember { mutableStateOf(true) }

    LaunchedEffect(pdfUri, pageIndex) {
        isRendering = true
        preview = withContext(Dispatchers.IO) {
            ImageInputHelper.renderPdfPage(context, pdfUri, pageIndex, targetWidth = 1400)
        }
        isRendering = false
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("انتخاب صفحه PDF (${pageIndex + 1} از $pageCount)") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    modifier = Modifier.fillMaxWidth().height(260.dp),
                    contentAlignment = Alignment.Center
                ) {
                    val bmp = preview
                    if (isRendering) {
                        CircularProgressIndicator()
                    } else if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "صفحه PDF",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Text("خطا در نمایش صفحه")
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    OutlinedButton(onClick = { if (pageIndex > 0) pageIndex-- }, enabled = pageIndex > 0) {
                        Text("صفحه قبل")
                    }
                    OutlinedButton(onClick = { if (pageIndex < pageCount - 1) pageIndex++ }, enabled = pageIndex < pageCount - 1) {
                        Text("صفحه بعد")
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { preview?.let(onPageSelected) },
                enabled = preview != null && !isRendering,
                shape = RoundedCornerShape(10.dp)
            ) {
                Text("انتخاب این صفحه")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("انصراف") }
        }
    )
}
