package com.violinassistant.omr.engine

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.Context
import android.graphics.Bitmap
import com.violinassistant.omr.OmrEngine
import com.violinassistant.omr.OmrEngineStatus
import com.violinassistant.omr.model.EditableScore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.FloatBuffer
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToInt

class DeepLearningOnnxOmrEngine : OmrEngine {
    override val engineNameFa: String = "تشخیص هوشمند با شبکه عصبی (oemer AI)"

    override fun checkReadiness(context: Context): OmrEngineStatus {
        if (!OpenCvBootstrap.ensureLoaded()) {
            return OmrEngineStatus.Error("بارگذاری OpenCV ناموفق بود.")
        }
        return if (OmrModelManager.areModelsDownloaded(context)) {
            OmrEngineStatus.Ready
        } else {
            OmrEngineStatus.NeedsModelDownload(
                totalSizeMb = OmrModelManager.APPROX_TOTAL_MB,
                titleFa = "دانلود مدل‌های هوش مصنوعی OMR",
                messageFa = "برای استفاده از موتور یادگیری عمیق (oemer U-Net + SegNet)، حدود ۱۰۹ مگابایت فایل مدل نیاز است. فایل‌ها یک‌بار ذخیره شده و پس از آن آفلاین کار می‌کنند."
            )
        }
    }

    override suspend fun ensureModelsReady(context: Context, onProgress: (Float, String) -> Unit) {
        OmrModelManager.downloadModels(context, onProgress)
    }

    override suspend fun recognize(
        context: Context,
        bitmap: Bitmap,
        onProgress: (Float, String) -> Unit
    ): EditableScore = withContext(Dispatchers.Default) {
        check(OpenCvBootstrap.ensureLoaded()) { "OpenCV آماده نیست." }
        check(OmrModelManager.areModelsDownloaded(context)) { "فایل‌های مدل هوش مصنوعی هنوز دانلود نشده‌اند." }

        onProgress(0.05f, "آماده‌سازی تصویر برای شبکه عصبی...")
        val scaled = scaleForOnnx(bitmap)
        val w = scaled.width
        val h = scaled.height
        val pixels = IntArray(w * h)
        scaled.getPixels(pixels, 0, w, 0, 0, w, h)

        val env = OrtEnvironment.getEnvironment()
        val m1Map = runTiledInference(env, OmrModelManager.model1File(context), pixels, w, h, 0.08f, 0.50f, "تحلیل خطوط حامل (مدل ۱)...", onProgress)
        val m2Map = runTiledInference(env, OmrModelManager.model2File(context), pixels, w, h, 0.50f, 0.90f, "تشخیص سرِ نت‌ها و دسته‌ها (مدل ۲)...", onProgress)

        onProgress(0.94f, "تبدیل ماسک‌های عصبی به نت موسیقی...")
        val score = OnnxMaskDecoder.decode(w, h, m1Map, m2Map)
        onProgress(1f, "تکمیل اسکن هوشمند")
        score
    }

    private fun scaleForOnnx(src: Bitmap): Bitmap {
        val targetW = 1280
        val w = src.width.coerceAtLeast(256)
        val h = src.height.coerceAtLeast(256)
        if (w <= targetW && w >= 256 && h >= 256) return src
        val ratio = targetW.toFloat() / w.toFloat()
        val nw = (w * ratio).roundToInt().coerceAtLeast(256)
        val nh = (h * ratio).roundToInt().coerceAtLeast(256)
        return Bitmap.createScaledBitmap(src, nw, nh, true)
    }

