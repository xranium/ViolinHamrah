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

@Composable
fun CropRotateScreen(
    sourceBitmap: Bitmap,
    onConfirmCrop: (Bitmap) -> Unit,
    onRetake: () -> Unit
) {
    var workingBitmap by remember(sourceBitmap) { mutableStateOf(sourceBitmap) }
    var left by remember { mutableStateOf(0.04f) }
    var top by remember { mutableStateOf(0.08f) }
    var right by remember { mutableStateOf(0.96f) }
    var bottom by remember { mutableStateOf(0.92f) }
    var canvasSize by remember { mutableStateOf(IntSize(1, 1)) }

    Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        TopAppBar(
            title = { Text("برش و چرخش برگه") },
            navigationIcon = {
                IconButton(onClick = onRetake) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "بازگشت") }
            },
            actions = {
                IconButton(onClick = { workingBitmap = ImageInputHelper.rotateBitmap(workingBitmap, 90) }) {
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
            val bmpRatio = (workingBitmap.width.toFloat() / workingBitmap.height.coerceAtLeast(1).toFloat()).coerceIn(0.3f, 3f)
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
                        detectDragGestures { change, dragAmount ->
                            change.consume()
                            val dx = dragAmount.x / canvasSize.width.coerceAtLeast(1)
                            val dy = dragAmount.y / canvasSize.height.coerceAtLeast(1)
                            val px = change.position.x / canvasSize.width.coerceAtLeast(1)
                            val py = change.position.y / canvasSize.height.coerceAtLeast(1)
                            val nearLeft = kotlin.math.abs(px - left) < kotlin.math.abs(px - right)
                            val nearTop = kotlin.math.abs(py - top) < kotlin.math.abs(py - bottom)
                            if (nearLeft) left = (left + dx).coerceIn(0f, right - 0.15f)
                            else right = (right + dx).coerceIn(left + 0.15f, 1f)
                            if (nearTop) top = (top + dy).coerceIn(0f, bottom - 0.15f)
                            else bottom = (bottom + dy).coerceIn(top + 0.15f, 1f)
                        }
                    }
            ) {
                val rectLeft = left * size.width
                val rectTop = top * size.height
                val rectW = (right - left) * size.width
                val rectH = (bottom - top) * size.height
                drawRect(
                    color = Color(0xFF10B981),
                    topLeft = Offset(rectLeft, rectTop),
                    size = Size(rectW, rectH),
                    style = Stroke(width = 3.dp.toPx())
                )
                for (pt in listOf(Offset(rectLeft, rectTop), Offset(rectLeft + rectW, rectTop), Offset(rectLeft, rectTop + rectH), Offset(rectLeft + rectW, rectTop + rectH))) {
                    drawCircle(Color(0xFF10B981), radius = 8.dp.toPx(), center = pt)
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
                onClick = { onConfirmCrop(ImageInputHelper.cropBitmap(workingBitmap, left, top, right, bottom)) },
                modifier = Modifier.weight(1.4f).height(48.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Rounded.AutoFixHigh, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("اسکن نت")
            }
        }
    }
}
