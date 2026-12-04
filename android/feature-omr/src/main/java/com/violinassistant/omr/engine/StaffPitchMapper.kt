package com.violinassistant.omr.engine

import com.violinassistant.omr.model.EditableNote
import com.violinassistant.omr.model.NoteDuration
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

data class StaffGroup(
    val lineYs: DoubleArray, // top (line 5 = F5) to bottom (line 1 = E4)
    val staffSpace: Double
) {
    val topY: Double get() = lineYs.first()
    val bottomY: Double get() = lineYs.last()
}

internal data class TrackedStaffGroup(
    val baseStaff: StaffGroup,
    val stripCentersX: DoubleArray,
    val stripLineYs: Array<DoubleArray> // [stripIndex][line 0..4]
) {
    fun staffAtX(x: Double): StaffGroup {
        if (stripCentersX.size < 2) return baseStaff
        if (x <= stripCentersX.first()) {
            val ys = stripLineYs.first()
            return StaffGroup(ys, ((ys[4] - ys[0]) / 4.0).coerceAtLeast(4.0))
        }
        if (x >= stripCentersX.last()) {
            val ys = stripLineYs.last()
            return StaffGroup(ys, ((ys[4] - ys[0]) / 4.0).coerceAtLeast(4.0))
        }
        var lo = 0
        while (lo + 1 < stripCentersX.size && stripCentersX[lo + 1] < x) lo++
        val hi = lo + 1
        val span = (stripCentersX[hi] - stripCentersX[lo]).coerceAtLeast(1.0)
        val t = ((x - stripCentersX[lo]) / span).coerceIn(0.0, 1.0)
        val ys = DoubleArray(5) { l ->
            stripLineYs[lo][l] * (1.0 - t) + stripLineYs[hi][l] * t
        }
        return StaffGroup(ys, ((ys[4] - ys[0]) / 4.0).coerceAtLeast(4.0))
    }
}

object StaffPitchMapper {
    private val DIATONIC_STEPS = arrayOf("C", "D", "E", "F", "G", "A", "B")
    private val SHARP_ORDER = arrayOf("F", "C", "G", "D", "A", "E", "B")
    private val FLAT_ORDER = arrayOf("B", "E", "A", "D", "G", "C", "F")

    /**
     * Groups raw horizontal peak Y coordinates into non-overlapping 5-line treble staves.
     */
    fun clusterStaffRowCandidates(
        peakYs: List<Double>,
        imgHeight: Int,
        targetSpace: Double? = null
    ): List<StaffGroup> {
        if (peakYs.size < 5) return emptyList()
        val sorted = peakYs.sorted()
        val mergeGap = max(3.5, (targetSpace ?: 14.0) * 0.28)
        val merged = mutableListOf<Double>()
        var acc = sorted[0]
        var count = 1
        for (i in 1 until sorted.size) {
            if (sorted[i] - (acc / count) <= mergeGap) {
                acc += sorted[i]
                count++
            } else {
                merged.add(acc / count)
                acc = sorted[i]
                count = 1
            }
        }
        merged.add(acc / count)
        if (merged.size < 5) return emptyList()

        val minS = targetSpace?.let { max(5.0, it * 0.68) } ?: 6.0
        val maxS = targetSpace?.let { minOf(imgHeight * 0.12, it * 1.38) } ?: (imgHeight * 0.10)

        val staves = mutableListOf<StaffGroup>()
        var i = 0
        while (i + 4 < merged.size) {
            val best = findFiveLineMatch(merged, i, minS, maxS, targetSpace)
            if (best != null) {
                staves.add(best.first)
                i = best.second + 1
            } else {
                i++
            }
        }
        return staves
    }

    private fun findFiveLineMatch(
        merged: List<Double>,
        startIdx: Int,
        minS: Double,
        maxS: Double,
        targetSpace: Double?
    ): Pair<StaffGroup, Int>? {
        val y0 = merged[startIdx]
        val lineIndices = IntArray(5)
        lineIndices[0] = startIdx

        // Try each plausible candidate for line 1 to anchor spacing S, allowing stray intermediate peaks
        var bestScore = Double.MAX_VALUE
        var bestLines: DoubleArray? = null
        var bestLastIdx = startIdx

        val maxAnchorIdx = minOf(merged.lastIndex, startIdx + 3)
        for (j in (startIdx + 1)..maxAnchorIdx) {
            val sCand = merged[j] - y0
            if (sCand !in minS..maxS) continue
            lineIndices[1] = j
            var prevY = merged[j]
            var searchFrom = j + 1
            var matched = true
            var errSum = targetSpace?.let { abs(sCand - it) / it } ?: 0.0

            for (line in 2..4) {
                var pickedIdx = -1
                var pickedErr = Double.MAX_VALUE
                while (searchFrom < merged.size) {
                    val gap = merged[searchFrom] - prevY
                    if (gap > sCand * 1.35) break
                    val relErr = abs(gap - sCand) / sCand
                    if (gap >= sCand * 0.68 && relErr <= 0.30 && relErr < pickedErr) {
                        pickedErr = relErr
                        pickedIdx = searchFrom
                    }
                    searchFrom++
                }
                if (pickedIdx < 0) {
                    matched = false
                    break
                }
                lineIndices[line] = pickedIdx
                errSum += pickedErr
                prevY = merged[pickedIdx]
                searchFrom = pickedIdx + 1
            }

            if (matched && errSum < bestScore) {
                bestScore = errSum
                bestLines = DoubleArray(5) { merged[lineIndices[it]] }
                bestLastIdx = lineIndices[4]
            }
        }

        val lines = bestLines ?: return null
        val diffs = DoubleArray(4) { lines[it + 1] - lines[it] }
        val medS = diffs.sorted()[2]
        if (diffs.any { abs(it - medS) > medS * 0.32 }) return null
        return StaffGroup(lines, medS) to bestLastIdx
    }

    /**
     * Maps a Y coordinate on a treble G-clef staff (bottom line = E4) to an [EditableNote].
     */
    fun mapYToTrebleNote(
        id: String,
        centerY: Double,
        staff: StaffGroup,
        duration: NoteDuration,
        fifths: Int = 0,
        explicitAlter: Int? = null
    ): EditableNote {
        val halfSpace = (staff.staffSpace * 0.5).coerceAtLeast(2.0)
        val stepsFromE4 = ((staff.bottomY - centerY) / halfSpace).roundToInt().coerceIn(-5, 14)
        // E4 has diatonic index 4*7 + 2 = 30
        val diatonicIdx = (30 + stepsFromE4).coerceIn(25, 44) // G3 .. E7
        val octave = diatonicIdx / 7
        val step = DIATONIC_STEPS[diatonicIdx % 7]
        val keyAlter = keySignatureAlter(step, fifths)
        val alter = (explicitAlter ?: keyAlter).coerceIn(-1, 1)
        return EditableNote(id = id, step = step, alter = alter, octave = octave, duration = duration, isRest = false)
    }

    fun keySignatureAlter(step: String, fifths: Int): Int = when {
        fifths > 0 && SHARP_ORDER.take(fifths.coerceAtMost(7)).contains(step) -> 1
        fifths < 0 && FLAT_ORDER.take((-fifths).coerceAtMost(7)).contains(step) -> -1
        else -> 0
    }
}
