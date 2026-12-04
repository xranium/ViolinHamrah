package com.violinassistant.omr.musicxml

import com.violinassistant.omr.model.EditableNote
import com.violinassistant.omr.model.EditableScore
import com.violinassistant.omr.model.NoteDuration

object MusicXmlSerializer {
    private const val DIVISIONS = 4

    fun toXml(score: EditableScore): String {
        val safeTitle = escapeXml(score.title.ifBlank { "قطعه اسکن‌شده" })
        val tempo = score.tempoBpm.coerceIn(30, 240)
        val capacity = score.measureCapacityDivisions()
        val measures = groupIntoMeasures(score.notes.ifEmpty { EditableScore.defaultStarterNotes() }, capacity)

        return buildString {
            appendLine("<?xml version=\"1.0\" encoding=\"UTF-8\"?>")
            appendLine("<score-partwise version=\"3.1\">")
            appendLine("  <work><work-title>$safeTitle</work-title></work>")
            appendLine("  <identification><creator type=\"composer\">اسکن دوربین</creator></identification>")
            appendLine("  <part-list><score-part id=\"P1\"><part-name>Violin</part-name></score-part></part-list>")
            appendLine("  <part id=\"P1\">")
            measures.forEachIndexed { idx, measureNotes ->
                val mNum = idx + 1
                appendLine("    <measure number=\"$mNum\">")
                if (mNum == 1) {
                    appendLine("      <attributes>")
                    appendLine("        <divisions>$DIVISIONS</divisions>")
                    appendLine("        <key><fifths>${score.fifths}</fifths></key>")
                    appendLine("        <time><beats>${score.beatsPerMeasure}</beats><beat-type>${score.beatType}</beat-type></time>")
                    appendLine("        <clef><sign>G</sign><line>2</line></clef>")
                    appendLine("      </attributes>")
                    appendLine("      <direction placement=\"above\">")
                    appendLine("        <direction-type><metronome><beat-unit>quarter</beat-unit><per-minute>$tempo</per-minute></metronome></direction-type>")
                    appendLine("        <sound tempo=\"$tempo\"/>")
                    appendLine("      </direction>")
                }
                measureNotes.forEach { appendNoteXml(this, it) }
                appendLine("    </measure>")
            }
            appendLine("  </part>")
            append("</score-partwise>")
        }
    }

    private fun groupIntoMeasures(notes: List<EditableNote>, capacity: Int): List<List<EditableNote>> {
        val result = mutableListOf<List<EditableNote>>()
        var current = mutableListOf<EditableNote>()
        var used = 0
        for (note in notes) {
            val dur = note.duration.divisionsVal
            if (current.isNotEmpty() && used + dur > capacity) {
                result.add(current)
                current = mutableListOf()
                used = 0
            }
            current.add(note)
            used += dur
            if (used >= capacity) {
                result.add(current)
                current = mutableListOf()
                used = 0
            }
        }
        if (current.isNotEmpty()) result.add(current)
        return result
    }

    private fun appendNoteXml(sb: StringBuilder, note: EditableNote) {
        sb.appendLine("      <note>")
        if (note.isRest) {
            sb.appendLine("        <rest/>")
        } else {
            sb.appendLine("        <pitch>")
            sb.appendLine("          <step>${note.step.uppercase()}</step>")
            if (note.alter != 0) sb.appendLine("          <alter>${note.alter}</alter>")
            sb.appendLine("          <octave>${note.octave}</octave>")
            sb.appendLine("        </pitch>")
        }
        sb.appendLine("        <duration>${note.duration.divisionsVal}</duration>")
        sb.appendLine("        <voice>1</voice>")
        sb.appendLine("        <type>${note.duration.xmlType}</type>")
        if (note.duration.isDotted) sb.appendLine("        <dot/>")
        if (!note.isRest && note.alter != 0) {
            val acc = if (note.alter > 0) "sharp" else "flat"
            sb.appendLine("        <accidental>$acc</accidental>")
        }
        sb.appendLine("      </note>")
    }

    private fun escapeXml(s: String): String = s
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&apos;")
}
