package com.tripplanner.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.tripplanner.data.MAX_NOTE_PHOTOS
import com.tripplanner.data.MAX_NOTE_TEXT_LENGTH
import com.tripplanner.data.symbolCount
import com.tripplanner.model.TripNote
import com.tripplanner.res.Res
import com.tripplanner.res.action_cancel
import com.tripplanner.res.action_save
import com.tripplanner.res.note_actions
import com.tripplanner.res.notes_add
import com.tripplanner.res.notes_delete
import com.tripplanner.res.notes_dialog_title
import com.tripplanner.res.notes_edit
import com.tripplanner.res.notes_empty
import com.tripplanner.res.notes_empty_hint
import com.tripplanner.res.notes_new
import com.tripplanner.res.notes_read_failed
import com.tripplanner.res.notes_text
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
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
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

        // Новая заметка — закреплённая внизу плашка: прикреплённые снимки, текст,
        // кнопки фото и отправка.
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shadowElevation = 8.dp) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(top = 4.dp, bottom = 8.dp)) {
                if (state.draftPhotos.isNotEmpty() || (state.importingPhotos && edit == null)) {
                    PhotoStrip(
                        photos = state.draftPhotos,
                        size = REMOVABLE_PHOTO_SIZE,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
                        onClick = { viewing = it },
                        onRemove = model::removeDraftPhoto,
                        loading = state.importingPhotos,
                    )
                }
                TextField(
                    value = state.draftText,
                    onValueChange = model::setDraftText,
                    label = { Text(stringResource(Res.string.notes_new)) },
                    supportingText = limitHint(state.draftText, MAX_NOTE_TEXT_LENGTH),
                    maxLines = 4,
                    // Поле без рамки и подчёркивания: его границы задаёт сама плашка.
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PhotoButtons(enabled = state.canAddDraftPhoto) { files, fromCamera ->
                        model.importPhotos(files, temporary = fromCamera, target = PhotoTarget.Draft)
                    }
                    Spacer(Modifier.weight(1f))
                    // Заметка может состоять из одних фотографий.
                    Button(onClick = model::sendDraft, enabled = state.canSendDraft) {
                        Text(stringResource(Res.string.notes_add))
                    }
                }
            }
        }
    }

    if (edit != null) {
        NoteEditDialog(edit, importing = state.importingPhotos, model = model, onViewPhoto = { viewing = it })
    }
    viewing?.let { photo -> PhotoViewer(photo, onDismiss = { viewing = null }) }
}

/** Заметка: когда написана, текст и снимки. Правка и удаление — в меню. */
@Composable
private fun NoteCard(note: TripNote, onEdit: () -> Unit, onDelete: () -> Unit, onPhoto: (String) -> Unit) {
    var menuOpen by remember { mutableStateOf(false) }
    ContentCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(bottom = 16.dp)) {
            Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    formatMoment(note.createdAt).orEmpty(),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(
                            Icons.Default.MoreVert,
                            contentDescription = stringResource(Res.string.note_actions),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(Res.string.notes_edit)) },
                            leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                            onClick = {
                                menuOpen = false
                                onEdit()
                            },
                        )
                        val danger = MaterialTheme.colorScheme.error
                        DropdownMenuItem(
                            text = { Text(stringResource(Res.string.notes_delete), color = danger) },
                            leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, tint = danger) },
                            onClick = {
                                menuOpen = false
                                onDelete()
                            },
                        )
                    }
                }
            }
            // У заметки из одних фотографий текста нет — место под него не занимается.
            if (note.text.isNotBlank()) {
                Text(
                    note.text,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            if (note.photos.isNotEmpty()) {
                PhotoStrip(
                    photos = note.photos,
                    size = 96.dp,
                    modifier = Modifier.padding(
                        start = 16.dp, end = 16.dp, top = if (note.text.isNotBlank()) 12.dp else 0.dp,
                    ),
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
            // На повёрнутом экране не помещается и короткая заметка: прокручивается всё окно.
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    value = edit.text,
                    onValueChange = model::setNoteText,
                    label = { Text(stringResource(Res.string.notes_text)) },
                    supportingText = limitHint(edit.text, MAX_NOTE_TEXT_LENGTH),
                    isError = edit.text.symbolCount() > MAX_NOTE_TEXT_LENGTH,
                    minLines = 3,
                    // Длинный текст прокручивается внутри поля, чтобы снимки и кнопки были рядом.
                    maxLines = 8,
                )
                if (edit.photos.isNotEmpty() || importing) {
                    PhotoStrip(
                        photos = edit.photos,
                        size = REMOVABLE_PHOTO_SIZE,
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
