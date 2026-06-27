package com.example.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val DarkColorScheme =
  darkColorScheme(
    primary = LimeCardBg,
    secondary = MintBgEnd,
    tertiary = SoftGold,
    background = DarkGreenText,
    surface = ForestGreen,
    onPrimary = DarkGreenText,
    onSecondary = DarkGreenText,
    onBackground = MintBgStart,
    onSurface = MintBgStart
  )

private val LightColorScheme =
  lightColorScheme(
    primary = ForestGreen,
    secondary = ForestGreenLight,
    tertiary = SoftGold,
    background = MintBgStart,
    surface = WhiteCardBg,
    onPrimary = Color.White,
    onSecondary = Color.White,
    onBackground = DarkGreenText,
    onSurface = DarkGreenText,
  )

@Composable
fun MyApplicationTheme(
  darkTheme: Boolean = isSystemInDarkTheme(),
  // Disabling dynamic colors to enforce the specific branding of this app
  dynamicColor: Boolean = false,
  content: @Composable () -> Unit,
) {
  val colorScheme =
    when {
      darkTheme -> DarkColorScheme
      else -> LightColorScheme
    }

  MaterialTheme(colorScheme = colorScheme, typography = Typography, content = content)
}