    private suspend fun runTiledInference(
        env: OrtEnvironment,
        modelFile: File,
        pixels: IntArray,
        w: Int,
        h: Int,
        progStart: Float,
        progEnd: Float,
        stageLabel: String,
        onProgress: (Float, String) -> Unit
    ): ByteArray {
        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(2, 4))
        }
        opts.use {
            env.createSession(modelFile.absolutePath, it).use { session ->
                val inputName = session.inputNames.iterator().next()
                val outputName = session.outputNames.iterator().next()
                val inInfo = session.inputInfo[inputName]?.info as? TensorInfo
                val outInfo = session.outputInfo[outputName]?.info as? TensorInfo
                val winSize = (inInfo?.shape?.getOrNull(1)?.toInt()?.takeIf { s -> s in 64..1024 }) ?: 256
                val numClasses = (outInfo?.shape?.lastOrNull()?.toInt()?.takeIf { c -> c in 2..8 }) ?: 4
                val step = (winSize * 3) / 4

                val xs = tileStarts(w, winSize, step)
                val ys = tileStarts(h, winSize, step)
                val totalTiles = xs.size * ys.size
                val probAcc = FloatArray(w * h * numClasses)
                val hitCount = FloatArray(w * h)
                val tileInput = FloatArray(winSize * winSize * 3)
                val shape = longArrayOf(1L, winSize.toLong(), winSize.toLong(), 3L)

                var done = 0
                for (ty in ys) {
                    for (tx in xs) {
                        coroutineContext.ensureActive()
                        fillTileBgrFloat(pixels, w, h, tx, ty, winSize, tileInput)
                        OnnxTensor.createTensor(env, FloatBuffer.wrap(tileInput), shape).use { tensor ->
                            session.run(mapOf(inputName to tensor)).use { result ->
                                @Suppress("UNCHECKED_CAST")
                                val raw = result[0].value as Array<Array<Array<FloatArray>>>
                                accumulateTile(raw[0], tx, ty, winSize, w, numClasses, probAcc, hitCount)
                            }
                        }
                        done++
                        val frac = progStart + (progEnd - progStart) * (done.toFloat() / totalTiles.coerceAtLeast(1))
                        onProgress(frac, stageLabel)
                    }
                }
                return argmaxMap(w, h, numClasses, probAcc)
            }
        }
    }

    private fun tileStarts(total: Int, win: Int, step: Int): List<Int> {
        if (total <= win) return listOf(0)
        val out = mutableListOf<Int>()
        var pos = 0
        while (pos < total) {
            val clamped = minOf(pos, total - win)
            if (out.lastOrNull() != clamped) out.add(clamped)
            if (clamped == total - win) break
            pos += step
        }
        return out
    }

    private fun fillTileBgrFloat(pixels: IntArray, w: Int, h: Int, tx: Int, ty: Int, win: Int, dst: FloatArray) {
        var idx = 0
        for (dy in 0 until win) {
            val sy = (ty + dy).coerceIn(0, h - 1)
            val rowOff = sy * w
            for (dx in 0 until win) {
                val sx = (tx + dx).coerceIn(0, w - 1)
                val c = pixels[rowOff + sx]
                // oemer inference.py reads via cv2.imread -> BGR float32 0..255
                dst[idx++] = (c and 0xFF).toFloat()
                dst[idx++] = ((c ushr 8) and 0xFF).toFloat()
                dst[idx++] = ((c ushr 16) and 0xFF).toFloat()
            }
        }
    }

    private fun accumulateTile(
        tileOut: Array<Array<FloatArray>>,
        tx: Int, ty: Int, win: Int, w: Int, numClasses: Int,
        probAcc: FloatArray, hitCount: FloatArray
    ) {
        for (dy in 0 until win) {
            val py = ty + dy
            val rowOff = py * w
            val rowOut = tileOut[dy]
            for (dx in 0 until win) {
                val px = tx + dx
                val pIdx = rowOff + px
                hitCount[pIdx] += 1f
                val base = pIdx * numClasses
                val probs = rowOut[dx]
                for (c in 0 until numClasses) probAcc[base + c] += probs[c]
            }
        }
    }

    private fun argmaxMap(w: Int, h: Int, numClasses: Int, probAcc: FloatArray): ByteArray {
        val out = ByteArray(w * h)
        for (i in out.indices) {
            val base = i * numClasses
            var bestC = 0
            var bestV = probAcc[base]
            for (c in 1 until numClasses) {
                val v = probAcc[base + c]
                if (v > bestV) { bestV = v; bestC = c }
            }
            out[i] = bestC.toByte()
        }
        return out
    }
}
