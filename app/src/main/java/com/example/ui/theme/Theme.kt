package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val VrArenaColorScheme =
  darkColorScheme(
    primary = NeonCyan,
    onPrimary = ArenaVoid,
    secondary = NeonCrimson,
    onSecondary = TextPrimary,
    tertiary = ChampionshipGold,
    background = ArenaVoid,
    onBackground = TextPrimary,
    surface = ArenaDeepNavy,
    onSurface = TextPrimary,
    surfaceVariant = ArenaPanelBg,
    onSurfaceVariant = TextSecondary,
    outline = ArenaPanelBorder
  )

@Composable
fun VrBoxerTheme(
  content: @Composable () -> Unit,
) {
  MaterialTheme(
    colorScheme = VrArenaColorScheme,
    typography = Typography,
    content = content
  )
}
