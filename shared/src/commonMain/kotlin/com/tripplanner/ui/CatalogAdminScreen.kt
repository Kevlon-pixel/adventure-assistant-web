package com.tripplanner.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tripplanner.AppGraph
import com.tripplanner.data.CatalogRepository
import com.tripplanner.model.Category
import com.tripplanner.model.CategoryCreate
import com.tripplanner.model.CategoryGroup
import com.tripplanner.model.CategoryUpdate
import com.tripplanner.res.Res
import com.tripplanner.res.action_cancel
import com.tripplanner.res.action_save
import com.tripplanner.res.category_code
import com.tripplanner.res.category_code_hint
import com.tripplanner.res.category_delete
import com.tripplanner.res.category_details
import com.tripplanner.res.category_edit
import com.tripplanner.res.category_group
import com.tripplanner.res.category_name
import com.tripplanner.res.category_new
import com.tripplanner.res.category_visit
import com.tripplanner.res.category_visit_hint
import com.tripplanner.res.moderator_panel_categories
import com.tripplanner.res.moderator_panel_places
import com.tripplanner.res.place_edit_new
import com.tripplanner.ui.base.Load
import com.tripplanner.ui.base.StateViewModel
import com.tripplanner.ui.base.UiText
import com.tripplanner.ui.base.ready
import com.tripplanner.ui.base.toUiText
import com.tripplanner.ui.kit.DialogAction
import com.tripplanner.ui.kit.IconButtonKind
import com.tripplanner.ui.kit.LARGE_TEXT
import com.tripplanner.ui.kit.RouteButton
import com.tripplanner.ui.kit.RouteChip
import com.tripplanner.ui.kit.RouteDialog
import com.tripplanner.ui.kit.RouteField
import com.tripplanner.ui.kit.RouteHeader
import com.tripplanner.ui.kit.RouteIconButton
import com.tripplanner.ui.kit.RouteIcons
import com.tripplanner.ui.kit.RouteRow
import com.tripplanner.ui.kit.RouteSnackbarHost
import com.tripplanner.ui.kit.RouteTextButton
import org.jetbrains.compose.resources.stringResource

/**
 * Каталог глазами модератора: тот же поиск и фильтр, но в выдаче есть и скрытые места,
 * нажатие открывает правку, а не карточку.
 *
 * @param onEditPlace открыть форму места; null — новое место
 */
@Composable
fun CatalogManageScreen(
    onBack: () -> Unit,
    onEditPlace: (String?) -> Unit,
    model: CatalogViewModel = catalogViewModel("manage", manage = true),
) {
    CatalogScaffold(
        title = stringResource(Res.string.moderator_panel_places),
        model = model,
        onOpenPlace = onEditPlace,
        placeAction = null,
        onBack = onBack,
        actions = {
            val label = stringResource(Res.string.place_edit_new)
            // На узком экране и с крупным шрифтом подпись не оставила бы места заголовку.
            val narrow = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() } < 380.dp
            // У шапки поля под значок без подложки, а край заливки должен встать вровень с поиском.
            val edge = Modifier.padding(end = 12.dp)
            if (narrow || LocalDensity.current.fontScale >= LARGE_TEXT) {
                RouteIconButton(RouteIcons.Plus, label, { onEditPlace(null) }, edge, IconButtonKind.Main)
            } else {
                RouteButton(label, { onEditPlace(null) }, edge, icon = RouteIcons.Plus)
            }
        },
    )
}

// --- Категории ---

data class CategoriesState(val categories: Load<List<Category>> = Load(), val message: UiText? = null)

class CategoriesViewModel(private val catalog: CatalogRepository) :
    StateViewModel<CategoriesState>(CategoriesState()) {

    init {
        load()
    }

    fun load() {
        update { it.copy(categories = it.categories.retry()) }
        refresh()
    }

    fun create(slug: String, name: String, visitMin: Int, group: CategoryGroup) =
        change { catalog.createCategory(CategoryCreate(slug.trim(), name.trim(), visitMin, group.code)) }

    fun modify(category: Category, name: String, visitMin: Int, group: CategoryGroup) =
        change { catalog.updateCategory(category.id, CategoryUpdate(name.trim(), visitMin, group.code)) }

    fun delete(category: Category) = change { catalog.deleteCategory(category.id) }

    fun messageShown() = update { it.copy(message = null) }

    /** Перечитывает список, не убирая уже показанный. */
    private fun refresh() {
        launch(onError = { e -> update { it.copy(categories = it.categories.failed(e.toUiText())) } }) {
            val loaded = catalog.categories()
            update { it.copy(categories = it.categories.ready(loaded)) }
        }
    }

    private fun change(action: suspend () -> Unit) {
        launch(onError = { e -> update { it.copy(message = e.toUiText()) } }) {
            action()
            refresh()
        }
    }
}

