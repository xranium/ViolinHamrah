package com.violinassistant.omr.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog

@Composable
fun ModelDownloadConfirmDialog(
    title: String,
    message: String,
    sizeMb: Int,
    onConfirmDownload: () -> Unit,
    onCancel: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(title, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(message, style = MaterialTheme.typography.bodyMedium)
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "حجم کل دانلود: حدود $sizeMb مگابایت (فایل ۱: ۷۱ مگابایت + فایل ۲: ۳۸ مگابایت)",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = onConfirmDownload, shape = RoundedCornerShape(10.dp)) {
                Text("دانلود ($sizeMb مگابایت)")
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) {
                Text("انصراف")
            }
        }
    )
}

@Composable
fun OmrProcessingDialog(
    progress: Float,
    statusText: String,
    onCancel: () -> Unit
) {
    Dialog(onDismissRequest = {}) {
        Surface(shape = RoundedCornerShape(20.dp), tonalElevation = 6.dp) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("در حال پردازش...", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                LinearProgressIndicator(
                    progress = { progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(8.dp)
                )
                Text("${(progress.coerceIn(0f, 1f) * 100).toInt()}٪ • $statusText", style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = onCancel) {
                    Text("لغو")
                }
            }
        }
    }
}
