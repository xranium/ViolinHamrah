package com.violinassistant.omr.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CropFree
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.violinassistant.omr.util.ImageInputHelper
import kotlin.math.abs

private enum class CropEdge { LEFT_TOP, RIGHT_TOP, LEFT_BOTTOM, RIGHT_BOTTOM }

@Composable
fun CropRotateScreen(
    sourceBitmap: Bitmap,
    onConfirmCrop: (Bitmap) -> Unit,
    onRetake: () -> Unit
) {
    var workingBitmap by remember(sourceBitmap) { mutableStateOf(sourceBitmap) }
    // Default to full page so nothing on the margins is cut off unless user crops manually
    var left by remember(sourceBitmap) { mutableStateOf(0f) }
    var top by remember(sourceBitmap) { mutableStateOf(0f) }
    var right by remember(sourceBitmap) { mutableStateOf(1f) }
    var bottom by remember(sourceBitmap) { mutableStateOf(1f) }
    var canvasSize by remember { mutableStateOf(IntSize(1, 1)) }
    var activeEdge by remember { mutableStateOf<CropEdge?>(null) }

    Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        TopAppBar(
            title = { Text("برش و چرخش برگه") },
            navigationIcon = {
                IconButton(onClick = onRetake) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "بازگشت") }
            },
            actions = {
                IconButton(onClick = { left = 0f; top = 0f; right = 1f; bottom = 1f }) {
                    Icon(Icons.Rounded.CropFree, "کل صفحه")
                }
                IconButton(onClick = {
                    workingBitmap = ImageInputHelper.rotateBitmap(workingBitmap, 90)
                    left = 0f; top = 0f; right = 1f; bottom = 1f
                }) {
                    Icon(Icons.AutoMirrored.Rounded.RotateRight, "چرخش ۹۰ درجه")
                }
            }
        )

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(Color.Black)
                .padding(12.dp),
            contentAlignment = Alignment.Center
        ) {
            val bmpRatio = (workingBitmap.width.toFloat() / workingBitmap.height.coerceAtLeast(1).toFloat()).coerceIn(0.25f, 4f)
            Box(
                modifier = Modifier
                    .aspectRatio(bmpRatio)
                    .onSizeChanged { canvasSize = it }
            ) {
                Image(
                    bitmap = workingBitmap.asImageBitmap(),
                    contentDescription = "برگه نت",
                    contentScale = ContentScale.FillBounds,
                    modifier = Modifier.fillMaxSize()
                )
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(canvasSize) {
                            detectDragGestures(
                                onDragStart = { start ->
                                    val px = start.x / canvasSize.width.coerceAtLeast(1)
                                    val py = start.y / canvasSize.height.coerceAtLeast(1)
                                    val isLeft = abs(px - left) <= abs(px - right)
                                    val isTop = abs(py - top) <= abs(py - bottom)
                                    activeEdge = when {
                                        isLeft && isTop -> CropEdge.LEFT_TOP
                                        !isLeft && isTop -> CropEdge.RIGHT_TOP
                                        isLeft && !isTop -> CropEdge.LEFT_BOTTOM
                                        else -> CropEdge.RIGHT_BOTTOM
                                    }
                                },
                                onDragEnd = { activeEdge = null },
                                onDragCancel = { activeEdge = null }
                            ) { change, dragAmount ->
                                change.consume()
                                val dx = dragAmount.x / canvasSize.width.coerceAtLeast(1)
                                val dy = dragAmount.y / canvasSize.height.coerceAtLeast(1)
                                when (activeEdge) {
                                    CropEdge.LEFT_TOP -> {
                                        left = (left + dx).coerceIn(0f, right - 0.15f)
                                        top = (top + dy).coerceIn(0f, bottom - 0.15f)
                                    }
                                    CropEdge.RIGHT_TOP -> {
                                        right = (right + dx).coerceIn(left + 0.15f, 1f)
                                        top = (top + dy).coerceIn(0f, bottom - 0.15f)
                                    }
                                    CropEdge.LEFT_BOTTOM -> {
                                        left = (left + dx).coerceIn(0f, right - 0.15f)
                                        bottom = (bottom + dy).coerceIn(top + 0.15f, 1f)
                                    }
                                    CropEdge.RIGHT_BOTTOM -> {
                                        right = (right + dx).coerceIn(left + 0.15f, 1f)
                                        bottom = (bottom + dy).coerceIn(top + 0.15f, 1f)
                                    }
                                    null -> Unit
                                }
                            }
                        }
                ) {
                    val rl = left * size.width
                    val rt = top * size.height
                    val rw = (right - left) * size.width
                    val rh = (bottom - top) * size.height
                    val scrim = Color.Black.copy(alpha = 0.45f)
                    if (rt > 0f) drawRect(scrim, Offset.Zero, Size(size.width, rt))
                    if (rt + rh < size.height) drawRect(scrim, Offset(0f, rt + rh), Size(size.width, size.height - (rt + rh)))
                    if (rl > 0f) drawRect(scrim, Offset(0f, rt), Size(rl, rh))
                    if (rl + rw < size.width) drawRect(scrim, Offset(rl + rw, rt), Size(size.width - (rl + rw), rh))

                    drawRect(Color(0xFF10B981), Offset(rl, rt), Size(rw, rh), style = Stroke(width = 3.dp.toPx()))
                    for (pt in listOf(Offset(rl, rt), Offset(rl + rw, rt), Offset(rl, rt + rh), Offset(rl + rw, rt + rh))) {
                        drawCircle(Color(0xFF10B981), radius = 9.dp.toPx(), center = pt)
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            OutlinedButton(
                onClick = onRetake,
                modifier = Modifier.weight(1f).height(48.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text("عکس مجدد")
            }
            Button(
                onClick = {
                    val isFull = left <= 0.005f && top <= 0.005f && right >= 0.995f && bottom >= 0.995f
                    val finalBmp = if (isFull) workingBitmap else ImageInputHelper.cropBitmap(workingBitmap, left, top, right, bottom)
                    onConfirmCrop(finalBmp)
                },
                modifier = Modifier.weight(1.4f).height(48.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Rounded.AutoFixHigh, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("اسکن کل کادر")
            }
        }
    }
}
