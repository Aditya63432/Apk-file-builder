package com.marketmind.ai

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

val BgDark = Color(0xFF0A0E14)
val CardDark = Color(0xFF131A24)
val CardHigh = Color(0xFF1B2533)
val LineDark = Color(0xFF263245)
val TextMain = Color(0xFFE8EDF4)
val TextDim = Color(0xFF93A1B5)

val Green = Color(0xFF00D09C)
val Red = Color(0xFFFF5A5F)
val Amber = Color(0xFFFFB84D)
val Blue = Color(0xFF5B8DEF)
val Purple = Color(0xFF9B7BFF)

@Composable
fun MarketMindTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Green,
            onPrimary = Color(0xFF00110C),
            secondary = Blue,
            background = BgDark,
            onBackground = TextMain,
            surface = BgDark,
            onSurface = TextMain,
            onSurfaceVariant = TextDim,
            surfaceContainer = CardDark,
            surfaceContainerHigh = CardHigh,
            surfaceContainerHighest = CardHigh,
            outline = LineDark,
            outlineVariant = LineDark,
            error = Red,
        ),
        shapes = Shapes(
            small = RoundedCornerShape(10.dp),
            medium = RoundedCornerShape(16.dp),
            large = RoundedCornerShape(22.dp),
        ),
        content = content,
    )
}
