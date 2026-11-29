package com.tripplanner.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tripplanner.data.AppGraph
import com.tripplanner.data.compressPhoto
import com.tripplanner.data.userMessage
import com.tripplanner.model.Category
import com.tripplanner.model.GeoPoint
import com.tripplanner.model.Place
import com.tripplanner.model.PlaceDraft
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.delete
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** Известность нового места: чуть ниже середины, пока о нём ничего не известно. */
private const val NEW_PLACE_POPULARITY = 0.3f

// Масштаб карты выбора точки: у существующего места видны соседние дома,
// у нового — город целиком, чтобы было откуда начать.
private const val EXISTING_POINT_ZOOM = 16.0
private const val NEW_POINT_ZOOM = 12.0

// Сдвиг меньше этого (около 10 см) — погрешность карты, а не выбор пользователя.
private const val POINT_EPSILON_DEG = 1e-6

private val VISIT_MINUTES = 5..1440

/** Пустая строка формы — отсутствие значения. */
private fun String.orNull(): String? = trim().ifEmpty { null }

/**
 * Собирает то, что уйдёт на сервер. Время на посещение, равное типовому для категории,
 * своим не считается: иначе оно перестало бы следовать за категорией.
 */
fun placeDraft(
    name: String,
    category: Category,
    point: GeoPoint,
    description: String,
    address: String,
    city: String,
    openingHours: String,
    website: String,
    phone: String,
    wikipediaUrl: String,
    visitMinutes: String,
    popularity: Float,
    imageUrl: String?,
    published: Boolean,
): PlaceDraft = PlaceDraft(
    name = name.trim(),
    category = category.slug,
    lat = point.lat,
    lon = point.lon,
    description = description.orNull(),
    address = address.orNull(),
    city = city.orNull(),
    openingHours = openingHours.orNull(),
    website = website.orNull(),
    phone = phone.orNull(),
    wikipediaUrl = wikipediaUrl.orNull(),
    visitDurationMin = visitMinutes.toIntOrNull()?.takeIf { it != category.defaultVisitMin },
    // Два знака достаточно; заодно ползунок не плодит значения вроде 0.30000001.
    popularity = (popularity * 100).roundToInt() / 100.0,
    imageUrl = imageUrl,
    isPublished = published,
)

class PlaceEditViewModel(private val placeId: String?) : ViewModel() {
    private val graph = AppGraph.instance

    var name by mutableStateOf("")
    var description by mutableStateOf("")
    var address by mutableStateOf("")
    var city by mutableStateOf("")
    var openingHours by mutableStateOf("")
    var website by mutableStateOf("")
    var phone by mutableStateOf("")
    var wikipediaUrl by mutableStateOf("")
    var visitMinutes by mutableStateOf("")
    var popularity by mutableFloatStateOf(NEW_PLACE_POPULARITY)
    var published by mutableStateOf(true)
    var category by mutableStateOf<Category?>(null)
    var imageUrl by mutableStateOf<String?>(null)
        private set

    var categories by mutableStateOf<List<Category>>(emptyList())
        private set

    /** Где открыть карту выбора точки; null, пока форма загружается. */
    var mapStart by mutableStateOf<GeoPoint?>(null)
        private set

    /** Выбранная точка. У нового места её нет, пока карту не сдвинули. */
    var point by mutableStateOf<GeoPoint?>(null)
        private set

    val isNew: Boolean get() = placeId == null
    val ready: Boolean get() = mapStart != null
    var loadError by mutableStateOf<String?>(null)
        private set

    /** Номер попытки загрузки: при повторе скелетон и его таймер начинаются заново. */
    var attempt by mutableStateOf(0)
        private set

