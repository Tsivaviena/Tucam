package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val TucamDarkColorScheme = darkColorScheme(
  primary = LeicaAmber,
  onPrimary = ObsidianBlack,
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

@Composable
fun TucamTheme(content: @Composable () -> Unit) {
  MaterialTheme(
    colorScheme = TucamDarkColorScheme,
    typography = TucamTypography,
    content = content,
  )
}
