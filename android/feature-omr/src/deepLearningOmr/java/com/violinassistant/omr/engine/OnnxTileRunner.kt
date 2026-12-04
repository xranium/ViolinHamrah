package com.violinassistant.omr.engine

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import kotlinx.coroutines.ensureActive
import java.io.File
import java.nio.ByteBuffer
import java.nio.FloatBuffer
import kotlin.coroutines.coroutineContext

internal object OnnxTileRunner {
    suspend fun runTiledInference(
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
                val inInfo = session.inputInfo[inputName]?.info as? TensorInfo
                val outInfo = session.outputInfo[session.outputNames.iterator().next()]?.info as? TensorInfo
                val inShape = inInfo?.shape ?: longArrayOf(-1L, 256L, 256L, 3L)
                val outShape = outInfo?.shape ?: longArrayOf(-1L, 256L, 256L, 4L)
                val isNchw = inShape.getOrNull(1) == 3L
                val winSize = (if (isNchw) inShape.getOrNull(2) else inShape.getOrNull(1))
                    ?.toInt()?.takeIf { it in 64..1024 } ?: 256
                val outChannelsFirst = outShape.getOrNull(1)?.toInt()?.let { it in 2..8 } == true &&
                    outShape.getOrNull(3) != 3L && outShape.getOrNull(3) != 4L
                val numClasses = (if (outChannelsFirst) outShape.getOrNull(1) else outShape.lastOrNull())
                    ?.toInt()?.takeIf { it in 2..8 } ?: 4

                val step = (winSize * 5) / 6
                val xs = tileStarts(w, winSize, step)
                val ys = tileStarts(h, winSize, step)
                val totalTiles = xs.size * ys.size
                val probAcc = FloatArray(w * h * numClasses)
                val shape = if (isNchw) longArrayOf(1L, 3L, winSize.toLong(), winSize.toLong())
                else longArrayOf(1L, winSize.toLong(), winSize.toLong(), 3L)
                val expectUint8 = inInfo?.type == OnnxJavaType.UINT8
                val floatBuf = if (!expectUint8) FloatArray(winSize * winSize * 3) else null
                val byteBuf = if (expectUint8) ByteArray(winSize * winSize * 3) else null

                var done = 0
                for (ty in ys) {
                    for (tx in xs) {
                        coroutineContext.ensureActive()
                        if (floatBuf != null) fillTileFloat(pixels, w, h, tx, ty, winSize, isNchw, floatBuf)
                        if (byteBuf != null) fillTileBytes(pixels, w, h, tx, ty, winSize, isNchw, byteBuf)

                        val tensor = if (floatBuf != null) {
                            OnnxTensor.createTensor(env, FloatBuffer.wrap(floatBuf), shape)
                        } else {
                            OnnxTensor.createTensor(env, ByteBuffer.wrap(byteBuf!!), shape, OnnxJavaType.UINT8)
                        }
                        tensor.use { t ->
                            session.run(mapOf(inputName to t)).use { res ->
                                val outTensor = res[0] as OnnxTensor
                                accumulateBuffer(outTensor.floatBuffer, tx, ty, winSize, w, numClasses, outChannelsFirst, probAcc)
                            }
                        }
                        done++
                        val frac = progStart + (progEnd - progStart) * (done.toFloat() / totalTiles.coerceAtLeast(1))
                        onProgress(frac, "$stageLabel ($done از $totalTiles)")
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

    private fun fillTileFloat(pixels: IntArray, w: Int, h: Int, tx: Int, ty: Int, win: Int, nchw: Boolean, dst: FloatArray) {
        val plane = win * win
        var idx = 0
        for (dy in 0 until win) {
            val rowOff = (ty + dy).coerceIn(0, h - 1) * w
            for (dx in 0 until win) {
                val c = pixels[rowOff + (tx + dx).coerceIn(0, w - 1)]
                val b = (c and 0xFF).toFloat()
                val g = ((c ushr 8) and 0xFF).toFloat()
                val r = ((c ushr 16) and 0xFF).toFloat()
                if (nchw) {
                    val p = dy * win + dx
                    dst[p] = b; dst[plane + p] = g; dst[plane * 2 + p] = r
                } else {
                    dst[idx++] = b; dst[idx++] = g; dst[idx++] = r
                }
            }
        }
    }

    private fun fillTileBytes(pixels: IntArray, w: Int, h: Int, tx: Int, ty: Int, win: Int, nchw: Boolean, dst: ByteArray) {
        val plane = win * win
        var idx = 0
        for (dy in 0 until win) {
            val rowOff = (ty + dy).coerceIn(0, h - 1) * w
            for (dx in 0 until win) {
                val c = pixels[rowOff + (tx + dx).coerceIn(0, w - 1)]
                val b = (c and 0xFF).toByte()
                val g = ((c ushr 8) and 0xFF).toByte()
                val r = ((c ushr 16) and 0xFF).toByte()
                if (nchw) {
                    val p = dy * win + dx
                    dst[p] = b; dst[plane + p] = g; dst[plane * 2 + p] = r
                } else {
                    dst[idx++] = b; dst[idx++] = g; dst[idx++] = r
                }
            }
        }
    }

    private fun accumulateBuffer(
        fb: FloatBuffer, tx: Int, ty: Int, win: Int, w: Int, numClasses: Int, nchwOut: Boolean, probAcc: FloatArray
    ) {
        fb.rewind()
        val plane = win * win
        if (nchwOut) {
            for (c in 0 until numClasses) {
                val cBase = c * plane
                for (dy in 0 until win) {
                    val rowOff = (ty + dy) * w
                    for (dx in 0 until win) {
                        val pIdx = (rowOff + tx + dx) * numClasses + c
                        probAcc[pIdx] += fb.get(cBase + dy * win + dx)
                    }
                }
            }
        } else {
            for (dy in 0 until win) {
                val rowOff = (ty + dy) * w
                for (dx in 0 until win) {
                    var base = (rowOff + tx + dx) * numClasses
                    for (c in 0 until numClasses) probAcc[base++] += fb.get()
                }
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
