package com.violinassistant.omr

import com.violinassistant.omr.engine.BinaryImageUtils
import com.violinassistant.omr.engine.MonophonicSymbolExtractor
import com.violinassistant.omr.engine.StaffLineDetector
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.tan

class MonophonicPipelineTest {

    @Test
    fun `skewed multi-staff full page extracts all notes across every staff`() {
        val w = 720
        val h = 640
        val s = 14
        val gray = IntArray(w * h) { 246 }

        for (y in 20..44) for (x in 180..520 step 9) gray[y * w + x] = 35
        val tanSkew = tan(2.0 * PI / 180.0)
        fun drawInk(x: Int, y: Int) {
            val sy = (y + (x - w * 0.5) * tanSkew).roundToInt()
            if (x in 0 until w && sy in 0 until h) gray[sy * w + x] = 20
        }
        fun fillDisk(cx: Int, cy: Int, rx: Int, ry: Int) {
            for (dy in -ry..ry) for (dx in -rx..rx) {
                if ((dx * dx).toDouble() / (rx * rx) + (dy * dy).toDouble() / (ry * ry) <= 1.0) drawInk(cx + dx, cy + dy)
            }
        }

        for (yTop in listOf(100, 260, 420)) {
            for (l in 0..4) {
                val ly = yTop + l * s
                for (x in 45 until (w - 45)) { drawInk(x, ly); drawInk(x, ly + 1) }
            }
            for (y in (yTop - s)..(yTop + 5 * s)) for (dx in -3..3) drawInk(68 + dx, y)

            for ((nx, ny) in listOf(170 to (yTop + 4 * s), 290 to (yTop + 3 * s), 410 to (yTop + 2 * s))) {
                fillDisk(nx, ny, 7, 5)
                for (sy in (ny - 3 * s)..ny) { drawInk(nx + 6, sy); drawInk(nx + 7, sy) }
            }
        }

        val bin = BinaryImageUtils.adaptiveBinarize(gray, w, h, windowRadius = 20, biasRatio = 0.85)
        val estSkew = BinaryImageUtils.estimateSkewAngleDeg(bin, w, h)
        val aligned = BinaryImageUtils.rotateBinary(bin, w, h, estSkew)
        val detected = StaffLineDetector.detectPageStaves(aligned, w, h)
        assertEquals(3, detected.staves.size)

        val noStaff = StaffLineDetector.removeStaffLines(aligned, w, h, detected)
        val notes = detected.staves.flatMapIndexed { idx, st ->
            MonophonicSymbolExtractor.extractNotesFromStaff(noStaff, w, h, st, idx)
        }
        assertEquals(9, notes.size)
        assertEquals("E4", notes[0].displayName())
        assertEquals("G4", notes[1].displayName())
        assertEquals("B4", notes[2].displayName())
    }
}
