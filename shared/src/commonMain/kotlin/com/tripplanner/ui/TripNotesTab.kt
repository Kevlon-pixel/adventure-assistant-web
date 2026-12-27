package com.tripplanner.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.onClick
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
import com.tripplanner.ui.kit.DialogAction
import com.tripplanner.ui.kit.IconButtonKind
import com.tripplanner.ui.kit.PinnedBar
import com.tripplanner.ui.kit.RouteDialog
import com.tripplanner.ui.kit.RouteField
import com.tripplanner.ui.kit.RouteIconButton
import com.tripplanner.ui.kit.RouteIcons
import com.tripplanner.ui.kit.RouteRow
import com.tripplanner.ui.kit.RouteSheet
import com.tripplanner.ui.kit.RouteText
import com.tripplanner.ui.kit.ScreenPadding
import com.tripplanner.ui.kit.bottomLine
import org.jetbrains.compose.resources.stringResource

/** Заметки ко всей поездке: список, новая заметка внизу, правка в окне. */
@Composable
internal fun NotesTab(state: TripState, model: TripViewModel) {
    // Какой снимок открыт во весь экран — дело только экрана, модели это не нужно.
    var viewing by remember { mutableStateOf<String?>(null) }
    var menuFor by rememberSaveable { mutableStateOf<String?>(null) }
    val notes = state.notes
    val edit = state.noteEdit

    Column(Modifier.fillMaxSize().imePadding()) {
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(bottom = 16.dp),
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
                        Column { repeat(2) { NoteSkeleton() } }
                    }
                }
            }
            items(notes.orEmpty(), key = { it.id }) { note ->
                NoteRow(note = note, onMenu = { menuFor = note.id }, onPhoto = { viewing = it })
            }
        }

        // Новая заметка закреплена внизу: прикреплённые снимки, текст, кнопки фото и отправка.
        PinnedBar {
            if (state.draftPhotos.isNotEmpty() || (state.importingPhotos && edit == null)) {
                PhotoStrip(
                    photos = state.draftPhotos,
                    size = REMOVABLE_PHOTO_SIZE,
                    onClick = { viewing = it },
                    onRemove = model::removeDraftPhoto,
                    loading = state.importingPhotos,
                )
            }
            RouteField(
                value = state.draftText,
                onValueChange = model::setDraftText,
                label = stringResource(Res.string.notes_new),
                hint = noteHint(state.draftText),
                singleLine = false,
                maxLines = 4,
                trailing = {
                    Row {
                        PhotoButtons(enabled = state.canAddDraftPhoto) { files, fromCamera ->
                            model.importPhotos(files, temporary = fromCamera, target = PhotoTarget.Draft)
                        }
                        // Заметка может состоять из одних фотографий.
                        RouteIconButton(
                            RouteIcons.Plus,
                            stringResource(Res.string.notes_add),
                            model::sendDraft,
                            kind = IconButtonKind.Main,
                            enabled = state.canSendDraft,
                        )
                    }
                },
            )
        }
    }

    notes?.find { it.id == menuFor }?.let { note ->
        RouteSheet(stringResource(Res.string.notes_dialog_title), onDismiss = { menuFor = null }) {
            RouteRow(stringResource(Res.string.notes_edit), icon = RouteIcons.Edit, onClick = {
                menuFor = null
                model.startNoteEdit(note)
            })
            RouteRow(
                stringResource(Res.string.notes_delete),
                icon = RouteIcons.Delete,
                danger = true,
                divider = false,
                onClick = {
                    menuFor = null
                    model.deleteNote(note.id)
                },
            )
        }
    }
    if (edit != null) {
        NoteEditDialog(edit, importing = state.importingPhotos, model = model, onViewPhoto = { viewing = it })
    }
    viewing?.let { photo -> PhotoViewer(photo, onDismiss = { viewing = null }) }
}

/** Заметка: текст, снимки и когда написана. Правка и удаление — в меню. */
@Composable
private fun NoteRow(note: TripNote, onMenu: () -> Unit, onPhoto: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().bottomLine(ScreenPadding).padding(start = ScreenPadding, end = 4.dp)) {
        Column(Modifier.weight(1f).padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            // У заметки из одних фотографий текста нет — место под него не занимается.
            if (note.text.isNotBlank()) Text(note.text, style = RouteText.t4)
            if (note.photos.isNotEmpty()) PhotoStrip(photos = note.photos, size = 96.dp, onClick = onPhoto)
            formatMoment(note.createdAt)?.let { Hint(it) }
        }
        RouteIconButton(RouteIcons.More, stringResource(Res.string.note_actions), onMenu)
    }
}

@Composable
private fun NoteEditDialog(edit: NoteEdit, importing: Boolean, model: TripViewModel, onViewPhoto: (String) -> Unit) {
    RouteDialog(
        title = stringResource(Res.string.notes_dialog_title),
        onDismiss = model::cancelNoteEdit,
        confirm = DialogAction(
            stringResource(Res.string.action_save),
            enabled = !importing && edit.canSave,
            onClick = model::saveNoteEdit,
        ),
        dismiss = DialogAction(stringResource(Res.string.action_cancel), onClick = model::cancelNoteEdit),
    ) {
        val hint = noteHint(edit.text)
        RouteField(
            value = edit.text,
            onValueChange = model::setNoteText,
            label = stringResource(Res.string.notes_text),
            error = hint.takeIf { edit.text.symbolCount() > MAX_NOTE_TEXT_LENGTH },
            hint = hint,
            singleLine = false,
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
}

@Composable
private fun noteHint(text: String): String? = inputLimit(text, MAX_NOTE_TEXT_LENGTH)
