package com.tripplanner.data

import com.tripplanner.model.AppJson
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.SetSerializer
import kotlinx.serialization.builtins.serializer

/**
 * Учёт файлов снимков: какие уже загружены на сервер, но ещё не приняты им вместе с заметкой,
 * и какие пора стереть с устройства.
 *
 * До этого в заметке остаётся локальная ссылка, а файл — на устройстве: снимок, на который
 * не ссылается ни одна заметка, сервер примерно через сутки стирает, и тогда его нужно
 * загрузить заново.
 */
internal class PhotoUploads(private val store: LocalStore, private val clock: Clock) {
    @Serializable
    private data class Upload(val url: String, val uploadedAt: String)

    private val serializer = MapSerializer(String.serializer(), Upload.serializer())
    private val trashSerializer = SetSerializer(String.serializer())

    // Окно правки могло открыться до того, как ссылка в заметке сменилась. Помнить замены
    // дольше работы приложения незачем: столько же живёт и само окно.
    private val confirmed = MutableStateFlow<Map<String, String>>(emptyMap())

    /** Серверная ссылка на снимок либо null: его ещё не загружали или загрузили слишком давно. */
    fun url(ref: String): String? = load()[ref]?.takeIf(::isFresh)?.url

    fun remember(ref: String, url: String) {
        val fresh = load().filterValues(::isFresh)
        save(fresh + (ref to Upload(url, clock.now().toString())))
    }

    /** Сервер принял заметку с этими снимками: дальше они живут под серверной ссылкой. */
    fun confirm(refs: Collection<String>) {
        if (refs.isEmpty()) return
        val uploads = load()
        confirmed.update { known -> known + refs.mapNotNull { ref -> uploads[ref]?.let { ref to it.url } } }
        save(uploads - refs.toSet())
    }

    /** Действующая ссылка на снимок: серверная, если локальную в заметке ею уже заменили. */
    fun current(ref: String): String = confirmed.value[ref] ?: ref

    /**
     * Снимки больше не нужны ни одной заметке. Запоминается той же транзакцией, что убирает
     * ссылки из заметок: сам файл сотрётся позже, даже если приложение сейчас закроют.
     */
    fun discard(refs: Collection<String>) {
        if (refs.isNotEmpty()) store.transaction { saveTrash(discarded() + refs) }
    }

    /** Снимки, файлы которых ещё предстоит стереть. */
    fun discarded(): Set<String> =
        store.value(KEY_TRASH)?.let { AppJson.decodeFromString(trashSerializer, it) }.orEmpty()

    /** Файл снимка стёрт. */
    fun erased(ref: String) = store.transaction { saveTrash(discarded() - ref) }

    private fun saveTrash(refs: Set<String>) = store.putValue(KEY_TRASH, AppJson.encodeToString(trashSerializer, refs))

    private fun isFresh(upload: Upload): Boolean =
        clock.now() - Instant.parse(upload.uploadedAt) in Duration.ZERO..REUPLOAD_AFTER

    private fun load(): Map<String, Upload> =
        store.value(KEY_UPLOADS)?.let { AppJson.decodeFromString(serializer, it) }.orEmpty()

    private fun save(uploads: Map<String, Upload>) =
        store.putValue(KEY_UPLOADS, AppJson.encodeToString(serializer, uploads))

    private companion object {
        // Оба значения стираются при выходе запросом wipeSyncState.
        const val KEY_UPLOADS = "photo_uploads"
        const val KEY_TRASH = "photo_trash"

        // С запасом до суток, после которых сервер стирает снимок без заметки.
        val REUPLOAD_AFTER = 12.hours
    }
}
