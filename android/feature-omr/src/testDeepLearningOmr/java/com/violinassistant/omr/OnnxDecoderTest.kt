package com.violinassistant.omr

import com.violinassistant.omr.engine.OnnxMaskDecoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.roundToInt

class OnnxDecoderTest {

    @Test
    fun `onnx mask decoder decodes multi-staff segmentation without opencv`() {
        val w = 480
        val h = 360
        val m1 = ByteArray(w * h)
        val m2 = ByteArray(w * h)
        val s = 14
        for (yTop in listOf(60, 200)) {
            for (l in 0..4) {
                val y = yTop + l * s
                for (x in 30 until 450) { m1[y * w + x] = 1; m1[(y + 1) * w + x] = 1 }
            }
            for (y in yTop..(yTop + 4 * s)) for (x in 42..54) m2[y * w + x] = 3
            for ((nx, ny) in listOf(140 to (yTop + (2.5 * s).roundToInt()), 260 to (yTop + (1.5 * s).roundToInt()))) {
                for (dy in -5..5) for (dx in -7..7) {
                    if (dx * dx / 49.0 + dy * dy / 25.0 <= 1.0) m2[(ny + dy) * w + (nx + dx)] = 2
                }
                for (sy in (ny - 3 * s)..ny) m2[sy * w + (nx + 6)] = 1
            }
        }
        val score = OnnxMaskDecoder.decode(w, h, m1, m2, ByteArray(w * h))
        assertEquals(4, score.notes.size)
        assertTrue(abs(score.notes[0].toMidi() - 69) <= 1)
        assertTrue(abs(score.notes[1].toMidi() - 72) <= 1)
    }
}
