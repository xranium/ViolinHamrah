package com.violinassistant.omr.model

/** Supported note values at fixed MusicXML divisions = 4 per quarter note. */
enum class NoteDuration(
    val labelFa: String,
    val divisionsVal: Int,
    val xmlType: String,
    val isDotted: Boolean,
    val glyph: String
) {
    WHOLE("گرد", 16, "whole", false, "𝅝"),
    DOTTED_HALF("سفید نقطه‌دار", 12, "half", true, "𝅗𝅥."),
    HALF("سفید", 8, "half", false, "𝅗𝅥"),
    DOTTED_QUARTER("سیاه نقطه‌دار", 6, "quarter", true, "♩."),
    QUARTER("سیاه", 4, "quarter", false, "♩"),
    EIGHTH("چنگ", 2, "eighth", false, "♪"),
    SIXTEENTH("دولاچنگ", 1, "16th", false, "♬");

    companion object {
        fun fromDivisions(divisionsVal: Int, isDotted: Boolean): NoteDuration = when {
            divisionsVal >= 16 -> WHOLE
            divisionsVal >= 12 || (divisionsVal >= 8 && isDotted) -> DOTTED_HALF
            divisionsVal >= 8 -> HALF
            divisionsVal >= 6 || (divisionsVal >= 4 && isDotted) -> DOTTED_QUARTER
            divisionsVal >= 4 -> QUARTER
            divisionsVal >= 2 -> EIGHTH
            else -> SIXTEENTH
        }
    }
}

data class EditableNote(
    val id: String,
    val step: String = "A",
    val alter: Int = 0,
    val octave: Int = 4,
    val duration: NoteDuration = NoteDuration.QUARTER,
    val isRest: Boolean = false
) {
    fun displayName(): String = if (isRest) "سکوت" else buildString {
        append(step)
        when {
            alter > 0 -> append("#")
            alter < 0 -> append("b")
        }
        append(octave)
    }

    fun toMidi(): Int {
        if (isRest) return 0
        val base = when (step.uppercase()) {
            "C" -> 0; "D" -> 2; "E" -> 4; "F" -> 5; "G" -> 7; "A" -> 9; else -> 11
        }
        return (octave + 1) * 12 + base + alter
    }

    fun shiftSemitone(delta: Int): EditableNote {
        if (isRest) return copy(isRest = false, step = "A", alter = 0, octave = 4)
        val clamped = (toMidi() + delta).coerceIn(55, 100) // G3..E7 violin range
        return fromMidi(id, clamped, duration)
    }

    companion object {
        private val CHROMATIC = arrayOf(
            "C" to 0, "C" to 1, "D" to 0, "D" to 1, "E" to 0, "F" to 0,
            "F" to 1, "G" to 0, "G" to 1, "A" to 0, "A" to 1, "B" to 0
        )

        fun fromMidi(id: String, midi: Int, duration: NoteDuration = NoteDuration.QUARTER): EditableNote {
            val clamped = midi.coerceIn(55, 100)
            val idx = clamped % 12
            val oct = (clamped / 12) - 1
            val (s, a) = CHROMATIC[idx]
            return EditableNote(id = id, step = s, alter = a, octave = oct, duration = duration, isRest = false)
        }
    }
}

data class EditableScore(
    val title: String = "قطعه اسکن‌شده",
    val tempoBpm: Int = 80,
    val beatsPerMeasure: Int = 4,
    val beatType: Int = 4,
    val fifths: Int = 0,
    val notes: List<EditableNote> = defaultStarterNotes()
) {
    fun measureCapacityDivisions(): Int =
        ((beatsPerMeasure * 16) / beatType.coerceAtLeast(1)).coerceAtLeast(4)

    companion object {
        fun defaultStarterNotes(): List<EditableNote> = listOf(
            EditableNote("n1", "A", 0, 4, NoteDuration.QUARTER),
            EditableNote("n2", "B", 0, 4, NoteDuration.QUARTER),
            EditableNote("n3", "C", 1, 5, NoteDuration.QUARTER),
            EditableNote("n4", "D", 0, 5, NoteDuration.QUARTER)
        )
    }
}
