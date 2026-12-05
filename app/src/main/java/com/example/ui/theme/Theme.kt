package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import com.example.camera.model.AppThemeMode

private val TucamDarkColorScheme = darkColorScheme(
  primary = LeicaAmber,
  onPrimary = ObsidianBlack,
  primaryContainer = LeicaAmber.copy(alpha = 0.16f),
  onPrimaryContainer = LeicaAmber,
  secondary = SapphireBlue,
  onSecondary = PureWhite,
  tertiary = TurboEmerald,
  onTertiary = ObsidianBlack,
  background = ObsidianBlack,
  onBackground = PureWhite,
  surface = DeepSlateSurface,
  onSurface = PureWhite,
  surfaceVariant = ElevatedControl,
  onSurfaceVariant = OpticalGray,
  outline = SubtleBorder,
  error = RecordingRed,
  onError = PureWhite,
)

private val TucamLightColorScheme = lightColorScheme(
  primary = LightAmberPrimary,
  onPrimary = PureWhite,
  primaryContainer = LightAmberContainer,
  onPrimaryContainer = InkPrimary,
  secondary = SapphireBlue,
  onSecondary = PureWhite,
  tertiary = TurboEmerald,
  onTertiary = PureWhite,
  background = DaylightBackground,
  onBackground = InkPrimary,
  surface = DaylightSurface,
  onSurface = InkPrimary,
  surfaceVariant = DaylightSurfaceVariant,
  onSurfaceVariant = InkSecondary,
  outline = DaylightBorder,
  error = RecordingRed,
  onError = PureWhite,
)

@Composable
fun TucamTheme(
  themeMode: AppThemeMode = AppThemeMode.SYSTEM,
  content: @Composable () -> Unit,
) {
  val useDarkTheme = when (themeMode) {
    AppThemeMode.LIGHT -> false
    AppThemeMode.DARK -> true
    AppThemeMode.SYSTEM -> isSystemInDarkTheme()
  }

  MaterialTheme(
    colorScheme = if (useDarkTheme) TucamDarkColorScheme else TucamLightColorScheme,
    typography = TucamTypography,
    content = content,
  )
}