    /** true, пока выбранная фотография сжимается и загружается на сервер. */
    var uploading by mutableStateOf(false)
        private set
    var saving by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)

    private val visitValid: Boolean get() = visitMinutes.isEmpty() || visitMinutes.toIntOrNull() in VISIT_MINUTES
    val canSave: Boolean
        get() = ready && !saving && !uploading && name.isNotBlank() && category != null && point != null && visitValid

    init {
        load()
    }

    fun load() {
        attempt++
        loadError = null
        viewModelScope.launch {
            try {
                categories = graph.catalog.categories()
                if (placeId == null) {
                    // Новое место: карта открывается над самым насыщенным городом каталога.
                    val city = graph.catalog.cities().firstOrNull()
                    mapStart = city?.let { GeoPoint(it.lat, it.lon) } ?: GeoPoint(0.0, 0.0)
                } else {
                    fill(graph.catalog.managedPlace(placeId))
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                loadError = e.userMessage()
            }
        }
    }

    private fun fill(place: Place) {
        name = place.name
        description = place.description.orEmpty()
        address = place.address.orEmpty()
        city = place.city.orEmpty()
        openingHours = place.openingHours.orEmpty()
        website = place.website.orEmpty()
        phone = place.phone.orEmpty()
        wikipediaUrl = place.wikipediaUrl.orEmpty()
        popularity = place.popularity.toFloat()
        published = place.isPublished
        imageUrl = place.imageUrl
        category = categories.firstOrNull { it.slug == place.category }
        // Сервер отдаёт время на посещение уже с подстановкой типового. Совпало с типовым —
        // считаем, что своего у места нет, и поле оставляем пустым.
        visitMinutes = place.visitDurationMin.takeIf { it != category?.defaultVisitMin }?.toString().orEmpty()
        point = GeoPoint(place.lat, place.lon)
        mapStart = point
    }

    fun onMapMoved(center: GeoPoint) {
        val from = point ?: mapStart ?: return
        if (abs(center.lat - from.lat) < POINT_EPSILON_DEG && abs(center.lon - from.lon) < POINT_EPSILON_DEG) return
        point = center
    }

    /** Сжимает выбранный снимок и загружает на сервер; ссылка попадёт в место при сохранении. */
    fun setPhoto(file: PlatformFile, temporary: Boolean) {
        viewModelScope.launch {
            uploading = true
            try {
                imageUrl = graph.catalog.uploadImage(compressPhoto(file))
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                message = e.userMessage()
            } finally {
                if (temporary) runCatching { file.delete(mustExist = false) }
                uploading = false
            }
        }
    }

    fun removePhoto() {
        imageUrl = null
    }

    fun save(onDone: () -> Unit) {
        val draft = placeDraft(
            name = name,
            category = category ?: return,
            point = point ?: return,
            description = description,
            address = address,
            city = city,
            openingHours = openingHours,
            website = website,
            phone = phone,
            wikipediaUrl = wikipediaUrl,
            visitMinutes = visitMinutes,
            popularity = popularity,
            imageUrl = imageUrl,
            published = published,
        )
        finish(onDone) { graph.catalog.savePlace(placeId, draft) }
    }

    fun delete(onDone: () -> Unit) {
        val id = placeId ?: return
        finish(onDone) { graph.catalog.deletePlace(id) }
    }

    private fun finish(onDone: () -> Unit, action: suspend () -> Unit) {
        viewModelScope.launch {
            saving = true
            try {
                action()
                onDone()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                message = e.userMessage()
            } finally {
                saving = false
            }
        }
    }
}

