package com.violinassistant.omr.musicxml

import com.violinassistant.omr.model.EditableNote
import com.violinassistant.omr.model.EditableScore
import com.violinassistant.omr.model.NoteDuration
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.roundToInt

object MusicXmlDraftParser {
    fun fromXml(xmlString: String, fallbackTitle: String = "قطعه"): EditableScore {
        val clean = xmlString.trim().removePrefix("\uFEFF")
            .replace(Regex("<!DOCTYPE[^>]*>", RegexOption.IGNORE_CASE), "")
        val doc = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            isValidating = false
        }.newDocumentBuilder().parse(InputSource(StringReader(clean)))
        doc.documentElement.normalize()

        val title = doc.getElementsByTagName("work-title").item(0)?.textContent?.trim()
            ?.takeIf { it.isNotEmpty() } ?: fallbackTitle
        val tempo = doc.getElementsByTagName("sound").item(0)
            ?.let { (it as? Element)?.getAttribute("tempo")?.toFloatOrNull()?.roundToInt() }
            ?: doc.getElementsByTagName("per-minute").item(0)?.textContent?.trim()?.toFloatOrNull()?.roundToInt()
            ?: 80

        var divisions = 4
        var beats = 4
        var beatType = 4
        var fifths = 0
        val notes = mutableListOf<EditableNote>()
        var idx = 0

        val measures = doc.getElementsByTagName("measure")
        for (m in 0 until measures.length) {
            val me = measures.item(m) as Element
            me.getElementsByTagName("divisions").item(0)?.textContent?.trim()?.toIntOrNull()
                ?.takeIf { it > 0 }?.let { divisions = it }
            me.getElementsByTagName("beats").item(0)?.textContent?.trim()?.toIntOrNull()?.let { beats = it }
            me.getElementsByTagName("beat-type").item(0)?.textContent?.trim()?.toIntOrNull()?.let { beatType = it }
            me.getElementsByTagName("fifths").item(0)?.textContent?.trim()?.toIntOrNull()?.let { fifths = it }

            val children = me.childNodes
            for (c in 0 until children.length) {
                val node = children.item(c)
                if (node.nodeType != Node.ELEMENT_NODE || node.nodeName != "note") continue
                val ne = node as Element
                if (ne.getElementsByTagName("chord").length > 0) continue
                val isRest = ne.getElementsByTagName("rest").length > 0
                val rawDur = ne.getElementsByTagName("duration").item(0)?.textContent?.trim()?.toIntOrNull() ?: divisions
                val normDiv = ((rawDur.toFloat() / divisions.toFloat()) * 4f).roundToInt().coerceAtLeast(1)
                val dotted = ne.getElementsByTagName("dot").length > 0
                val dur = NoteDuration.fromDivisions(normDiv, dotted)
                val step = ne.getElementsByTagName("step").item(0)?.textContent?.trim()?.uppercase() ?: "A"
                val alter = ne.getElementsByTagName("alter").item(0)?.textContent?.trim()?.toIntOrNull() ?: 0
                val octave = ne.getElementsByTagName("octave").item(0)?.textContent?.trim()?.toIntOrNull() ?: 4
                notes.add(EditableNote("n-${idx++}", step, alter, octave, dur, isRest))
            }
        }
        return EditableScore(
            title = title,
            tempoBpm = tempo.coerceIn(30, 240),
            beatsPerMeasure = beats.coerceIn(1, 12),
            beatType = beatType.coerceIn(2, 16),
            fifths = fifths.coerceIn(-7, 7),
            notes = notes.ifEmpty { EditableScore.defaultStarterNotes() }
        )
    }
}
