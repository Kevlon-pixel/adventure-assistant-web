package com.tripplanner.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tripplanner.AppGraph
import com.tripplanner.data.CatalogRepository
import com.tripplanner.data.compressPhoto
import com.tripplanner.model.Category
import com.tripplanner.model.GeoPoint
import com.tripplanner.model.Place
import com.tripplanner.model.PlaceDraft
import com.tripplanner.res.Res
import com.tripplanner.res.action_cancel
import com.tripplanner.res.action_delete
import com.tripplanner.res.action_save
import com.tripplanner.res.category_name
import com.tripplanner.res.category_visit
import com.tripplanner.res.place_address
import com.tripplanner.res.place_edit_category
import com.tripplanner.res.place_edit_city
import com.tripplanner.res.place_edit_delete
import com.tripplanner.res.place_edit_delete_text
import com.tripplanner.res.place_edit_delete_title
import com.tripplanner.res.place_edit_description
import com.tripplanner.res.place_edit_existing
import com.tripplanner.res.place_edit_new
import com.tripplanner.res.place_edit_photo
import com.tripplanner.res.place_edit_photo_remove
import com.tripplanner.res.place_edit_point
import com.tripplanner.res.place_edit_point_hint
import com.tripplanner.res.place_edit_popularity_hint
import com.tripplanner.res.place_edit_popularity_less
import com.tripplanner.res.place_edit_popularity_more
import com.tripplanner.res.place_edit_popularity_title
import com.tripplanner.res.place_edit_popularity_value
import com.tripplanner.res.place_edit_published
import com.tripplanner.res.place_edit_published_hint
import com.tripplanner.res.place_edit_visit_auto
import com.tripplanner.res.place_edit_wikipedia
import com.tripplanner.res.place_failed
import com.tripplanner.res.place_hours
import com.tripplanner.res.place_phone
import com.tripplanner.res.place_slow
import com.tripplanner.res.place_website
import com.tripplanner.ui.base.Load
import com.tripplanner.ui.base.StateViewModel
import com.tripplanner.ui.base.UiText
import com.tripplanner.ui.base.ready
import com.tripplanner.ui.base.toUiText
import com.tripplanner.ui.kit.DialogAction
import com.tripplanner.ui.kit.RouteButton
import com.tripplanner.ui.kit.RouteChip
import com.tripplanner.ui.kit.RouteDialog
import com.tripplanner.ui.kit.RouteField
import com.tripplanner.ui.kit.RouteHeader
import com.tripplanner.ui.kit.RouteRow
import com.tripplanner.ui.kit.RouteShapes
import com.tripplanner.ui.kit.RouteSnackbarHost
import com.tripplanner.ui.kit.RouteStepper
import com.tripplanner.ui.kit.RouteSwitch
import com.tripplanner.ui.kit.RouteTextButton
import com.tripplanner.ui.kit.ScreenPadding
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.delete
import kotlin.math.abs
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.stringResource

/** Известность нового места: чуть ниже середины, пока о нём ничего не известно. */
private const val NEW_PLACE_POPULARITY = 0.3f

// Масштаб карты выбора точки: у существующего места видны соседние дома,
// у нового — город целиком, чтобы было откуда начать.
private const val EXISTING_POINT_ZOOM = 16.0
private const val NEW_POINT_ZOOM = 12.0

// Сдвиг меньше этого (около 10 см) — погрешность карты, а не выбор пользователя.
private const val POINT_EPSILON_DEG = 1e-6

private val VISIT_MINUTES = 5..1440

/** Шаг известности в процентах. */
private const val POPULARITY_STEP = 5

/** Ближайшее меньшее значение, кратное шагу; null — меньше некуда. */
internal fun popularityBelow(popularity: Float): Float? {
    val percent = (popularity * 100).roundToInt()
    return if (percent <= 0) null else (percent - 1) / POPULARITY_STEP * POPULARITY_STEP / 100f
}

/** Ближайшее большее значение, кратное шагу; null — больше некуда. */
internal fun popularityAbove(popularity: Float): Float? {
    val percent = (popularity * 100).roundToInt()
    return if (percent >= 100) null else (percent / POPULARITY_STEP + 1) * POPULARITY_STEP / 100f
}

