package com.tripplanner.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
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
import com.tripplanner.res.category_edit
import com.tripplanner.res.category_group
import com.tripplanner.res.category_name
import com.tripplanner.res.category_new
import com.tripplanner.res.category_summary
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
        navigationIcon = { BackButton(onBack) },
        placeAction = null,
        floatingActionButton = {
            ExtendedFloatingActionButton(
                containerColor = MaterialTheme.colorScheme.tertiary,
                contentColor = MaterialTheme.colorScheme.onTertiary,
                onClick = { onEditPlace(null) },
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text(stringResource(Res.string.place_edit_new)) },
            )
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
            TopAppBar(
                title = { Text(stringResource(Res.string.moderator_panel_categories)) },
                navigationIcon = { BackButton(onBack) },
                actions = {
                    IconButton(onClick = { dialog = CategoryDialog.New }) {
                        Icon(Icons.Default.Add, contentDescription = stringResource(Res.string.category_new))
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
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
                ListItem(
                    headlineContent = { Text(category.name) },
                    supportingContent = {
                        Text(
                            stringResource(
                                Res.string.category_summary,
                                stringResource(category.knownGroup.title),
                                formatDuration(category.defaultVisitMin),
                            ),
                        )
                    },
                    modifier = Modifier.clickable { dialog = CategoryDialog.Edit(category) },
                )
                HorizontalDivider()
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

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (category == null) Res.string.category_new else Res.string.category_edit)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(Res.string.category_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                // Код задаётся один раз: по нему категорию помнят места и интересы пользователей.
                if (category == null) {
                    OutlinedTextField(
                        value = slug,
                        onValueChange = { slug = it },
                        label = { Text(stringResource(Res.string.category_code)) },
                        supportingText = { Text(stringResource(Res.string.category_code_hint)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                OutlinedTextField(
                    value = minutes,
                    onValueChange = { minutes = it.filter(Char::isDigit).take(4) },
                    label = { Text(stringResource(Res.string.category_visit)) },
                    supportingText = { Text(stringResource(Res.string.category_visit_hint)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                // От группы зависит, в какой части списка интересов пользователь увидит категорию.
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        stringResource(Res.string.category_group),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (option in CategoryGroup.entries) {
                            FilterChip(
                                selected = option == group,
                                onClick = { group = option },
                                label = { Text(stringResource(option.title)) },
                            )
                        }
                    }
                }
                if (onDelete != null) {
                    TextButton(onClick = onDelete) {
                        Text(stringResource(Res.string.category_delete), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { visitMin?.let { onSave(slug, name, it, group) } }, enabled = valid) {
                Text(stringResource(Res.string.action_save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.action_cancel)) } },
    )
}
