package com.tripplanner.ui.kit

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.tripplanner.res.Res
import com.tripplanner.res.allDrawableResources
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.imageResource

private val FlagCorner = 3.dp

/** Картинка флага по коду страны ISO 3166-1 alpha-2 в любом регистре; null — флага нет. */
@OptIn(ExperimentalResourceApi::class)
internal fun flagResource(code: String?): DrawableResource? =
    code?.let { Res.allDrawableResources["flag_${it.lowercase()}"] }

/**
 * Флаг страны. Без кода или без картинки не рисует ничего и места не занимает, поэтому
 * отступ до соседнего текста передаётся в [modifier], а не ставится отдельно.
 */
@Composable
fun CountryFlag(code: String?, modifier: Modifier = Modifier, small: Boolean = false) {
    val flag = flagResource(code) ?: return
    val outline = LocalContentColor.current
    Image(
        bitmap = imageResource(flag),
        // Название страны всегда написано рядом: диктору флаг повторять незачем.
        contentDescription = null,
        // Картинки уже 4x3, как и оба размера: растяжения нет.
        contentScale = ContentScale.FillBounds,
        modifier = modifier
            .size(width = if (small) 20.dp else 24.dp, height = if (small) 15.dp else 18.dp)
            // Контур снаружи картинки и места не занимает: белый флаг виден на белом, красный на красном.
            // Белая подложка нужна флагу Непала, у него прозрачные углы.
            .drawBehind {
                val line = 1.dp.toPx()
                drawRoundRect(
                    outline,
                    topLeft = Offset(-line, -line),
                    size = Size(size.width + 2 * line, size.height + 2 * line),
                    cornerRadius = CornerRadius(FlagCorner.toPx() + line),
                )
                drawRoundRect(Color.White, cornerRadius = CornerRadius(FlagCorner.toPx()))
            }
            .clip(RoundedCornerShape(FlagCorner)),
    )
}