/** Форма места для модератора. placeId == null — новое место. */
@Composable
fun PlaceEditScreen(
    placeId: String?,
    onBack: () -> Unit,
    model: PlaceEditViewModel = viewModel(key = "place-edit-$placeId") { PlaceEditViewModel(placeId) },
) {
    val snackbar = remember { SnackbarHostState() }
    MessageEffect(model.message, snackbar) { model.message = null }
    var confirmingDelete by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (model.isNew) "Новое место" else "Правка места") },
                navigationIcon = { BackButton(onBack) },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val mapStart = model.mapStart
        if (mapStart == null) {
            val error = model.loadError
            SkeletonOrProblem(
                problem = if (error == null) {
                    slowLoadingProblem("Место загружается слишком долго", model::load)
                } else {
                    Problem("Не удалось открыть место", error, "Повторить" to model::load)
                },
                modifier = Modifier.padding(padding),
                resetKey = model.attempt,
            ) { FormSkeleton(fields = 5) }
            return@Scaffold
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Field("Название", model.name) { model.name = it }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Категория", style = MaterialTheme.typography.titleMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (category in model.categories) {
                        FilterChip(
                            selected = category == model.category,
                            onClick = { model.category = category },
                            label = { Text(category.name) },
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Точка на карте", style = MaterialTheme.typography.titleMedium)
                PointPickerMap(
                    start = mapStart,
                    zoom = if (model.isNew) NEW_POINT_ZOOM else EXISTING_POINT_ZOOM,
                    onMove = model::onMapMoved,
                    modifier = Modifier.fillMaxWidth().height(260.dp).clip(RoundedCornerShape(12.dp)),
                )
                val point = model.point
                Text(
                    if (point == null) {
                        "Двигайте карту, пока метка не встанет на место"
                    } else {
                        formatCoordinates(point)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Field("Описание", model.description, minLines = 3) { model.description = it }
            Field("Город", model.city) { model.city = it }
            Field("Адрес", model.address) { model.address = it }
            Field("Часы работы", model.openingHours) { model.openingHours = it }
            Field("Сайт", model.website, KeyboardType.Uri) { model.website = it }
            Field("Телефон", model.phone, KeyboardType.Phone) { model.phone = it }
            Field("Статья в Википедии", model.wikipediaUrl, KeyboardType.Uri) { model.wikipediaUrl = it }

            OutlinedTextField(
                value = model.visitMinutes,
                onValueChange = { model.visitMinutes = it.filter(Char::isDigit).take(4) },
                label = { Text("Время на посещение, мин") },
                supportingText = {
                    val typical = model.category?.defaultVisitMin
                    Text(if (typical == null) "Пусто — как у категории" else "Пусто — как у категории: $typical мин")
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Column {
                Text("Известность: ${(model.popularity * 100).roundToInt()} %", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Чем выше, тем раньше место в каталоге и тем охотнее оно попадает в подобранный маршрут",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Slider(value = model.popularity, onValueChange = { model.popularity = it })
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Фотография", style = MaterialTheme.typography.titleMedium)
                model.imageUrl?.let { url ->
                    NetworkImage(
                        url = resolveImageUrl(url),
                        contentDescription = null,
                        modifier = Modifier.fillMaxWidth().height(180.dp).clip(RoundedCornerShape(12.dp)),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PhotoButtons(enabled = !model.uploading) { files, fromCamera ->
                        files.firstOrNull()?.let { model.setPhoto(it, temporary = fromCamera) }
                    }
                    when {
                        model.uploading -> Skeleton { Bone(Modifier.size(width = 120.dp, height = 14.dp)) }
                        model.imageUrl != null -> TextButton(onClick = model::removePhoto) { Text("Убрать") }
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Показывать в каталоге", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Скрытое место видят только модераторы",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = model.published, onCheckedChange = { model.published = it })
            }

            Button(onClick = { model.save(onBack) }, enabled = model.canSave, modifier = Modifier.fillMaxWidth()) {
                Text("Сохранить")
            }
            if (!model.isNew) {
                OutlinedButton(
                    onClick = { confirmingDelete = true },
                    enabled = !model.saving,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Удалить место", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }

    if (confirmingDelete) {
        AlertDialog(
            onDismissRequest = { confirmingDelete = false },
            title = { Text("Удалить место?") },
            text = { Text("Место пропадёт из каталога у всех. В поездках, где оно стоит, останется пункт без места.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmingDelete = false
                    model.delete(onBack)
                }) { Text("Удалить") }
            },
            dismissButton = { TextButton(onClick = { confirmingDelete = false }) { Text("Отмена") } },
        )
    }
}

@Composable
private fun Field(
    label: String,
    value: String,
    keyboard: KeyboardType = KeyboardType.Text,
    minLines: Int = 1,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        singleLine = minLines == 1,
        minLines = minLines,
        modifier = Modifier.fillMaxWidth(),
    )
}
