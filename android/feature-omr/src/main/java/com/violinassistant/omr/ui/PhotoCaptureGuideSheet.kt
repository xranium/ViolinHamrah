package com.violinassistant.omr.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

private data class PhotoTip(val title: String, val detail: String)

private val PHOTO_TIPS = listOf(
    PhotoTip("۱. نور یکنواخت و بدون سایه", "در نور روشن عکس بگیرید و مراقب باشید سایه گوشی یا دست روی نت‌ها نیفتد."),
    PhotoTip("۲. دوربین موازی با برگه", "گوشی را دقیقاً روبه‌روی صفحه نگه دارید تا برگه کج یا ذوزنقه‌ای نشود."),
    PhotoTip("۳. خطوط حامل افقی و کامل", "کل عرض خطوط حامل و میزان‌ها در کادر باشد و حاشیه‌های اضافی را برش بزنید."),
    PhotoTip("۴. فوکوس واضح روی نت‌ها", "پیش از ثبت عکس مکث کوتاهی کنید تا سرِ نت‌ها و علامت‌ها کاملاً شفاف شوند.")
)

@Composable
fun PhotoCaptureGuideSheet(onDismiss: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("راهنمای عکاسی دقیق از برگه نت", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            FramingComparisonGraphic(modifier = Modifier.fillMaxWidth().height(92.dp))
            PHOTO_TIPS.forEach { tip ->
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(tip.title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    Text(tip.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Button(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text("متوجه شدم")
            }
        }
    }
}

@Composable
private fun FramingComparisonGraphic(modifier: Modifier = Modifier) {
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        SheetFrameMiniCard(isGood = true, label = "صحیح: صاف و روشن", modifier = Modifier.weight(1f))
        SheetFrameMiniCard(isGood = false, label = "اشتباه: کج و کم‌نور", modifier = Modifier.weight(1f))
    }
}

@Composable
private fun SheetFrameMiniCard(isGood: Boolean, label: String, modifier: Modifier = Modifier) {
    val accent = if (isGood) Color(0xFF10B981) else Color(0xFFEF4444)
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(modifier = Modifier.fillMaxWidth().height(64.dp)) {
            drawRect(color = accent.copy(alpha = 0.10f))
            val pageW = size.width * 0.62f
            val pageH = size.height * 0.78f
            val left = (size.width - pageW) / 2f
            val top = (size.height - pageH) / 2f
            rotate(degrees = if (isGood) 0f else -11f, pivot = Offset(size.width / 2f, size.height / 2f)) {
                drawRect(color = if (isGood) Color(0xFFFAF9F5) else Color(0xFFCBD5E1), topLeft = Offset(left, top), size = Size(pageW, pageH))
                val padX = left + 8f
                val endX = left + pageW - 8f
                for (row in 0..4) {
                    val y = top + 14f + row * 6f
                    drawLine(Color(0xFF334155), Offset(padX, y), Offset(endX, y), strokeWidth = 1.4f)
                }
            }
        }
        Text(label, style = MaterialTheme.typography.labelSmall, color = accent, fontWeight = FontWeight.Medium)
    }
}
