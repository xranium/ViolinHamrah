package com.violinassistant.omr

import com.violinassistant.omr.engine.BinaryImageUtils
import com.violinassistant.omr.engine.StaffLineDetector
import com.violinassistant.omr.engine.StaffPitchMapper
import com.violinassistant.omr.model.EditableNote
import com.violinassistant.omr.model.EditableScore
import com.violinassistant.omr.model.NoteDuration
import com.violinassistant.omr.musicxml.MusicXmlDraftParser
import com.violinassistant.omr.musicxml.MusicXmlSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.tan

class OmrEditorAndMapperTest {

    @Test
    fun `serializer and draft parser round-trip notes, rests, key, and tempo`() {
        val original = EditableScore(
            title = "تمرین اسکن",
            tempoBpm = 92,
            beatsPerMeasure = 3,
            beatType = 4,
            fifths = 2,
            notes = listOf(
                EditableNote("n1", "F", 1, 4, NoteDuration.QUARTER, false),
                EditableNote("n2", "A", 0, 4, NoteDuration.DOTTED_QUARTER, false),
                EditableNote("n3", "B", 0, 4, NoteDuration.EIGHTH, false),
                EditableNote("r1", "A", 0, 4, NoteDuration.HALF, true),
                EditableNote("n4", "D", 0, 5, NoteDuration.QUARTER, false)
            )
        )
        val xml = MusicXmlSerializer.toXml(original)
        assertTrue(xml.contains("<fifths>2</fifths>"))
        assertTrue(xml.contains("<sound tempo=\"92\"/>"))

        val parsed = MusicXmlDraftParser.fromXml(xml, "fallback")
        assertEquals("تمرین اسکن", parsed.title)
        assertEquals(92, parsed.tempoBpm)
        assertEquals(3, parsed.beatsPerMeasure)
        assertEquals(2, parsed.fifths)
        assertEquals(5, parsed.notes.size)
        assertEquals("F#4", parsed.notes[0].displayName())
        assertEquals(NoteDuration.DOTTED_QUARTER, parsed.notes[1].duration)
        assertTrue(parsed.notes[3].isRest)
        assertEquals(NoteDuration.HALF, parsed.notes[3].duration)
    }

    @Test
    fun `editable note semitone shift clamps within violin range`() {
        val low = EditableNote("l", "G", 0, 3, NoteDuration.QUARTER)
        assertEquals(55, low.shiftSemitone(-2).toMidi())

        val a4 = EditableNote("a", "A", 0, 4, NoteDuration.QUARTER)
        val sharp = a4.shiftSemitone(1)
        assertEquals("A#4", sharp.displayName())
        assertFalse(sharp.isRest)
    }

    @Test
    fun `staff cluster and treble clef Y mapping map E4 to F5 accurately`() {
        val peaks = listOf(100.0, 120.0, 140.0, 160.0, 180.0)
        val staves = StaffPitchMapper.clusterStaffRowCandidates(peaks, 1000)
        assertEquals(1, staves.size)
        val staff = staves[0]
        assertEquals(20.0, staff.staffSpace, 0.5)

        assertEquals("E4", StaffPitchMapper.mapYToTrebleNote("1", 180.0, staff, NoteDuration.QUARTER).displayName())
        assertEquals("F4", StaffPitchMapper.mapYToTrebleNote("2", 170.0, staff, NoteDuration.QUARTER).displayName())
        assertEquals("B4", StaffPitchMapper.mapYToTrebleNote("3", 140.0, staff, NoteDuration.QUARTER).displayName())
        assertEquals("F#5", StaffPitchMapper.mapYToTrebleNote("4", 100.0, staff, NoteDuration.HALF, fifths = 2).displayName())
    }

    @Test
    fun `skew estimation and full-page multi-staff detection ignore header noise`() {
        val w = 720
        val h = 640
        val s = 14
        val gray = IntArray(w * h) { 246 }
        for (y in 20..44) for (x in 180..520 step 9) gray[y * w + x] = 35
        val tanSkew = tan(2.0 * PI / 180.0)
        for (yTop in listOf(100, 260, 420)) {
            for (l in 0..4) {
                val ly = yTop + l * s
                for (x in 45 until (w - 45)) {
                    val sy = (ly + (x - w * 0.5) * tanSkew).roundToInt()
                    if (sy in 0 until h - 1) { gray[sy * w + x] = 20; gray[(sy + 1) * w + x] = 20 }
                }
            }
        }
        val bin = BinaryImageUtils.adaptiveBinarize(gray, w, h, windowRadius = 20, biasRatio = 0.85)
        val estSkew = BinaryImageUtils.estimateSkewAngleDeg(bin, w, h)
        assertTrue("Expected positive skew near +2.0, got $estSkew", estSkew in 1.0..3.0)
        val aligned = BinaryImageUtils.rotateBinary(bin, w, h, estSkew)
        val detected = StaffLineDetector.detectPageStaves(aligned, w, h)
        assertEquals(3, detected.staves.size)
    }
}
