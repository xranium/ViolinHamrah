package com.violinassistant.app

import com.violinassistant.app.musicxml.MusicXmlParser
import com.violinassistant.omr.model.EditableNote
import com.violinassistant.omr.model.EditableScore
import com.violinassistant.omr.model.NoteDuration
import com.violinassistant.omr.musicxml.MusicXmlSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OmrXmlCompatibilityTest {
    @Test
    fun `omr serializer output parses cleanly via app MusicXmlParser`() {
        val draft = EditableScore(
            title = "اسکن ویولن",
            tempoBpm = 72,
            beatsPerMeasure = 4,
            beatType = 4,
            fifths = 1,
            notes = listOf(
                EditableNote("1", "G", 0, 4, NoteDuration.QUARTER),
                EditableNote("2", "A", 0, 4, NoteDuration.EIGHTH),
                EditableNote("3", "B", 0, 4, NoteDuration.EIGHTH),
                EditableNote("4", "F", 1, 5, NoteDuration.HALF)
            )
        )
        val xml = MusicXmlSerializer.toXml(draft)
        val parsed = MusicXmlParser.parse(xml)

        assertEquals("اسکن ویولن", parsed.metadata.title)
        assertEquals(72f, parsed.tempo, 0.01f)
        assertEquals(1, parsed.keySignature.fifths)
        assertEquals(4, parsed.notes.size)
        assertEquals(67, parsed.notes[0].midi) // G4
        assertEquals(78, parsed.notes[3].midi) // F#5
        assertTrue(parsed.notes[1].expectedDurationSec < parsed.notes[0].expectedDurationSec)
    }
}
