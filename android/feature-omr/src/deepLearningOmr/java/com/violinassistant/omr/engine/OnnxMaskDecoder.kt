package com.violinassistant.omr.engine

import com.violinassistant.omr.model.EditableNote
import com.violinassistant.omr.model.EditableScore
import com.violinassistant.omr.model.NoteDuration
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.imgproc.Imgproc
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Decodes oemer ONNX multi-class segmentation maps into an [EditableScore]:
 * - model1Map: 0 = bg, 1 = stafflines, 2 = general symbols
 * - model2Map: 0 = bg, 1 = stems+rests, 2 = noteheads, 3 = clefs+keys
 */
internal object OnnxMaskDecoder {
    private data class NoteHeadBox(val cx: Double, val cy: Double, val w: Int, val h: Int, val solidRatio: Double)

    fun decode(
        width: Int,
        height: Int,
        model1Map: ByteArray,
        model2Map: ByteArray
    ): EditableScore {
        val rowPeaks = findStaffPeaksFromMask(width, height, model1Map)
        val staves = StaffPitchMapper.clusterStaffRowCandidates(rowPeaks, height)
        check(staves.isNotEmpty()) {
            "مدل هوش مصنوعی خطوط حامل را در تصویر تشخیص نداد. لطفاً کادر را اصلاح کنید."
        }

        val noteheadMask = Mat(height, width, CvType.CV_8UC1)
        val notePixels = ByteArray(width * height) { i -> if (model2Map[i].toInt() == 2) -1 else 0 }
        noteheadMask.put(0, 0, notePixels)

        val contours = mutableListOf<MatOfPoint>()
        val hierarchy = Mat()
        Imgproc.findContours(noteheadMask.clone(), contours, hierarchy, Imgproc.RETR_EXTERNAL, Imgproc.CHAIN_APPROX_SIMPLE)
        hierarchy.release()
        noteheadMask.release()

        val allBoxes = mutableListOf<NoteHeadBox>()
        for (cnt in contours) {
            val r = Imgproc.boundingRect(cnt)
            val area = Imgproc.contourArea(cnt)
            cnt.release()
            if (area < 9.0 || r.width < 3 || r.height < 3) continue
            val cx = r.x + r.width * 0.5
            val cy = r.y + r.height * 0.5
            val solidRatio = measureSymbolDensity(r.x, r.y, r.width, r.height, width, height, model1Map, model2Map)
            allBoxes.add(NoteHeadBox(cx, cy, r.width, r.height, solidRatio))
        }

        val notes = mutableListOf<EditableNote>()
        var noteIdx = 0
        for (staff in staves) {
            val s = staff.staffSpace
            val bandTop = staff.topY - 2.6 * s
            val bandBot = staff.bottomY + 2.6 * s
            val inStaff = allBoxes
                .filter { it.cy in bandTop..bandBot && it.w.toDouble() in (s * 0.4)..(s * 2.4) && it.h.toDouble() in (s * 0.35)..(s * 1.9) }
                .sortedBy { it.cx }
            val merged = deduplicate(inStaff, s)
            for (head in merged) {
                val dur = inferDuration(head, width, height, model1Map, model2Map, s)
                notes.add(StaffPitchMapper.mapYToTrebleNote("dl-${noteIdx++}", head.cy, staff, dur))
            }
        }

        check(notes.isNotEmpty()) {
            "نتی از تصویر استخراج نشد. لطفاً عکس واضح‌تر و بدون سایه ثبت کنید."
        }
        return EditableScore(
            title = "قطعه اسکن‌شده (AI)",
            tempoBpm = 80,
            beatsPerMeasure = 4,
            beatType = 4,
            fifths = 0,
            notes = notes
        )
    }

