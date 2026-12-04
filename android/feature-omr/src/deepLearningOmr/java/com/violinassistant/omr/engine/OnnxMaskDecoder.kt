package com.violinassistant.omr.engine

import com.violinassistant.omr.model.EditableNote
import com.violinassistant.omr.model.EditableScore
import com.violinassistant.omr.model.NoteDuration
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Decodes oemer ONNX multi-class segmentation maps into an [EditableScore] without native OpenCV:
 * - model1Map: 0 = bg, 1 = stafflines, 2 = symbols
 * - model2Map: 0 = bg, 1 = stems+rests, 2 = noteheads, 3 = clefs+keys
 */
internal object OnnxMaskDecoder {
    private data class NoteHeadBox(
        val cx: Double,
        val cy: Double,
        val w: Int,
        val h: Int,
        val solidRatio: Double
    )

    fun decode(
        width: Int,
        height: Int,
        model1Map: ByteArray,
        model2Map: ByteArray,
        fallbackBinaryMask: ByteArray
    ): EditableScore {
        // Primary staff detection from AI staff channel, plus classic fallback merge for curved/faint lines
        val aiStaffBinary = ByteArray(width * height) { i -> if (model1Map[i].toInt() == 1) 1 else 0 }
        val aiResult = StaffLineDetector.detectPageStaves(aiStaffBinary, width, height)
        val staves = if (aiResult.staves.isNotEmpty()) aiResult.staves
        else StaffLineDetector.detectPageStaves(fallbackBinaryMask, width, height).staves

        check(staves.isNotEmpty()) {
            "مدل هوش مصنوعی خطوط حامل را در تصویر تشخیص نداد. لطفاً کادر را اصلاح کنید."
        }

        val noteMask = ByteArray(width * height) { i -> if (model2Map[i].toInt() == 2) 1 else 0 }
        val boxes = BinaryImageUtils.extractConnectedComponents(noteMask, width, height, 0, height, minArea = 9)
        val noteHeads = boxes.map { b ->
            val ratio = measureHeadDensity(b.minX, b.minY, b.width, b.height, width, height, model1Map, model2Map)
            NoteHeadBox(b.centerX, b.centerY, b.width, b.height, ratio)
        }

        val notes = mutableListOf<EditableNote>()
        var noteIdx = 0
        for (staff in staves) {
            val baseS = staff.baseStaff.staffSpace
            val bandTop = (staff.baseStaff.topY - 2.6 * baseS).roundToInt().coerceIn(0, height - 1)
            val bandBot = (staff.baseStaff.bottomY + 2.6 * baseS).roundToInt().coerceIn(bandTop + 1, height)
            val clefEndX = findClefKeyEndX(width, bandTop, bandBot, model2Map, baseS)

            val inStaff = noteHeads.filter {
                it.cx >= clefEndX &&
                    it.cy in (bandTop.toDouble())..(bandBot.toDouble()) &&
                    it.w.toDouble() in (baseS * 0.40)..(baseS * 2.5) &&
                    it.h.toDouble() in (baseS * 0.35)..(baseS * 2.0)
            }.sortedBy { it.cx }

            val merged = deduplicate(inStaff, baseS)
            for (head in merged) {
                val localStaff = staff.staffAtX(head.cx)
                val localS = localStaff.staffSpace
                if (head.cy !in (localStaff.topY - 2.4 * localS)..(localStaff.bottomY + 2.4 * localS)) continue
                val dur = inferDuration(head, width, height, model1Map, model2Map, localS)
                notes.add(StaffPitchMapper.mapYToTrebleNote("dl-${noteIdx++}", head.cy, localStaff, dur))
            }
        }

        check(notes.isNotEmpty()) {
            "نتی از ماسک شبکه عصبی استخراج نشد. لطفاً عکس واضح‌تر و بدون سایه ثبت کنید."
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

    private fun findClefKeyEndX(
        width: Int,
        bandTop: Int,
        bandBot: Int,
        model2Map: ByteArray,
        s: Double
    ): Double {
        val searchW = (width * 0.24).roundToInt().coerceAtMost(width)
        var lastClefX = -1
        for (x in 0 until searchW) {
            var count = 0
            for (y in bandTop until bandBot) {
                if (model2Map[y * width + x].toInt() == 3) count++
            }
            if (count >= 3) lastClefX = x
        }
        return if (lastClefX > 0) lastClefX + s * 0.6 else width * 0.03
    }

    private fun measureHeadDensity(
        x: Int, y: Int, w: Int, h: Int,
        imgW: Int, imgH: Int, m1: ByteArray, m2: ByteArray
    ): Double {
        var filled = 0
        var total = 0
        val yEnd = min(y + h, imgH)
        val xEnd = min(x + w, imgW)
        for (py in max(0, y) until yEnd) {
            val row = py * imgW
            for (px in max(0, x) until xEnd) {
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
            if (prev != null && abs(prev.cx - box.cx) < s * 0.72 && abs(prev.cy - box.cy) < s * 0.65) continue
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
        val (upStemPx, dnStemPx) = measureVerticalStemPixels(cx, cy, imgW, imgH, m2, s)
        val hasStem = max(upStemPx, dnStemPx) >= (s * 1.1).roundToInt()
        val isHollow = head.solidRatio < 0.62
        if (isHollow) return if (hasStem) NoteDuration.HALF else NoteDuration.WHOLE

        val isUpStem = upStemPx >= dnStemPx
        val beamBands = countStemTipBands(cx, cy, isUpStem, imgW, imgH, m1, m2, s)
        return when {
            beamBands >= 2 -> NoteDuration.SIXTEENTH
            beamBands == 1 -> NoteDuration.EIGHTH
            else -> NoteDuration.QUARTER
        }
    }

    private fun measureVerticalStemPixels(cx: Int, cy: Int, w: Int, h: Int, m2: ByteArray, s: Double): Pair<Int, Int> {
        val x1 = (cx - s * 0.9).roundToInt().coerceIn(0, w - 1)
        val x2 = (cx + s * 0.9).roundToInt().coerceIn(x1 + 1, w)
        val upY1 = (cy - s * 3.5).roundToInt().coerceIn(0, h)
        val upY2 = (cy - s * 0.7).roundToInt().coerceIn(upY1, h)
        val dnY1 = (cy + s * 0.7).roundToInt().coerceIn(0, h)
        val dnY2 = (cy + s * 3.5).roundToInt().coerceIn(dnY1, h)
        var up = 0
        var dn = 0
        for (y in upY1 until upY2) {
            val row = y * w
            for (x in x1 until x2) if (m2[row + x].toInt() == 1) up++
        }
        for (y in dnY1 until dnY2) {
            val row = y * w
            for (x in x1 until x2) if (m2[row + x].toInt() == 1) dn++
        }
        return up to dn
    }

    private fun countStemTipBands(
        cx: Int, cy: Int, isUpStem: Boolean, w: Int, h: Int, m1: ByteArray, m2: ByteArray, s: Double
    ): Int {
        val probeX = (if (isUpStem) cx + s * 0.85 else cx - s * 0.85).roundToInt().coerceIn(0, w - 1)
        val y1 = (if (isUpStem) cy - s * 3.5 else cy + s * 1.5).roundToInt().coerceIn(0, h - 1)
        val y2 = (if (isUpStem) cy - s * 1.5 else cy + s * 3.5).roundToInt().coerceIn(y1 + 1, h)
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
