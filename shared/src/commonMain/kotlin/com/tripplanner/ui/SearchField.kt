package com.tripplanner.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.tripplanner.ui.kit.RouteSearch

/**
 * Прежнее имя строки поиска. Сама строка — [RouteSearch], новый код вызывает её.
 *
 * @param color не действует: цвет поле выбирает само, по фону под ним
 */
@Suppress("UNUSED_PARAMETER")
@Composable
internal fun SearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
) {
    RouteSearch(value, onValueChange, placeholder, modifier)
}
