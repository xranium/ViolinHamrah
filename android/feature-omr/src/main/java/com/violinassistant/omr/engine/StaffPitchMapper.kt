package com.violinassistant.omr.engine

import com.violinassistant.omr.model.EditableNote
import com.violinassistant.omr.model.NoteDuration
import kotlin.math.abs
import kotlin.math.roundToInt

data class StaffGroup(
    val lineYs: DoubleArray, // top (line 5 = F5) to bottom (line 1 = E4)
    val staffSpace: Double
) {
    val topY: Double get() = lineYs.first()
    val bottomY: Double get() = lineYs.last()
}

object StaffPitchMapper {
    private val DIATONIC_STEPS = arrayOf("C", "D", "E", "F", "G", "A", "B")
    private val SHARP_ORDER = arrayOf("F", "C", "G", "D", "A", "E", "B")
    private val FLAT_ORDER = arrayOf("B", "E", "A", "D", "G", "C", "F")

    /**
     * Groups raw horizontal peak Y coordinates into 5-line treble staves.
     */
    fun clusterStaffRowCandidates(peakYs: List<Double>, imgHeight: Int): List<StaffGroup> {
        if (peakYs.size < 5) return emptyList()
        val sorted = peakYs.sorted()
        val merged = mutableListOf<Double>()
        var acc = sorted[0]
        var count = 1
        for (i in 1 until sorted.size) {
            if (sorted[i] - (acc / count) <= 3.5) {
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

        val staves = mutableListOf<StaffGroup>()
        var i = 0
        while (i + 4 < merged.size) {
            val diffs = (0 until 4).map { merged[i + it + 1] - merged[i + it] }
            val medianSpace = diffs.sorted()[2]
            val validSpacing = medianSpace in 5.0..(imgHeight * 0.12) &&
                diffs.all { abs(it - medianSpace) <= medianSpace * 0.38 }
            if (validSpacing) {
                val lines = DoubleArray(5) { merged[i + it] }
                staves.add(StaffGroup(lines, medianSpace))
                i += 5
            } else {
                i++
            }
        }
        return staves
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
        val diatonicIdx = (30 + stepsFromE4).coerceIn(25, 44) // G3 (3*7+4=25) .. E7 (6*7+2=44)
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
