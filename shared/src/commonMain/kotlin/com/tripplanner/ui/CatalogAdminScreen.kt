package com.tripplanner.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExtendedFloatingActionButton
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
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tripplanner.data.AppGraph
import com.tripplanner.data.userMessage
import com.tripplanner.model.Category
import com.tripplanner.model.CategoryCreate
import com.tripplanner.model.CategoryUpdate
import kotlinx.coroutines.launch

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
    onCategories: () -> Unit,
    model: CatalogViewModel = viewModel(key = "manage") { CatalogViewModel(manage = true) },
) {
    CatalogScaffold(
        title = "Правка каталога",
        model = model,
        onOpenPlace = onEditPlace,
        navigationIcon = { BackButton(onBack) },
        placeAction = null,
        actions = { TextButton(onClick = onCategories) { Text("Категории") } },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { onEditPlace(null) },
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text("Новое место") },
            )
        },
    )
}

// --- Категории ---

class CategoriesViewModel : ViewModel() {
    private val graph = AppGraph.instance

    var categories by mutableStateOf<List<Category>>(emptyList())
        private set
    var loading by mutableStateOf(true)
        private set
    var loadError by mutableStateOf<String?>(null)
        private set

    /** Номер попытки загрузки: при повторе скелетон начинается заново. */
    var attempt by mutableStateOf(0)
        private set
    var message by mutableStateOf<String?>(null)

    init {
        load()
    }

    fun load() {
        attempt++
        loading = categories.isEmpty()
        loadError = null
        viewModelScope.launch {
            runCatching { graph.catalog.categories() }
                .onSuccess { categories = it }
                .onFailure { loadError = it.userMessage() }
            loading = false
        }
    }

    fun create(slug: String, name: String, visitMin: Int) =
        change { graph.catalog.createCategory(CategoryCreate(slug.trim(), name.trim(), visitMin)) }

    fun update(category: Category, name: String, visitMin: Int) =
        change { graph.catalog.updateCategory(category.id, CategoryUpdate(name.trim(), visitMin)) }

    fun delete(category: Category) = change { graph.catalog.deleteCategory(category.id) }

    private fun change(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                message = categoryErrorText(e)
            }
            load()
        }
    }
}

/** Отказы сервера, причину которых стоит объяснить по-русски. */
private fun categoryErrorText(error: Throwable): String = when (error.message) {
    "Category still has places" -> "В категории есть места: сначала перенесите их в другую"
    "Category with this slug already exists" -> "Категория с таким кодом уже есть"
    else -> error.userMessage()
}

/** Что правит открытое окно: существующую категорию или новую. */
private sealed interface CategoryDialog {
    data object New : CategoryDialog

    data class Edit(val category: Category) : CategoryDialog
}

private val SLUG_PATTERN = Regex("[a-z0-9_]{1,50}")
private val VISIT_MINUTES = 5..1440

@Composable
fun CategoriesScreen(onBack: () -> Unit, model: CategoriesViewModel = viewModel { CategoriesViewModel() }) {
    val snackbar = remember { SnackbarHostState() }
    MessageEffect(model.message, snackbar) { model.message = null }
    var dialog by remember { mutableStateOf<CategoryDialog?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Категории") },
                navigationIcon = { BackButton(onBack) },
                actions = {
                    IconButton(onClick = { dialog = CategoryDialog.New }) {
                        Icon(Icons.Default.Add, contentDescription = "Новая категория")
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        if (model.categories.isEmpty()) {
            SkeletonOrProblem(
                problem = categoriesProblem(model.loading, model.loadError, model::load),
                modifier = Modifier.padding(padding),
                resetKey = model.attempt,
            ) { FormSkeleton(fields = 6) }
            return@Scaffold
        }
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            items(model.categories, key = { it.id }) { category ->
                ListItem(
                    headlineContent = { Text(category.name) },
                    supportingContent = {
                        Text("${category.slug} · посещение ${formatDuration(category.defaultVisitMin)}")
                    },
                    modifier = Modifier.clickable { dialog = CategoryDialog.Edit(category) },
                )
                HorizontalDivider()
            }
        }
    }

    when (val current = dialog) {
        null -> Unit
        CategoryDialog.New -> CategoryEditDialog(
            category = null,
            onDismiss = { dialog = null },
            onSave = { slug, name, minutes ->
                model.create(slug, name, minutes)
                dialog = null
            },
            onDelete = null,
        )
        is CategoryDialog.Edit -> CategoryEditDialog(
            category = current.category,
            onDismiss = { dialog = null },
            onSave = { _, name, minutes ->
                model.update(current.category, name, minutes)
                dialog = null
            },
            onDelete = {
                model.delete(current.category)
                dialog = null
            },
        )
    }
}

@Composable
private fun CategoryEditDialog(
    category: Category?,
    onDismiss: () -> Unit,
    onSave: (slug: String, name: String, visitMin: Int) -> Unit,
    onDelete: (() -> Unit)?,
) {
    var slug by remember { mutableStateOf(category?.slug.orEmpty()) }
    var name by remember { mutableStateOf(category?.name.orEmpty()) }
    var minutes by remember { mutableStateOf(category?.defaultVisitMin?.toString() ?: "60") }
    val visitMin = minutes.toIntOrNull()?.takeIf { it in VISIT_MINUTES }
    val valid = name.isNotBlank() && visitMin != null && (category != null || SLUG_PATTERN.matches(slug.trim()))

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (category == null) "Новая категория" else "Категория") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Название") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                // Код задаётся один раз: по нему категорию помнят места и интересы пользователей.
                if (category == null) {
                    OutlinedTextField(
                        value = slug,
                        onValueChange = { slug = it },
                        label = { Text("Код") },
                        supportingText = { Text("Латинские буквы, цифры и «_». Потом не меняется") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                OutlinedTextField(
                    value = minutes,
                    onValueChange = { minutes = it.filter(Char::isDigit).take(4) },
                    label = { Text("Время на посещение, мин") },
                    supportingText = { Text("Для мест, у которых своё время не задано") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (onDelete != null) {
                    TextButton(onClick = onDelete) {
                        Text("Удалить категорию", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(slug, name, visitMin ?: return@TextButton) }, enabled = valid) {
                Text("Сохранить")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}
