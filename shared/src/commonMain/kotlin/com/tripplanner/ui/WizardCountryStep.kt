package com.tripplanner.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.tripplanner.model.Country
import com.tripplanner.res.Res
import com.tripplanner.res.country_back
import com.tripplanner.res.country_back_label
import com.tripplanner.res.country_cancel
import com.tripplanner.res.country_cancel_label
import com.tripplanner.res.country_everywhere
import com.tripplanner.res.country_everywhere_hint
import com.tripplanner.res.country_failed
import com.tripplanner.res.country_nothing
import com.tripplanner.res.country_nothing_hint
import com.tripplanner.res.country_search
import com.tripplanner.res.country_slow
import com.tripplanner.res.country_world
import com.tripplanner.res.where_title
import com.tripplanner.ui.kit.CountryFlag
import com.tripplanner.ui.kit.LARGE_TEXT
import com.tripplanner.ui.kit.RouteIcon
import com.tripplanner.ui.kit.RouteIcons
import com.tripplanner.ui.kit.RouteRow
import com.tripplanner.ui.kit.RouteSearch
import com.tripplanner.ui.kit.RouteText
import com.tripplanner.ui.kit.RouteTextButton
import com.tripplanner.ui.kit.RouteTitle
import com.tripplanner.ui.kit.ScreenPadding
import com.tripplanner.ui.kit.bottomLine
import org.jetbrains.compose.resources.stringResource

/** Начало шага «Куда?»: страна, на которой откроется карта. Без списка стран остаётся поиск по всему миру. */
@Composable
internal fun CountryStep(state: TripWizardState, model: TripWizardViewModel) {
    val countries = state.foundCountries
    WizardPage(state, stringResource(Res.string.where_title), model, bottom = null) { modifier ->
        Column(modifier) {
            RouteSearch(
                value = state.countryQuery,
                onValueChange = model::searchCountry,
                placeholder = stringResource(Res.string.country_search),
                modifier = Modifier.fillMaxWidth().searchPadding(),
            )
            // Строка «по всему миру» с крупным шрифтом или на повёрнутом экране занимает всё над клавиатурой.
            val tight = LocalDensity.current.fontScale >= LARGE_TEXT ||
                LocalWindowInfo.current.containerSize.let { it.width > it.height }
            val foundFirst = tight && state.countryQuery.isNotBlank() && countries.isNotEmpty()
            val list = rememberLazyListState()
            // Список держится за верхнюю строку, а она могла уехать вниз: найденное начинается сначала.
            var wasFoundFirst by remember { mutableStateOf(false) }
            LaunchedEffect(state.countryQuery, foundFirst) {
                if (foundFirst || wasFoundFirst) list.scrollToItem(0)
                wasFoundFirst = foundFirst
            }
            LazyColumn(Modifier.fillMaxWidth(), list, contentPadding = PaddingValues(bottom = 16.dp)) {
                if (!foundFirst) item(key = "everywhere") { Everywhere(model) }
                if (state.countries.value == null) {
                    item(key = "loading") {
                        SkeletonOrProblem(
                            problem = state.countries.problem(Res.string.country_slow, Res.string.country_failed, model::loadCountries),
                            resetKey = state.countries.attempt,
                        ) { RowsSkeleton() }
                    }
                } else if (countries.isEmpty()) {
                    item(key = "nothing") {
                        ProblemView(Problem(stringResource(Res.string.country_nothing), stringResource(Res.string.country_nothing_hint)))
                    }
                }
                itemsIndexed(countries, key = { _, country -> country.code }) { index, country ->
                    CountryRow(
                        country = country,
                        selected = country.code == state.country?.code,
                        last = index == countries.lastIndex,
                        onClick = { model.chooseCountry(country) },
                    )
                }
                if (foundFirst) item(key = "everywhere") { Everywhere(model) }
            }
        }
    }
}

@Composable
private fun Everywhere(model: TripWizardViewModel) {
    RouteRow(
        stringResource(Res.string.country_everywhere),
        onClick = { model.chooseCountry(null) },
        subtitle = stringResource(Res.string.country_everywhere_hint),
        icon = RouteIcons.Globe,
        tile = true,
        arrow = true,
    )
}

/** Поля строки поиска под шапкой шага. */
internal fun Modifier.searchPadding(): Modifier = padding(start = ScreenPadding, end = ScreenPadding, top = 4.dp, bottom = 12.dp)

/** Заготовка списка: стран или отелей. */
@Composable
internal fun RowsSkeleton() {
    Column(Modifier.padding(horizontal = ScreenPadding, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(32.dp)) {
        for (part in listOf(0.5f, 0.7f, 0.4f, 0.6f)) BoneLine(part, 20.dp)
    }
}

@Composable
private fun CountryRow(country: Country, selected: Boolean, last: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { this.selected = selected }
            .then(if (last) Modifier else Modifier.bottomLine(ScreenPadding))
            .heightIn(min = 48.dp)
            .padding(horizontal = ScreenPadding, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CountryFlag(country.code, Modifier.padding(end = 12.dp))
        RouteTitle(country.name, Modifier.weight(1f), if (selected) RouteText.t4Bold else RouteText.t4)
        if (selected) RouteIcon(RouteIcons.Check, null, size = 20.dp)
    }
}

/**
 * Где сейчас ищут город. «Назад» возвращает к списку стран, «Отменить выбор» снимает страну, не уходя
 * с карты. Кнопки, которым не хватило ширины, переносятся на следующую строку.
 */
@Composable
internal fun ChosenCountry(state: TripWizardState, onBack: () -> Unit, onCancel: () -> Unit) {
    val country = state.country
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = ScreenPadding),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).heightIn(min = 44.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (country != null) CountryFlag(country.code) else RouteIcon(RouteIcons.Globe, null, size = 20.dp)
            RouteTitle(country?.name ?: stringResource(Res.string.country_world), style = RouteText.t3)
        }
        CountryAction(stringResource(Res.string.country_back), stringResource(Res.string.country_back_label), onBack)
        if (country != null) {
            CountryAction(stringResource(Res.string.country_cancel), stringResource(Res.string.country_cancel_label), onCancel)
        }
    }
}

/** @param label то же для экранного диктора: он читает кнопку без соседнего названия страны */
@Composable
private fun CountryAction(text: String, label: String, onClick: () -> Unit) {
    RouteTextButton(text, onClick, Modifier.semantics { contentDescription = label })
}
