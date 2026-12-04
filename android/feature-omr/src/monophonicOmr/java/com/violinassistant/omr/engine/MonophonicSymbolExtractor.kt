package com.violinassistant.omr.engine

import com.violinassistant.omr.model.EditableNote
import com.violinassistant.omr.model.NoteDuration
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.Rect
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.roundToInt

internal object MonophonicSymbolExtractor {
    private data class Candidate(val x: Double, val y: Double, val w: Int, val h: Int, val hollow: Boolean)

    fun extractNotesFromStaff(
        noStaffBinary: Mat,
        staff: StaffGroup,
        staffIndex: Int
    ): List<EditableNote> {
        val s = staff.staffSpace
        val top = (staff.topY - 2.6 * s).roundToInt().coerceIn(0, noStaffBinary.rows() - 1)
        val bottom = (staff.bottomY + 2.6 * s).roundToInt().coerceIn(top + 1, noStaffBinary.rows())
        val roi = noStaffBinary.submat(top, bottom, 0, noStaffBinary.cols())

        // 1. Filled noteheads via elliptical morphological opening
        val kw = (s * 0.85).roundToInt().coerceAtLeast(3)
        val kh = (s * 0.68).roundToInt().coerceAtLeast(3)
        val ellipseKernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(kw.toDouble(), kh.toDouble()))
        val filledHeads = Mat()
        Imgproc.morphologyEx(roi, filledHeads, Imgproc.MORPH_OPEN, ellipseKernel)

        val candidates = mutableListOf<Candidate>()
        collectFilledCandidates(filledHeads, s, top, candidates)
        collectHollowCandidates(roi, s, top, candidates)

        filledHeads.release()
        ellipseKernel.release()

        if (candidates.isEmpty()) {
            roi.release()
            return emptyList()
        }

        // Deduplicate & sort left-to-right, skipping opening clef/time signature region when dense
        val sorted = deduplicateCandidates(candidates.sortedBy { it.x }, s)
        val headerCutoffX = estimateClefCutoff(sorted, s)