/** Пустая строка формы — отсутствие значения. */
private fun String.orNull(): String? = trim().ifEmpty { null }

/**
 * То, что модератор вводит в форму места.
 *
 * @property point выбранная точка; у нового места её нет, пока карту не сдвинули
 * @property visitMinutes своё время на посещение; пусто — типовое для категории
 */
data class PlaceForm(
    val name: String = "",
    val category: Category? = null,
    val point: GeoPoint? = null,
    val description: String = "",
    val address: String = "",
    val city: String = "",
    val openingHours: String = "",
    val website: String = "",
    val phone: String = "",
    val wikipediaUrl: String = "",
    val visitMinutes: String = "",
    val popularity: Float = NEW_PLACE_POPULARITY,
    val imageUrl: String? = null,
    val published: Boolean = true,
) {
    val valid: Boolean
        get() = name.isNotBlank() && category != null && point != null &&
            (visitMinutes.isEmpty() || visitMinutes.toIntOrNull() in VISIT_MINUTES)

    /**
     * То, что уйдёт на сервер; null — форма заполнена не до конца. Время на посещение,
     * равное типовому для категории, своим не считается: иначе оно перестало бы следовать
     * за категорией.
     */
    fun toDraft(): PlaceDraft? {
        val category = category ?: return null
        val point = point ?: return null
        return PlaceDraft(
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
            // Два знака достаточно; заодно не уходят значения вроде 0.30000001.
            popularity = (popularity * 100).roundToInt() / 100.0,
            imageUrl = imageUrl,
            isPublished = published,
        )
    }

    companion object {
        fun of(place: Place, categories: List<Category>): PlaceForm {
            val category = categories.firstOrNull { it.slug == place.category }
            return PlaceForm(
                name = place.name,
                category = category,
                point = GeoPoint(place.lat, place.lon),
                description = place.description.orEmpty(),
                address = place.address.orEmpty(),
                city = place.city.orEmpty(),
                openingHours = place.openingHours.orEmpty(),
                website = place.website.orEmpty(),
                phone = place.phone.orEmpty(),
                wikipediaUrl = place.wikipediaUrl.orEmpty(),
                // Сервер отдаёт время на посещение уже с подстановкой типового. Совпало с
                // типовым — считаем, что своего у места нет, и поле оставляем пустым.
                visitMinutes = place.visitDurationMin.takeIf { it != category?.defaultVisitMin }?.toString().orEmpty(),
                popularity = place.popularity.toFloat(),
                imageUrl = place.imageUrl,
                published = place.isPublished,
            )
        }
    }
}

/** Что нужно, чтобы показать форму: категории на выбор и место, над которым открыть карту. */
data class PlaceEditSetup(val categories: List<Category>, val mapStart: GeoPoint)

/**
 * @property uploading true, пока выбранная фотография сжимается и загружается на сервер
 * @property finished место сохранено или удалено — экрану пора закрыться
 */
data class PlaceEditState(
    val setup: Load<PlaceEditSetup> = Load(),
    val form: PlaceForm = PlaceForm(),
    val uploading: Boolean = false,
    val saving: Boolean = false,
    val finished: Boolean = false,
    val message: UiText? = null,
) {
    val canSave: Boolean get() = setup.value != null && !saving && !uploading && form.valid
}

