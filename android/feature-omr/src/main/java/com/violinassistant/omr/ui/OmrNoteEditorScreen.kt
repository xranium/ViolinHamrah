package com.violinassistant.omr.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.violinassistant.omr.model.EditableNote
import com.violinassistant.omr.model.EditableScore
import com.violinassistant.omr.model.NoteDuration
import com.violinassistant.omr.musicxml.MusicXmlSerializer

@Composable
fun OmrNoteEditorScreen(
    initialScore: EditableScore,
    onSave: (EditableScore, String) -> Unit,
    onCancel: () -> Unit
) {
    var score by remember(initialScore) { mutableStateOf(initialScore) }
    val undoStack = remember { mutableStateListOf<EditableScore>() }
    var selectedIdx by remember { mutableStateOf(0) }
    val ribbonState = rememberLazyListState()

    val safeIndex = selectedIdx.coerceIn(0, (score.notes.size - 1).coerceAtLeast(0))
    val selectedNote = score.notes.getOrNull(safeIndex)
    val xmlPreview = remember(score) { MusicXmlSerializer.toXml(score) }

    fun applyEdit(newScore: EditableScore, nextSelection: Int = safeIndex) {
        undoStack.add(score)
        if (undoStack.size > 25) undoStack.removeAt(0)
        score = newScore
        selectedIdx = nextSelection.coerceIn(0, (newScore.notes.size - 1).coerceAtLeast(0))
    }

    LaunchedEffect(safeIndex) {
        if (score.notes.isNotEmpty()) ribbonState.animateScrollToItem(safeIndex)
    }

    Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        // Header: Back, Editable Title, Undo, Save
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            IconButton(onClick = onCancel) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "بازگشت") }
            OutlinedTextField(
                value = score.title,
                onValueChange = { score = score.copy(title = it) },
                singleLine = true,
                label = { Text("نام قطعه") },
                modifier = Modifier.weight(1f)
            )
            IconButton(
                onClick = {
                    val prev = undoStack.removeLastOrNull() ?: return@IconButton
                    score = prev
                    selectedIdx = safeIndex.coerceIn(0, (prev.notes.size - 1).coerceAtLeast(0))
                },
                enabled = undoStack.isNotEmpty()
            ) {
                Icon(Icons.AutoMirrored.Rounded.Undo, "بازگردانی")
            }
            Button(
                onClick = { onSave(score, xmlPreview) },
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Icon(Icons.Rounded.Check, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("ذخیره")
            }
        }

        // Live Sheet Music Preview
        OmrScoreWebView(
            xmlContent = xmlPreview,
            selectedNoteIndex = safeIndex,
            modifier = Modifier.fillMaxWidth().weight(0.46f)
        )

        // Compact Controls Panel
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(0.54f)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ScoreSignatureRow(score = score, onUpdate = { applyEdit(it) })

            // Scrollable Note Strip
            LazyRow(
                state = ribbonState,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                itemsIndexed(score.notes, key = { i, n -> "${n.id}-$i" }) { idx, note ->
                    FilterChip(
                        selected = idx == safeIndex,
                        onClick = { selectedIdx = idx },
                        label = {
                            Text("${idx + 1}: ${note.displayName()} ${note.duration.glyph}", fontWeight = if (idx == safeIndex) FontWeight.Bold else FontWeight.Normal)
                        }
                    )
                }
            }

            if (selectedNote != null) {
                SelectedNoteControls(
                    note = selectedNote,
                    canDelete = score.notes.size > 1,
                    onUpdateNote = { updated ->
                        val list = score.notes.toMutableList()
                        list[safeIndex] = updated
                        applyEdit(score.copy(notes = list))
                    },
                    onInsertAfter = {
                        val copy = EditableNote("ed-${System.currentTimeMillis()}", selectedNote.step, selectedNote.alter, selectedNote.octave, selectedNote.duration, false)
                        val list = score.notes.toMutableList().apply { add(safeIndex + 1, copy) }
                        applyEdit(score.copy(notes = list), safeIndex + 1)
                    },
                    onDelete = {
                        if (score.notes.size > 1) {
                            val list = score.notes.toMutableList().apply { removeAt(safeIndex) }
                            applyEdit(score.copy(notes = list), (safeIndex - 1).coerceAtLeast(0))
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun ScoreSignatureRow(score: EditableScore, onUpdate: (EditableScore) -> Unit) {
    val times = listOf(4 to 4, 3 to 4, 2 to 4)
    val keys = listOf(0 to "C", 1 to "G", 2 to "D", 3 to "A", -1 to "F")
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AssistChip(
            onClick = { onUpdate(score.copy(tempoBpm = (score.tempoBpm - 5).coerceAtLeast(40))) },
            label = { Text("تمپو -") }
        )
        Text("♩ ${score.tempoBpm}", fontWeight = FontWeight.Bold)
        AssistChip(
            onClick = { onUpdate(score.copy(tempoBpm = (score.tempoBpm + 5).coerceAtMost(200))) },
            label = { Text("تمپو +") }
        )
        AssistChip(
            onClick = {
                val curIdx = times.indexOfFirst { it.first == score.beatsPerMeasure && it.second == score.beatType }
                val next = times[(curIdx + 1) % times.size]
                onUpdate(score.copy(beatsPerMeasure = next.first, beatType = next.second))
            },
            label = { Text("میزان ${score.beatsPerMeasure}/${score.beatType}") }
        )
        AssistChip(
            onClick = {
                val curIdx = keys.indexOfFirst { it.first == score.fifths }
                val next = keys[(curIdx + 1) % keys.size]
                onUpdate(score.copy(fifths = next.first))
            },
            label = { Text("گام ${keys.firstOrNull { it.first == score.fifths }?.second ?: "C"}") }
        )
    }
}

@Composable
private fun SelectedNoteControls(
    note: EditableNote,
    canDelete: Boolean,
    onUpdateNote: (EditableNote) -> Unit,
    onInsertAfter: () -> Unit,
    onDelete: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Pitch Shift + Rest Toggle
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { onUpdateNote(note.shiftSemitone(1)) },
                modifier = Modifier.weight(1f).height(48.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Rounded.KeyboardArrowUp, null)
                Text("زیرتر")
            }
            Button(
                onClick = { onUpdateNote(note.shiftSemitone(-1)) },
                modifier = Modifier.weight(1f).height(48.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Rounded.KeyboardArrowDown, null)
                Text("بم‌تر")
            }
            OutlinedButton(
                onClick = { onUpdateNote(note.copy(isRest = !note.isRest)) },
                modifier = Modifier.weight(1f).height(48.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(if (note.isRest) "تبدیل به نت" else "سکوت")
            }
        }

        // Duration Pills
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            NoteDuration.entries.forEach { dur ->
                FilterChip(
                    selected = note.duration == dur,
                    onClick = { onUpdateNote(note.copy(duration = dur)) },
                    label = { Text("${dur.glyph} ${dur.labelFa}") }
                )
            }
        }

        // Insert / Delete Row
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(
                onClick = onInsertAfter,
                modifier = Modifier.weight(1f).height(46.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Rounded.Add, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("افزودن نت بعدی")
            }
            OutlinedButton(
                onClick = onDelete,
                enabled = canDelete,
                modifier = Modifier.weight(0.8f).height(46.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Rounded.DeleteOutline, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("حذف")
            }
        }
    }
}
