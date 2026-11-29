package com.tripplanner.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.tripplanner.data.MAX_NOTE_PHOTOS
import com.tripplanner.model.TripNote
import com.tripplanner.res.Res
import com.tripplanner.res.action_cancel
import com.tripplanner.res.action_save
import com.tripplanner.res.notes_add
import com.tripplanner.res.notes_delete
import com.tripplanner.res.notes_dialog_title
import com.tripplanner.res.notes_edit
import com.tripplanner.res.notes_empty
import com.tripplanner.res.notes_empty_hint
import com.tripplanner.res.notes_new
import com.tripplanner.res.notes_read_failed
import com.tripplanner.res.plan_tab_reopen
import org.jetbrains.compose.resources.stringResource

/** Заметки ко всей поездке: список, новая заметка внизу, правка в окне. */
@Composable
internal fun NotesTab(state: TripState, model: TripViewModel) {
    // Какой снимок открыт во весь экран — дело только экрана, модели это не нужно.
    var viewing by remember { mutableStateOf<String?>(null) }
    val notes = state.notes
    val edit = state.noteEdit

    Column(Modifier.fillMaxSize().imePadding()) {
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (notes.isNullOrEmpty()) {
                // Заметки ещё читаются из базы либо их пока нет.
                item(key = "empty") {
                    SkeletonOrProblem(
                        problem = if (notes == null) {
                            Problem(
                                stringResource(Res.string.notes_read_failed),
                                stringResource(Res.string.plan_tab_reopen),
                            )
                        } else {
                            Problem(stringResource(Res.string.notes_empty), stringResource(Res.string.notes_empty_hint))
                        },
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            repeat(2) { NoteSkeleton() }
                        }
                    }
                }
            }
            items(notes.orEmpty(), key = { it.id }) { note ->
                NoteCard(
                    note = note,
                    onEdit = { model.startNoteEdit(note) },
                    onDelete = { model.deleteNote(note.id) },
                    onPhoto = { viewing = it },
                )
            }
        }

        // Новая заметка: прикреплённые снимки, затем кнопки фото, текст и отправка.
        if (state.draftPhotos.isNotEmpty() || (state.importingPhotos && edit == null)) {
            PhotoStrip(
                photos = state.draftPhotos,
                size = 64.dp,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
                onClick = { viewing = it },
                onRemove = model::removeDraftPhoto,
                loading = state.importingPhotos,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, top = 8.dp, bottom = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PhotoButtons(enabled = state.canAddDraftPhoto) { files, fromCamera ->
                model.importPhotos(files, temporary = fromCamera, target = PhotoTarget.Draft)
            }
            OutlinedTextField(
                value = state.draftText,
                onValueChange = model::setDraftText,
                placeholder = { Text(stringResource(Res.string.notes_new)) },
                maxLines = 4,
                modifier = Modifier.weight(1f),
            )
            // Заметка может состоять из одних фотографий.
            IconButton(onClick = model::sendDraft, enabled = state.canSendDraft) {
                Icon(Icons.Default.Add, contentDescription = stringResource(Res.string.notes_add))
            }
        }
    }

    if (edit != null) {
        NoteEditDialog(edit, importing = state.importingPhotos, model = model, onViewPhoto = { viewing = it })
    }
    viewing?.let { photo -> PhotoViewer(photo, onDismiss = { viewing = null }) }
}

@Composable
private fun NoteCard(note: TripNote, onEdit: () -> Unit, onDelete: () -> Unit, onPhoto: (String) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(bottom = if (note.photos.isNotEmpty()) 12.dp else 0.dp)) {
            Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.Top) {
                // У заметки из одних фотографий текста нет — место под него не занимается.
                if (note.text.isNotBlank()) {
                    Text(note.text, modifier = Modifier.weight(1f).padding(vertical = 8.dp))
                } else {
                    Spacer(Modifier.weight(1f))
                }
                IconButton(onClick = onEdit) {
                    Icon(Icons.Default.Edit, contentDescription = stringResource(Res.string.notes_edit))
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Default.Delete, contentDescription = stringResource(Res.string.notes_delete))
                }
            }
            if (note.photos.isNotEmpty()) {
                PhotoStrip(
                    photos = note.photos,
                    size = 96.dp,
                    modifier = Modifier.padding(horizontal = 16.dp),
                    onClick = onPhoto,
                )
            }
        }
    }
}

@Composable
private fun NoteEditDialog(edit: NoteEdit, importing: Boolean, model: TripViewModel, onViewPhoto: (String) -> Unit) {
    AlertDialog(
        onDismissRequest = model::cancelNoteEdit,
        title = { Text(stringResource(Res.string.notes_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(value = edit.text, onValueChange = model::setNoteText, minLines = 3)
                if (edit.photos.isNotEmpty() || importing) {
                    PhotoStrip(
                        photos = edit.photos,
                        size = 64.dp,
                        onClick = onViewPhoto,
                        onRemove = model::removeNotePhoto,
                        loading = importing,
                    )
                }
                Row {
                    PhotoButtons(enabled = !importing && edit.photos.size < MAX_NOTE_PHOTOS) { files, fromCamera ->
                        model.importPhotos(files, temporary = fromCamera, target = PhotoTarget.Edit)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = model::saveNoteEdit, enabled = !importing && edit.canSave) {
                Text(stringResource(Res.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = model::cancelNoteEdit) { Text(stringResource(Res.string.action_cancel)) }
        },
    )
}