/** placeId == null — новое место. */
class PlaceEditViewModel(private val placeId: String?, private val catalog: CatalogRepository) :
    StateViewModel<PlaceEditState>(PlaceEditState()) {

    val isNew: Boolean get() = placeId == null

    init {
        load()
    }

    fun load() {
        update { it.copy(setup = it.setup.retry()) }
        launch(onError = { e -> update { it.copy(setup = it.setup.failed(e.toUiText())) } }) {
            val categories = catalog.categories()
            if (placeId == null) {
                // Новое место: карта открывается над самым насыщенным городом каталога.
                val city = catalog.cities().firstOrNull()
                val start = city?.let { GeoPoint(it.lat, it.lon) } ?: GeoPoint(0.0, 0.0)
                update { it.copy(setup = it.setup.ready(PlaceEditSetup(categories, start))) }
            } else {
                val form = PlaceForm.of(catalog.managedPlace(placeId), categories)
                val start = form.point ?: GeoPoint(0.0, 0.0)
                update { it.copy(setup = it.setup.ready(PlaceEditSetup(categories, start)), form = form) }
            }
        }
    }

    fun edit(change: PlaceForm.() -> PlaceForm) = update { it.copy(form = it.form.change()) }

    fun onMapMoved(center: GeoPoint) {
        val from = current.form.point ?: current.setup.value?.mapStart ?: return
        if (abs(center.lat - from.lat) < POINT_EPSILON_DEG && abs(center.lon - from.lon) < POINT_EPSILON_DEG) return
        edit { copy(point = center) }
    }

    /** Сжимает выбранный снимок и загружает на сервер; ссылка попадёт в место при сохранении. */
    fun setPhoto(file: PlatformFile, temporary: Boolean) {
        update { it.copy(uploading = true) }
        launch(onError = { e -> update { it.copy(uploading = false, message = e.toUiText()) } }) {
            try {
                val url = catalog.uploadImage(compressPhoto(file))
                update { it.copy(uploading = false, form = it.form.copy(imageUrl = url)) }
            } finally {
                if (temporary) runCatching { file.delete(mustExist = false) }
            }
        }
    }

    fun save() {
        val draft = current.form.toDraft() ?: return
        finish { catalog.savePlace(placeId, draft) }
    }

    fun delete() {
        val id = placeId ?: return
        finish { catalog.deletePlace(id) }
    }

    fun messageShown() = update { it.copy(message = null) }

    private fun finish(action: suspend () -> Unit) {
        update { it.copy(saving = true) }
        launch(onError = { e -> update { it.copy(saving = false, message = e.toUiText()) } }) {
            action()
            update { it.copy(saving = false, finished = true) }
        }
    }
}

