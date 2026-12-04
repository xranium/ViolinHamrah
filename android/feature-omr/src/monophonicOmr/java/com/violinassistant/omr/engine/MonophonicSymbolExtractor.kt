package com.violinassistant.omr.engine

import com.violinassistant.omr.model.EditableNote
import com.violinassistant.omr.model.NoteDuration
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal object MonophonicSymbolExtractor {
    private data class StemInfo(val x: Int, val yTop: Int, val yBot: Int)
    private data class Candidate(val x: Double, val y: Double, val hollow: Boolean, val stem: StemInfo?)

    fun extractNotesFromStaff(
        noStaffMask: ByteArray,
        w: Int,
        h: Int,
        staff: TrackedStaffGroup,
        staffIndex: Int
    ): List<EditableNote> {
        val baseS = staff.baseStaff.staffSpace
        val bandTop = (staff.baseStaff.topY - 2.6 * baseS).roundToInt().coerceIn(0, h - 1)
        val bandBot = (staff.baseStaff.bottomY + 2.6 * baseS).roundToInt().coerceIn(bandTop + 1, h)

        val stems = detectVerticalStems(noStaffMask, w, staff, bandTop, bandBot, baseS)
        val headerEndX = findClefAndHeaderEndX(noStaffMask, w, bandTop, bandBot, baseS)

        val candidates = mutableListOf<Candidate>()
        collectFilledNoteheads(noStaffMask, w, bandTop, bandBot, baseS, headerEndX, stems, candidates)
        collectHollowNoteheads(noStaffMask, w, bandTop, bandBot, baseS, headerEndX, stems, candidates)

        if (candidates.isEmpty()) return emptyList()
        val deduped = deduplicate(candidates.sortedBy { it.x }, baseS)

        val notes = mutableListOf<EditableNote>()
        var counter = 0
        for (c in deduped) {
            val localStaff = staff.staffAtX(c.x)
            val localS = localStaff.staffSpace
            val validTop = localStaff.topY - 2.35 * localS
            val validBot = localStaff.bottomY + 2.35 * localS
            if (c.y !in validTop..validBot) continue

            val dur = classifyDuration(noStaffMask, w, bandTop, bandBot, c, localS)
            notes.add(
                StaffPitchMapper.mapYToTrebleNote(
                    id = "mono-$staffIndex-${counter++}",
                    centerY = c.y,
                    staff = localStaff,
                    duration = dur
                )
            )
        }
        return notes
    }

    private fun detectVerticalStems(
        mask: ByteArray,
        w: Int,
        staff: TrackedStaffGroup,
        bandTop: Int,
        bandBot: Int,
        s: Double
    ): List<StemInfo> {
        val minStemH = max(9, (s * 1.85).roundToInt())
        val maxStemThick = max(4, (s * 0.44).roundToInt())
        val raw = mutableListOf<StemInfo>()

        for (x in 0 until w) {
            var y = bandTop
            while (y < bandBot) {
                if (mask[y * w + x].toInt() == 0) { y++; continue }
                val y0 = y
                while (y < bandBot && mask[y * w + x].toInt() != 0) y++
                val len = y - y0
                if (len < minStemH) continue

                // Check stroke thinness near the middle of the vertical run
                val midY = (y0 + y) / 2
                var xL = x
                while (xL > 0 && x - xL <= maxStemThick && mask[midY * w + xL - 1].toInt() != 0) xL--
                var xR = x
                while (xR + 1 < w && xR - x <= maxStemThick && mask[midY * w + xR + 1].toInt() != 0) xR++
                if (xR - xL + 1 > maxStemThick) continue

                // Exclude full measure barlines (start/end very close to F5 and E4 without overhang beyond notehead)
                val ls = staff.staffAtX(x.toDouble())
                val isBarline = abs(y0 - ls.topY) < s * 0.45 && abs((y - 1) - ls.bottomY) < s * 0.45
                if (!isBarline) {
                    raw.add(StemInfo(x, y0, y - 1))
                }
            }
        }

        // Merge adjacent columns belonging to the same physical stem
        val merged = mutableListOf<StemInfo>()
        for (st in raw) {
            val prev = merged.lastOrNull()
            if (prev != null && st.x - prev.x <= maxStemThick && min(prev.yBot, st.yBot) > max(prev.yTop, st.yTop)) {
                merged[merged.lastIndex] = StemInfo(
                    x = (prev.x + st.x) / 2,
                    yTop = min(prev.yTop, st.yTop),
                    yBot = max(prev.yBot, st.yBot)
                )
            } else {
                merged.add(st)
            }
        }
        return merged
    }

    private fun findClefAndHeaderEndX(
        mask: ByteArray,
        w: Int,
        bandTop: Int,
        bandBot: Int,
        s: Double
    ): Double {
        val leftLimit = (w * 0.25).roundToInt()
        val roiH = bandBot - bandTop
        val boxes = BinaryImageUtils.extractConnectedComponents(mask, w, bandTop + roiH, bandTop, bandBot, minArea = (s * s * 0.5).roundToInt())
            .filter { it.minX < leftLimit }
        // Find tall G-clef spanning >= 3.2 * S in left 20% of staff
        val clef = boxes.filter { it.minX < w * 0.16 && it.height >= s * 3.1 && it.width <= s * 3.5 }
            .minByOrNull { it.minX }
        return if (clef != null) clef.maxX + s * 0.9 else w * 0.04
    }

    private fun collectFilledNoteheads(
        mask: ByteArray,
        w: Int,
        bandTop: Int,
        bandBot: Int,
        s: Double,
        headerEndX: Double,
        stems: List<StemInfo>,
        out: MutableList<Candidate>
    ) {
        val roiH = bandBot - bandTop
        if (roiH <= 4) return
        val kw = max(3, (s * 0.72).roundToInt())
        val kh = max(3, (s * 0.56).roundToInt())
        val erW = kw / 2
        val erH = kh / 2
        val opened = ByteArray(w * roiH)
        val eroded = ByteArray(w * roiH)

        // Rectangular core erosion inside ROI to separate noteheads from stems & thin beams
        for (ly in erH until roiH - erH) {
            val gy = bandTop + ly
            for (x in erW until w - erW) {
                var hits = 0
                var total = 0
                for (dy in -erH..erH) {
                    val row = (gy + dy) * w
                    for (dx in -erW..erW) {
                        total++
                        if (mask[row + x + dx].toInt() != 0) hits++
                    }
                }
                if (hits * 10 >= total * 8) eroded[ly * w + x] = 1
            }
        }
        // Dilate back so noteheads form clean solid ovals
        for (ly in erH until roiH - erH) {
            for (x in erW until w - erW) {
                if (eroded[ly * w + x].toInt() == 0) continue
                for (dy in -erH..erH) {
                    val row = (ly + dy) * w
                    for (dx in -erW..erW) opened[row + x + dx] = 1
                }
            }
        }

        val boxes = BinaryImageUtils.extractConnectedComponents(opened, w, roiH, 0, roiH, minArea = max(9, (s * s * 0.28).roundToInt()))
        for (b in boxes) {
            val cx = b.centerX
            if (cx < headerEndX) continue
            val cy = bandTop + b.centerY
            val aspect = b.width.toDouble() / b.height.coerceAtLeast(1)
            val validSize = b.width.toDouble() in (s * 0.55)..(s * 2.0) &&
                b.height.toDouble() in (s * 0.45)..(s * 1.65) &&
                aspect in 0.68..1.95
            if (!validSize) continue

            // Filled notes MUST have an attached vertical stem nearby (eliminates slurs/dynamics/text!)
            val nearStem = stems.firstOrNull { st ->
                abs(st.x - cx) <= s * 1.15 &&
                    cy >= st.yTop - s * 0.95 &&
                    cy <= st.yBot + s * 0.95
            } ?: continue
            out.add(Candidate(cx, cy, hollow = false, stem = nearStem))
        }
    }

    private fun collectHollowNoteheads(
        mask: ByteArray,
        w: Int,
        bandTop: Int,
        bandBot: Int,
        s: Double,
        headerEndX: Double,
        stems: List<StemInfo>,
        out: MutableList<Candidate>
    ) {
        val roiH = bandBot - bandTop
        if (roiH <= 4) return
        // Invert inside ROI and find white enclosed holes
        val inv = ByteArray(w * roiH)
        for (ly in 0 until roiH) {
            val mRow = (bandTop + ly) * w
            val iRow = ly * w
            for (x in 0 until w) {
                if (mask[mRow + x].toInt() == 0) inv[iRow + x] = 1
            }
        }
        val holes = BinaryImageUtils.extractConnectedComponents(inv, w, roiH, 0, roiH, minArea = max(6, (s * s * 0.14).roundToInt()))
        for (hole in holes) {
            if (hole.minX <= 2 || hole.maxX >= w - 3 || hole.minY <= 1 || hole.maxY >= roiH - 2) continue
            val cx = hole.centerX
            if (cx < headerEndX) continue
            val cy = bandTop + hole.centerY
            val inSize = hole.width.toDouble() in (s * 0.42)..(s * 1.75) &&
                hole.height.toDouble() in (s * 0.30)..(s * 1.25)
            if (!inSize) continue

            // Verify dark ink surrounds the hole on left, right, top, and bottom
            val probeTop = (cy - hole.height * 0.85).roundToInt().coerceIn(bandTop, bandBot - 1)
            val probeBot = (cy + hole.height * 0.85).roundToInt().coerceIn(bandTop, bandBot - 1)
            val probeLeft = (hole.minX - max(2, (s * 0.35).roundToInt())).coerceAtLeast(0)
            val probeRight = (hole.maxX + max(2, (s * 0.35).roundToInt())).coerceAtMost(w - 1)
            val cxi = cx.roundToInt().coerceIn(0, w - 1)
            val cyi = cy.roundToInt().coerceIn(bandTop, bandBot - 1)
            val enclosed = mask[probeTop * w + cxi].toInt() != 0 &&
                mask[probeBot * w + cxi].toInt() != 0 &&
                mask[cyi * w + probeLeft].toInt() != 0 &&
                mask[cyi * w + probeRight].toInt() != 0
            if (!enclosed) continue

            val nearStem = stems.firstOrNull { st ->
                abs(st.x - cx) <= s * 1.15 && cy >= st.yTop - s * 0.95 && cy <= st.yBot + s * 0.95
            }
            out.add(Candidate(cx, cy, hollow = true, stem = nearStem))
        }
    }

    private fun deduplicate(sorted: List<Candidate>, s: Double): List<Candidate> {
        val out = mutableListOf<Candidate>()
        for (c in sorted) {
            val prev = out.lastOrNull()
            if (prev != null && abs(prev.x - c.x) < s * 0.72 && abs(prev.y - c.y) < s * 0.65) {
                if (!prev.hollow && c.hollow) out[out.lastIndex] = c
                continue
            }
            out.add(c)
        }
        return out
    }

    private fun classifyDuration(
        mask: ByteArray,
        w: Int,
        bandTop: Int,
        bandBot: Int,
        c: Candidate,
        s: Double
    ): NoteDuration {
        val dotted = hasAugmentationDot(mask, w, bandTop, bandBot, c.x.roundToInt(), c.y.roundToInt(), s)
        val stem = c.stem
        if (c.hollow) {
            return when {
                stem == null -> NoteDuration.WHOLE
                dotted -> NoteDuration.DOTTED_HALF
                else -> NoteDuration.HALF
            }
        }
        val beams = if (stem != null) countBeamsAtStemTip(mask, w, bandTop, bandBot, stem, c.y, s) else 0
        return when {
            beams >= 2 -> NoteDuration.SIXTEENTH
            beams == 1 -> NoteDuration.EIGHTH
            dotted -> NoteDuration.DOTTED_QUARTER
            else -> NoteDuration.QUARTER
        }
    }

    private fun countBeamsAtStemTip(
        mask: ByteArray,
        w: Int,
        bandTop: Int,
        bandBot: Int,
        stem: StemInfo,
        noteY: Double,
        s: Double
    ): Int {
        val isUpStem = abs(noteY - stem.yBot) < abs(noteY - stem.yTop)
        val tipY1 = if (isUpStem) stem.yTop.coerceIn(bandTop, bandBot - 1)
        else (stem.yBot - (s * 1.4).roundToInt()).coerceIn(bandTop, bandBot - 1)
        val tipY2 = if (isUpStem) (stem.yTop + (s * 1.4).roundToInt()).coerceIn(tipY1 + 1, bandBot)
        else (stem.yBot + 1).coerceIn(tipY1 + 1, bandBot)

        val probeX = (stem.x + (s * 0.65).roundToInt()).coerceIn(0, w - 1)
        var transitions = 0
        var wasInk = false
        for (y in tipY1 until tipY2) {
            val isInk = mask[y * w + probeX].toInt() != 0
            if (isInk && !wasInk) transitions++
            wasInk = isInk
        }
        return transitions.coerceAtMost(2)
    }

    private fun hasAugmentationDot(
        mask: ByteArray,
        w: Int,
        bandTop: Int,
        bandBot: Int,
        cx: Int,
        cy: Int,
        s: Double
    ): Boolean {
        val x1 = (cx + s * 0.72).roundToInt().coerceIn(0, w - 1)
        val x2 = (cx + s * 1.50).roundToInt().coerceIn(x1 + 1, w)
        val y1 = (cy - s * 0.60).roundToInt().coerceIn(bandTop, bandBot - 1)
        val y2 = (cy + s * 0.45).roundToInt().coerceIn(y1 + 1, bandBot)
        var nz = 0
        for (y in y1 until y2) {
            val row = y * w
            for (x in x1 until x2) if (mask[row + x].toInt() != 0) nz++
        }
        val expected = s * s * 0.14
        return nz in (expected * 0.35).roundToInt()..(expected * 2.2).roundToInt()
    }
}
