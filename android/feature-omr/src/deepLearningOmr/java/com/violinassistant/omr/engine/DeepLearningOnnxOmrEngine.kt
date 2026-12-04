package com.violinassistant.omr.engine

import ai.onnxruntime.OrtEnvironment
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import com.violinassistant.omr.OmrEngine
import com.violinassistant.omr.OmrEngineStatus
import com.violinassistant.omr.model.EditableScore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs

class DeepLearningOnnxOmrEngine : OmrEngine {
    override val engineNameFa: String = "تشخیص هوشمند با شبکه عصبی (oemer AI)"

    override fun checkReadiness(context: Context): OmrEngineStatus =
        if (OmrModelManager.areModelsDownloaded(context)) {
            OmrEngineStatus.Ready
        } else {
            OmrEngineStatus.NeedsModelDownload(
                totalSizeMb = OmrModelManager.APPROX_TOTAL_MB,
                titleFa = "دانلود مدل‌های هوش مصنوعی OMR",
                messageFa = "برای استفاده از موتور یادگیری عمیق (oemer U-Net + SegNet)، حدود ۱۰۹ مگابایت فایل مدل نیاز است. فایل‌ها یک‌بار ذخیره شده و پس از آن آفلاین کار می‌کنند."
            )
        }

    override suspend fun ensureModelsReady(context: Context, onProgress: (Float, String) -> Unit) {
        OmrModelManager.downloadModels(context, onProgress)
    }

    override suspend fun recognize(
        context: Context,
        bitmap: Bitmap,
        onProgress: (Float, String) -> Unit
    ): EditableScore = withContext(Dispatchers.Default) {
        check(OmrModelManager.areModelsDownloaded(context)) { "فایل‌های مدل هوش مصنوعی هنوز دانلود نشده‌اند." }

        onProgress(0.04f, "تصحیح کجی و آماده‌سازی تصویر...")
        val scaled = scaleForOnnx(bitmap)
        val (alignedBmp, fallbackMask) = deskewedBinaryAndBitmap(scaled)
        val w = alignedBmp.width
        val h = alignedBmp.height
        val pixels = IntArray(w * h)
        alignedBmp.getPixels(pixels, 0, w, 0, 0, w, h)

        val env = OrtEnvironment.getEnvironment()
        val m1Map = OnnxTileRunner.runTiledInference(
            env, OmrModelManager.model1File(context), pixels, w, h, 0.08f, 0.50f, "مدل ۱ (خطوط حامل)", onProgress
        )
        val m2Map = OnnxTileRunner.runTiledInference(
            env, OmrModelManager.model2File(context), pixels, w, h, 0.50f, 0.90f, "مدل ۲ (نت‌ها و سرکلید)", onProgress
        )

        onProgress(0.94f, "استخراج نت‌های موسیقی از ماسک عصبی...")
        val score = OnnxMaskDecoder.decode(w, h, m1Map, m2Map, fallbackMask)
        onProgress(1f, "تکمیل اسکن هوشمند")
        score
    }

    private fun scaleForOnnx(src: Bitmap): Bitmap {
        val scaled = BinaryImageUtils.scaleMaxDimension(src, maxDim = 1344)
        if (scaled.width >= 288 && scaled.height >= 288) return scaled
        val nw = scaled.width.coerceAtLeast(288)
        val nh = scaled.height.coerceAtLeast(288)
        return Bitmap.createScaledBitmap(scaled, nw, nh, true)
    }

    private fun deskewedBinaryAndBitmap(src: Bitmap): Pair<Bitmap, ByteArray> {
        val w = src.width
        val h = src.height
        val gray = BinaryImageUtils.bitmapToGray(src)
        val rawMask = BinaryImageUtils.adaptiveBinarize(gray, w, h, windowRadius = 22, biasRatio = 0.85)
        val skew = BinaryImageUtils.estimateSkewAngleDeg(rawMask, w, h)
        if (abs(skew) < 0.35) return src to rawMask

        val rotatedBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(rotatedBmp)
        canvas.drawColor(Color.WHITE)
        val matrix = Matrix().apply { postRotate(-skew.toFloat(), w * 0.5f, h * 0.5f) }
        canvas.drawBitmap(src, matrix, null)
        val alignedMask = BinaryImageUtils.rotateBinary(rawMask, w, h, skew)
        return rotatedBmp to alignedMask
    }
}