/** Форма места для модератора. placeId == null — новое место. */
@Composable
fun PlaceEditScreen(
    placeId: String?,
    onBack: () -> Unit,
    model: PlaceEditViewModel = viewModel(key = "place-edit-$placeId") {
        PlaceEditViewModel(placeId, AppGraph.instance.catalog)
    },
) {
    val state by model.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessageEffect(state.message, snackbar, model::messageShown)
    var confirmingDelete by remember { mutableStateOf(false) }
    LaunchedEffect(state.finished) { if (state.finished) onBack() }

    Scaffold(
        topBar = {
            RouteHeader(
                stringResource(if (model.isNew) Res.string.place_edit_new else Res.string.place_edit_existing),
                onBack = onBack,
            )
        },
        snackbarHost = { RouteSnackbarHost(snackbar) },
    ) { padding ->
        val setup = state.setup.value
        if (setup == null) {
            SkeletonOrProblem(
                problem = state.setup.problem(Res.string.place_slow, Res.string.place_failed, model::load),
                modifier = Modifier.padding(padding),
                resetKey = state.setup.attempt,
            ) { FormSkeleton(fields = 5) }
            return@Scaffold
        }
        val form = state.form
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(ScreenPadding),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Field(stringResource(Res.string.category_name), form.name) { model.edit { copy(name = it) } }

            Section(stringResource(Res.string.place_edit_category)) {
                FlowRow(
                    modifier = Modifier.selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (category in setup.categories) {
                        RouteChip(
                            text = category.name,
                            selected = category == form.category,
                            onClick = { model.edit { copy(category = category) } },
                            role = Role.RadioButton,
                        )
                    }
                }
            }

            Section(stringResource(Res.string.place_edit_point)) {
                PointPickerMap(
                    start = setup.mapStart,
                    zoom = if (model.isNew) NEW_POINT_ZOOM else EXISTING_POINT_ZOOM,
                    onMove = model::onMapMoved,
                    modifier = Modifier.fillMaxWidth().height(260.dp).clip(RouteShapes.Control),
                )
                Hint(form.point?.let(::formatCoordinates) ?: stringResource(Res.string.place_edit_point_hint))
            }

            Field(stringResource(Res.string.place_edit_description), form.description, minLines = 3) {
                model.edit { copy(description = it) }
            }
            Field(stringResource(Res.string.place_edit_city), form.city) { model.edit { copy(city = it) } }
            Field(stringResource(Res.string.place_address), form.address) { model.edit { copy(address = it) } }
            Field(stringResource(Res.string.place_hours), form.openingHours) { model.edit { copy(openingHours = it) } }
            Field(stringResource(Res.string.place_website), form.website, KeyboardType.Uri) {
                model.edit { copy(website = it) }
            }
            Field(stringResource(Res.string.place_phone), form.phone, KeyboardType.Phone) {
                model.edit { copy(phone = it) }
            }
            Field(stringResource(Res.string.place_edit_wikipedia), form.wikipediaUrl, KeyboardType.Uri) {
                model.edit { copy(wikipediaUrl = it) }
            }

            RouteField(
                value = form.visitMinutes,
                onValueChange = { value -> model.edit { copy(visitMinutes = value.filter(Char::isDigit).take(4)) } },
                label = stringResource(Res.string.category_visit),
                hint = stringResource(Res.string.place_edit_visit_auto),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )

            Section(
                stringResource(Res.string.place_edit_popularity_title),
                stringResource(Res.string.place_edit_popularity_hint),
            ) {
                fun change(to: Float?): (() -> Unit)? = to?.let { { model.edit { copy(popularity = it) } } }
                RouteStepper(
                    text = stringResource(
                        Res.string.place_edit_popularity_value, (form.popularity * 100).roundToInt(),
                    ),
                    lessLabel = stringResource(Res.string.place_edit_popularity_less),
                    moreLabel = stringResource(Res.string.place_edit_popularity_more),
                    onLess = change(popularityBelow(form.popularity)),
                    onMore = change(popularityAbove(form.popularity)),
                )
            }

            Section(stringResource(Res.string.place_edit_photo)) {
                form.imageUrl?.let { url ->
                    NetworkImage(
                        url = LocalImageUrls.current.full(url),
                        contentDescription = null,
                        modifier = Modifier.fillMaxWidth().height(180.dp).clip(RouteShapes.Control),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PhotoButtons(enabled = !state.uploading) { files, fromCamera ->
                        files.firstOrNull()?.let { model.setPhoto(it, temporary = fromCamera) }
                    }
                    when {
                        state.uploading -> Skeleton { Bone(Modifier.size(width = 120.dp, height = 14.dp)) }
                        form.imageUrl != null -> RouteTextButton(
                            stringResource(Res.string.place_edit_photo_remove),
                            { model.edit { copy(imageUrl = null) } },
                            Modifier.padding(start = 8.dp),
                        )
                    }
                }
            }

            PublishedRow(form.published) { model.edit { copy(published = it) } }

            RouteButton(
                text = stringResource(Res.string.action_save),
                onClick = model::save,
                modifier = Modifier.fillMaxWidth(),
                enabled = state.canSave || state.saving,
                busy = state.saving,
            )
            if (!model.isNew) {
                RouteTextButton(
                    text = stringResource(Res.string.place_edit_delete),
                    onClick = { confirmingDelete = true },
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                    danger = true,
                    enabled = !state.saving,
                )
            }
        }
    }

    if (confirmingDelete) {
        RouteDialog(
            title = stringResource(Res.string.place_edit_delete_title),
            text = stringResource(Res.string.place_edit_delete_text),
            onDismiss = { confirmingDelete = false },
            confirm = DialogAction(stringResource(Res.string.action_delete), danger = true) {
                confirmingDelete = false
                model.delete()
            },
            dismiss = DialogAction(stringResource(Res.string.action_cancel)) { confirmingDelete = false },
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
    RouteField(
        value = value,
        onValueChange = onChange,
        label = label,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        singleLine = minLines == 1,
        minLines = minLines,
    )
}

/** Переключатель «Показывать в каталоге»: строка формы, без значка и полей по бокам. */
@Composable
private fun PublishedRow(published: Boolean, onChange: (Boolean) -> Unit) {
    RouteRow(
        title = stringResource(Res.string.place_edit_published),
        modifier = Modifier.toggleable(published, role = Role.Switch, onValueChange = onChange),
        subtitle = stringResource(Res.string.place_edit_published_hint),
        divider = false,
        inset = 0.dp,
        trailing = { RouteSwitch(published) },
    )
}