    private fun findStaffPeaksFromMask(width: Int, height: Int, model1Map: ByteArray): List<Double> {
        val minCount = width * 0.18
        val rowCounts = DoubleArray(height)
        for (y in 0 until height) {
            var count = 0
            val off = y * width
            for (x in 0 until width) if (model1Map[off + x].toInt() == 1) count++
            rowCounts[y] = count.toDouble()
        }
        val peaks = mutableListOf<Double>()
        for (y in 1 until height - 1) {
            if (rowCounts[y] >= minCount && rowCounts[y] >= rowCounts[y - 1] && rowCounts[y] >= rowCounts[y + 1]) {
                peaks.add(y.toDouble())
            }
        }
        return peaks
    }

    private fun measureSymbolDensity(
        x: Int, y: Int, w: Int, h: Int,
        imgW: Int, imgH: Int, m1: ByteArray, m2: ByteArray
    ): Double {
        var filled = 0
        var total = 0
        val yEnd = (y + h).coerceAtMost(imgH)
        val xEnd = (x + w).coerceAtMost(imgW)
        for (py in y.coerceAtLeast(0) until yEnd) {
            val row = py * imgW
            for (px in x.coerceAtLeast(0) until xEnd) {
                total++
                val idx = row + px
                if (m2[idx].toInt() == 2 || m1[idx].toInt() == 2) filled++
            }
        }
        return if (total > 0) filled.toDouble() / total else 1.0
    }

    private fun deduplicate(sorted: List<NoteHeadBox>, s: Double): List<NoteHeadBox> {
        val out = mutableListOf<NoteHeadBox>()
        for (box in sorted) {
            val prev = out.lastOrNull()
            if (prev != null && abs(prev.cx - box.cx) < s * 0.7 && abs(prev.cy - box.cy) < s * 0.65) continue
            out.add(box)
        }
        return out
    }

    private fun inferDuration(
        head: NoteHeadBox,
        imgW: Int,
        imgH: Int,
        m1: ByteArray,
        m2: ByteArray,
        s: Double
    ): NoteDuration {
        val cx = head.cx.roundToInt()
        val cy = head.cy.roundToInt()
        val hasStem = hasStemMaskPixels(cx, cy, imgW, imgH, m2, s)
        val isHollow = head.solidRatio < 0.62
        if (isHollow) return if (hasStem) NoteDuration.HALF else NoteDuration.WHOLE

        val beamBands = countStemTipBands(cx, cy, imgW, imgH, m1, m2, s)
        return when {
            beamBands >= 2 -> NoteDuration.SIXTEENTH
            beamBands == 1 -> NoteDuration.EIGHTH
            else -> NoteDuration.QUARTER
        }
    }

    private fun hasStemMaskPixels(cx: Int, cy: Int, w: Int, h: Int, m2: ByteArray, s: Double): Boolean {
        val x1 = (cx - s * 0.9).roundToInt().coerceIn(0, w - 1)
        val x2 = (cx + s * 0.9).roundToInt().coerceIn(x1 + 1, w)
        val y1 = (cy - s * 3.4).roundToInt().coerceIn(0, h - 1)
        val y2 = (cy + s * 3.4).roundToInt().coerceIn(y1 + 1, h)
        var stemPx = 0
        for (y in y1 until y2) {
            if (abs(y - cy) < s * 0.75) continue
            val row = y * w
            for (x in x1 until x2) if (m2[row + x].toInt() == 1) stemPx++
        }
        return stemPx >= (s * 1.2).roundToInt()
    }

    private fun countStemTipBands(
        cx: Int, cy: Int, w: Int, h: Int, m1: ByteArray, m2: ByteArray, s: Double
    ): Int {
        val probeX = (cx + s * 0.9).roundToInt().coerceIn(0, w - 1)
        val y1 = (cy - s * 3.5).roundToInt().coerceIn(0, h - 1)
        val y2 = (cy - s * 1.5).roundToInt().coerceIn(y1 + 1, h)
        var bands = 0
        var prevInk = false
        for (y in y1 until y2) {
            val idx = y * w + probeX
            val ink = m2[idx].toInt() == 1 || m1[idx].toInt() == 2
            if (ink && !prevInk) bands++
            prevInk = ink
        }
        return bands.coerceAtMost(2)
    }
}
