package com.tripplanner.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.tripplanner.res.Res
import com.tripplanner.res.action_retry
import org.jetbrains.compose.resources.stringResource

/**
 * Каркас шага: вопрос сверху, ответы, закреплённая внизу кнопка. На повёрнутом экране вопрос и
 * кнопка стоят сбоку, ответам остаётся вся высота.
 */
@Composable
internal fun WizardPage(
    state: TripWizardState,
    title: String,
    model: TripWizardViewModel,
    bottom: @Composable ColumnScope.() -> Unit = { WizardNextButton(state, model::next) },
    content: @Composable (Modifier) -> Unit,
) {
    Surface(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.safeDrawingPadding()) {
            if (maxWidth > maxHeight) {
                Row {
                    Column(Modifier.width(WIZARD_SIDE_WIDTH).fillMaxHeight()) {
                        WizardHeader(state, title, model::back)
                        Spacer(Modifier.weight(1f))
                        Column(Modifier.padding(16.dp), content = bottom)
                    }
                    content(Modifier.weight(1f).fillMaxHeight())
                }
            } else {
                Column {
                    WizardHeader(state, title, model::back)
                    content(Modifier.weight(1f).fillMaxWidth().padding(top = 12.dp))
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), content = bottom)
                }
            }
        }
    }
}

/** Ответы, которые целиком помещаются на экран или прокручиваются, если он мал. */
@Composable
internal fun WizardOptions(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

/**
 * Крупный вариант ответа, из которых выбирают один.
 *
 * @param text пояснение; null — сказать нечего
 * @param enabled вариант сейчас недоступен; почему — сказано в [text]
 * @param extra что стоит под пояснением — например, кнопка повтора
 */
@Composable
internal fun ChoiceCard(
    icon: ImageVector,
    title: String,
    text: String?,
    selected: Boolean,
    onClick: () -> Unit,
    enabled: Boolean = true,
    busy: Boolean = false,
    extra: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val tint = if (enabled) colors.primary else colors.onSurfaceVariant
    Surface(
        shape = CardShape,
        color = if (selected) colors.primaryContainer else colors.surfaceContainerLow,
        contentColor = if (selected) colors.onPrimaryContainer else colors.onSurface,
        border = if (selected) BorderStroke(2.dp, colors.primary) else null,
        modifier = Modifier.fillMaxWidth().clip(CardShape)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick),
    ) {
        Row(
            Modifier.heightIn(min = 88.dp).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            IconBadge(icon, tint)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = if (enabled) Color.Unspecified else colors.onSurfaceVariant)
                text?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (selected) Color.Unspecified else colors.onSurfaceVariant,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                extra?.invoke()
            }
            when {
                busy -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                selected -> Icon(Icons.Default.CheckCircle, contentDescription = null, tint = colors.primary)
            }
        }
    }
}

/** Повтор внутри карточки или строки. */
@Composable
internal fun WizardRetryButton(onClick: () -> Unit) {
    TextButton(onClick = onClick, contentPadding = PaddingValues(vertical = 12.dp)) {
        Text(stringResource(Res.string.action_retry))
    }
}

/** Карта не загрузилась: сообщение и повтор в одной строке, чтобы на низком экране было видно и то, и другое. */
@Composable
internal fun MapFailure(text: String, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.weight(1f).padding(end = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
        )
        WizardRetryButton(onRetry)
    }
}

/** Подпись источника данных: её требует лицензия. */
@Composable
internal fun SourceNote(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}