        val notes = mutableListOf<EditableNote>()
        var counter = 0
        for (c in sorted) {
            if (c.x < headerCutoffX) continue
            val localY = c.y - top
            val dur = classifyDuration(roi, c.x.roundToInt(), localY.roundToInt(), c.hollow, s)
            notes.add(
                StaffPitchMapper.mapYToTrebleNote(
                    id = "mono-$staffIndex-${counter++}",
                    centerY = c.y,
                    staff = staff,
                    duration = dur
                )
            )
        }
        roi.release()
        return notes
    }

    private fun collectFilledCandidates(
        filledHeads: Mat,
        s: Double,
        topOffset: Int,
        out: MutableList<Candidate>
    ) {
        val contours = mutableListOf<MatOfPoint>()
        val hierarchy = Mat()
        Imgproc.findContours(filledHeads.clone(), contours, hierarchy, Imgproc.RETR_EXTERNAL, Imgproc.CHAIN_APPROX_SIMPLE)
        for (cnt in contours) {
            val rect = Imgproc.boundingRect(cnt)
            val area = Imgproc.contourArea(cnt)
            val aspect = rect.width.toDouble() / rect.height.coerceAtLeast(1)
            val inSize = rect.width.toDouble() in (s * 0.55)..(s * 2.1) && rect.height.toDouble() in (s * 0.50)..(s * 1.65)
            val validShape = aspect in 0.65..2.0 && area >= s * s * 0.25
            if (inSize && validShape) {
                out.add(Candidate(rect.x + rect.width * 0.5, topOffset + rect.y + rect.height * 0.5, rect.width, rect.height, hollow = false))
            }
            cnt.release()
        }
        hierarchy.release()
    }

    private fun collectHollowCandidates(
        roi: Mat,
        s: Double,
        topOffset: Int,
        out: MutableList<Candidate>
    ) {
        val contours = mutableListOf<MatOfPoint>()
        val hierarchy = Mat()
        Imgproc.findContours(roi.clone(), contours, hierarchy, Imgproc.RETR_CCOMP, Imgproc.CHAIN_APPROX_SIMPLE)
        if (hierarchy.cols() <= 0) {
            hierarchy.release()
            return
        }
        for (idx in contours.indices) {
            val childIdx = hierarchy.get(0, idx)[2].toInt()
            if (childIdx < 0) continue // only check blobs enclosing a white interior hole
            val rect = Imgproc.boundingRect(contours[idx])
            val innerRect = Imgproc.boundingRect(contours[childIdx])
            val isNoteSize = innerRect.width.toDouble() in (s * 0.45)..(s * 1.8) && innerRect.height.toDouble() in (s * 0.35)..(s * 1.3)
            if (isNoteSize && rect.height <= s * 5.2 && rect.width <= s * 2.8) {
                val cx = innerRect.x + innerRect.width * 0.5
                val cy = topOffset + innerRect.y + innerRect.height * 0.5
                out.add(Candidate(cx, cy, innerRect.width, innerRect.height, hollow = true))
            }
        }
        contours.forEach { it.release() }
        hierarchy.release()
    }

    private fun deduplicateCandidates(sorted: List<Candidate>, s: Double): List<Candidate> {
        val out = mutableListOf<Candidate>()
        for (c in sorted) {
            val prev = out.lastOrNull()
            if (prev != null && kotlin.math.abs(prev.x - c.x) < s * 0.75 && kotlin.math.abs(prev.y - c.y) < s * 0.65) {
                continue
            }
            out.add(c)
        }
        return out
    }

    private fun estimateClefCutoff(sorted: List<Candidate>, s: Double): Double {
        if (sorted.size <= 2) return 0.0
        val firstX = sorted.first().x
        // Skip G-clef/time-signature artifacts clustered in the first 3.5*S pixels if notes exist beyond
        val beyond = sorted.count { it.x > firstX + s * 3.8 }
        return if (beyond >= 2) firstX + s * 3.2 else 0.0
    }

    private fun classifyDuration(roi: Mat, cx: Int, cy: Int, hollow: Boolean, s: Double): NoteDuration {
        val hasStem = hasVerticalStem(roi, cx, cy, s)
        val dotted = hasAugmentationDot(roi, cx, cy, s)
        if (hollow) {
            return when {
                !hasStem -> NoteDuration.WHOLE
                dotted -> NoteDuration.DOTTED_HALF
                else -> NoteDuration.HALF
            }
        }
        val beamCount = if (hasStem) countBeamsAtStemTip(roi, cx, cy, s) else 0
        return when {
            beamCount >= 2 -> NoteDuration.SIXTEENTH
            beamCount == 1 -> NoteDuration.EIGHTH
            dotted -> NoteDuration.DOTTED_QUARTER
            else -> NoteDuration.QUARTER
        }
    }

    private fun hasVerticalStem(roi: Mat, cx: Int, cy: Int, s: Double): Boolean {
        val rx1 = (cx - s * 0.9).roundToInt().coerceIn(0, roi.cols() - 1)
        val rx2 = (cx + s * 0.9).roundToInt().coerceIn(rx1 + 1, roi.cols())
        val upY1 = (cy - s * 3.4).roundToInt().coerceIn(0, roi.rows())
        val upY2 = (cy - s * 0.8).roundToInt().coerceIn(upY1, roi.rows())
        val dnY1 = (cy + s * 0.8).roundToInt().coerceIn(0, roi.rows())
        val dnY2 = (cy + s * 3.4).roundToInt().coerceIn(dnY1, roi.rows())
        val upFill = if (upY2 > upY1) roi.submat(upY1, upY2, rx1, rx2).let { m -> Core.countNonZero(m).also { m.release() } } else 0
        val dnFill = if (dnY2 > dnY1) roi.submat(dnY1, dnY2, rx1, rx2).let { m -> Core.countNonZero(m).also { m.release() } } else 0
        return maxOf(upFill, dnFill) > (s * 1.4).roundToInt()
    }

    private fun countBeamsAtStemTip(roi: Mat, cx: Int, cy: Int, s: Double): Int {
        val rx1 = (cx - s * 0.2).roundToInt().coerceIn(0, roi.cols() - 1)
        val rx2 = (cx + s * 1.4).roundToInt().coerceIn(rx1 + 1, roi.cols())
        val y1 = (cy - s * 3.6).roundToInt().coerceIn(0, roi.rows() - 1)
        val y2 = (cy - s * 1.6).roundToInt().coerceIn(y1 + 1, roi.rows())
        val tip = roi.submat(y1, y2, rx1, rx2)
        var transitions = 0
        val midCol = tip.cols() / 2
        var wasInk = false
        for (r in 0 until tip.rows()) {
            val isInk = tip.get(r, midCol)[0] > 128.0
            if (isInk && !wasInk) transitions++
            wasInk = isInk
        }
        tip.release()
        return transitions.coerceAtMost(2)
    }

    private fun hasAugmentationDot(roi: Mat, cx: Int, cy: Int, s: Double): Boolean {
        val x1 = (cx + s * 0.7).roundToInt().coerceIn(0, roi.cols() - 1)
        val x2 = (cx + s * 1.45).roundToInt().coerceIn(x1 + 1, roi.cols())
        val y1 = (cy - s * 0.65).roundToInt().coerceIn(0, roi.rows() - 1)
        val y2 = (cy + s * 0.45).roundToInt().coerceIn(y1 + 1, roi.rows())
        val sub = roi.submat(y1, y2, x1, x2)
        val nz = Core.countNonZero(sub)
        sub.release()
        val expectedArea = s * s * 0.14
        return nz in (expectedArea * 0.35).roundToInt()..(expectedArea * 2.2).roundToInt()
    }
}