/** Что правит открытое окно: существующую категорию или новую. */
private sealed interface CategoryDialog {
    data object New : CategoryDialog

    data class Edit(val category: Category) : CategoryDialog
}

private val SLUG_PATTERN = Regex("[a-z0-9_]{1,50}")
private val CATEGORY_VISIT_MINUTES = 5..1440

@Composable
fun CategoriesScreen(
    onBack: () -> Unit,
    model: CategoriesViewModel = viewModel { CategoriesViewModel(AppGraph.instance.catalog) },
) {
    val state by model.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessageEffect(state.message, snackbar, model::messageShown)
    var dialog by remember { mutableStateOf<CategoryDialog?>(null) }

    Scaffold(
        topBar = {
            RouteHeader(
                title = stringResource(Res.string.moderator_panel_categories),
                onBack = onBack,
                actions = {
                    RouteIconButton(
                        RouteIcons.Plus,
                        stringResource(Res.string.category_new),
                        { dialog = CategoryDialog.New },
                    )
                },
            )
        },
        snackbarHost = { RouteSnackbarHost(snackbar) },
    ) { padding ->
        val categories = state.categories.value
        if (categories.isNullOrEmpty()) {
            SkeletonOrProblem(
                problem = categoriesProblem(state.categories, model::load),
                modifier = Modifier.padding(padding),
                resetKey = state.categories.attempt,
            ) { FormSkeleton(fields = 6) }
            return@Scaffold
        }
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            items(categories, key = { it.id }) { category ->
                RouteRow(
                    title = category.name,
                    onClick = { dialog = CategoryDialog.Edit(category) },
                    subtitle = stringResource(
                        Res.string.category_details,
                        stringResource(category.knownGroup.title),
                        formatDuration(category.defaultVisitMin),
                    ),
                    icon = category.icon,
                    tile = true,
                )
            }
        }
    }

    when (val open = dialog) {
        null -> Unit
        CategoryDialog.New -> CategoryEditDialog(
            category = null,
            onDismiss = { dialog = null },
            onSave = { slug, name, minutes, group ->
                model.create(slug, name, minutes, group)
                dialog = null
            },
            onDelete = null,
        )
        is CategoryDialog.Edit -> CategoryEditDialog(
            category = open.category,
            onDismiss = { dialog = null },
            onSave = { _, name, minutes, group ->
                model.modify(open.category, name, minutes, group)
                dialog = null
            },
            onDelete = {
                model.delete(open.category)
                dialog = null
            },
        )
    }
}

@Composable
private fun CategoryEditDialog(
    category: Category?,
    onDismiss: () -> Unit,
    onSave: (slug: String, name: String, visitMin: Int, group: CategoryGroup) -> Unit,
    onDelete: (() -> Unit)?,
) {
    var slug by remember { mutableStateOf(category?.slug.orEmpty()) }
    var name by remember { mutableStateOf(category?.name.orEmpty()) }
    var minutes by remember { mutableStateOf(category?.defaultVisitMin?.toString() ?: "60") }
    var group by remember { mutableStateOf(category?.knownGroup ?: CategoryGroup.Other) }
    val visitMin = minutes.toIntOrNull()?.takeIf { it in CATEGORY_VISIT_MINUTES }
    val valid = name.isNotBlank() && visitMin != null && (category != null || SLUG_PATTERN.matches(slug.trim()))

    RouteDialog(
        title = stringResource(if (category == null) Res.string.category_new else Res.string.category_edit),
        onDismiss = onDismiss,
        confirm = DialogAction(stringResource(Res.string.action_save), enabled = valid) {
            visitMin?.let { onSave(slug, name, it, group) }
        },
        dismiss = DialogAction(stringResource(Res.string.action_cancel), onClick = onDismiss),
    ) {
        RouteField(value = name, onValueChange = { name = it }, label = stringResource(Res.string.category_name))
        // Код задаётся один раз: по нему категорию помнят места и интересы пользователей.
        if (category == null) {
            RouteField(
                value = slug,
                onValueChange = { slug = it },
                label = stringResource(Res.string.category_code),
                hint = stringResource(Res.string.category_code_hint),
            )
        }
        RouteField(
            value = minutes,
            onValueChange = { minutes = it.filter(Char::isDigit).take(4) },
            label = stringResource(Res.string.category_visit),
            hint = stringResource(Res.string.category_visit_hint),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
        // От группы зависит, в какой части списка интересов пользователь увидит категорию.
        Section(stringResource(Res.string.category_group)) {
            FlowRow(
                modifier = Modifier.selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (option in CategoryGroup.entries) {
                    RouteChip(stringResource(option.title), option == group, { group = option }, role = Role.RadioButton)
                }
            }
        }
        if (onDelete != null) RouteTextButton(stringResource(Res.string.category_delete), onDelete, danger = true)
    }
}
