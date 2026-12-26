package com.tripplanner.data

import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.absolutePath
import io.github.vinceglb.filekit.compressImage
import io.github.vinceglb.filekit.createDirectories
import io.github.vinceglb.filekit.delete
import io.github.vinceglb.filekit.div
import io.github.vinceglb.filekit.exists
import io.github.vinceglb.filekit.filesDir
import io.github.vinceglb.filekit.readBytes
import io.github.vinceglb.filekit.write

/**
 * Фотография заметки проходит два состояния. Сразу после выбора она лежит файлом на
 * устройстве, а в заметке стоит ссылка вида `local:<имя>` — так заметку с фото можно
 * создать без сети. При синхронизации файл уходит на сервер, а когда сервер принял и саму
 * заметку, ссылка заменяется на серверную (`/media/...`), понятную другим устройствам.
 */
const val LOCAL_PHOTO_PREFIX = "local:"

fun isLocalPhoto(ref: String): Boolean = ref.startsWith(LOCAL_PHOTO_PREFIX)

/** Сколько фотографий можно прикрепить к одной заметке. */
const val MAX_NOTE_PHOTOS = 20

private const val PHOTO_MAX_SIDE_PX = 2048
private const val PHOTO_JPEG_QUALITY = 85

/** Хранилище фотографий, ещё не принятых сервером вместе с заметкой. */
interface PhotoStore {
    /** Сохраняет снимок и возвращает локальную ссылку на него. */
    suspend fun save(bytes: ByteArray): String

    /** Содержимое снимка либо null, если файла уже нет. */
    suspend fun read(ref: String): ByteArray?

    suspend fun delete(ref: String)

    /** Стирает все снимки — при выходе из аккаунта. */
    suspend fun clear()

    /** Адрес, по которому снимок может показать загрузчик картинок. */
    fun displayUrl(ref: String): String
}

/** Снимки лежат файлами в закрытом каталоге приложения. */
class FilePhotoStore : PhotoStore {
    // Имя файла хранится без пути: полный путь к каталогу приложения на iOS меняется
    // между установками, а имя — нет.
    private val directory: PlatformFile get() = FileKit.filesDir / "photos"

    override suspend fun save(bytes: ByteArray): String {
        directory.createDirectories()
        val name = newId() + ".jpg"
        (directory / name).write(bytes)
        return LOCAL_PHOTO_PREFIX + name
    }

    override suspend fun read(ref: String): ByteArray? = file(ref).takeIf { it.exists() }?.readBytes()

    override suspend fun delete(ref: String) {
        file(ref).delete(mustExist = false)
    }

    override suspend fun clear() {
        directory.delete(mustExist = false, recursively = true)
    }

    override fun displayUrl(ref: String): String = "file://" + file(ref).absolutePath()

    private fun file(ref: String): PlatformFile = directory / ref.removePrefix(LOCAL_PHOTO_PREFIX)
}

/**
 * Готовит выбранный пользователем снимок к хранению: уменьшает до разумного размера и
 * перекодирует в JPEG. Снимок с камеры весит несколько мегабайт — отправлять его целиком
 * по мобильной сети незачем, сервер всё равно уменьшит до тех же размеров.
 */
suspend fun compressPhoto(file: PlatformFile): ByteArray = FileKit.compressImage(
    file = file,
    quality = PHOTO_JPEG_QUALITY,
    maxWidth = PHOTO_MAX_SIDE_PX,
    maxHeight = PHOTO_MAX_SIDE_PX,
)
