package com.example.camera.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BrightnessAuto
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.camera.model.AppThemeMode
import com.example.camera.model.CameraUiState
import com.example.camera.model.ProOutputFormat
import com.example.camera.model.VideoQualityOption

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(
  state: CameraUiState,
  onSelectTheme: (AppThemeMode) -> Unit,
  onSelectProFormat: (ProOutputFormat) -> Unit,
  onSelectVideoQuality: (VideoQualityOption) -> Unit,
  onDismiss: () -> Unit,
) {
  BackHandler(enabled = true, onBack = onDismiss)
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val colors = MaterialTheme.colorScheme

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = colors.surface,
    contentColor = colors.onSurface,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .verticalScroll(rememberScrollState())
        .navigationBarsPadding()
        .padding(horizontal = 20.dp, vertical = 8.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = stringResource(R.string.settings_title),
          style = MaterialTheme.typography.titleLarge,
          color = colors.onSurface,
        )
        IconButton(
          onClick = onDismiss,
          modifier = Modifier
            .minimumInteractiveComponentSize()
            .testTag("settings_close_button"),
        ) {
          Icon(
            imageVector = Icons.Outlined.Close,
            contentDescription = stringResource(R.string.cd_close),
            tint = colors.onSurfaceVariant,
          )
        }
      }

      Spacer(modifier = Modifier.height(14.dp))

      // 1. Apparence / Thème (Clair, Sombre, Système)
      Text(
        text = stringResource(R.string.settings_theme_title),
        style = MaterialTheme.typography.titleMedium,
        color = colors.onSurface,
      )
      Spacer(modifier = Modifier.height(10.dp))
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        AppThemeMode.entries.forEach { mode ->
          val selected = state.settings.themeMode == mode
          val icon = when (mode) {
            AppThemeMode.LIGHT -> Icons.Outlined.LightMode
            AppThemeMode.DARK -> Icons.Outlined.DarkMode
            AppThemeMode.SYSTEM -> Icons.Outlined.BrightnessAuto
          }
          Row(
            modifier = Modifier
              .weight(1f)
              .minimumInteractiveComponentSize()
              .clip(RoundedCornerShape(14.dp))
              .background(if (selected) colors.primaryContainer else colors.surfaceVariant)
              .border(
                width = if (selected) 1.2.dp else 0.6.dp,
                color = if (selected) colors.primary else colors.outline,
                shape = RoundedCornerShape(14.dp),
              )
              .clickable { onSelectTheme(mode) }
              .padding(horizontal = 8.dp, vertical = 12.dp)
              .testTag("settings_theme_${mode.name.lowercase()}"),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Icon(
              imageVector = icon,
              contentDescription = null,
              tint = if (selected) colors.primary else colors.onSurfaceVariant,
              modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
              text = mode.label,
              style = MaterialTheme.typography.labelLarge,
              color = if (selected) colors.primary else colors.onSurface,
            )
          }
        }
      }

      HorizontalDivider(
        modifier = Modifier.padding(vertical = 18.dp),
        color = colors.outline,
      )

      // 2. Sortie d'images (JPEG / RAW DNG / RAW + JPEG)
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
          imageVector = Icons.Outlined.PhotoCamera,
          contentDescription = null,
          tint = colors.primary,
          modifier = Modifier.size(20.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
          text = stringResource(R.string.settings_pro_format_title),
          style = MaterialTheme.typography.titleMedium,
          color = colors.onSurface,
        )
      }
      Spacer(modifier = Modifier.height(10.dp))

      ProOutputFormat.entries.forEach { format ->
        val selected = state.settings.proOutputFormat == format
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) colors.primaryContainer else colors.surfaceVariant)
            .border(
              width = if (selected) 1.2.dp else 0.6.dp,
              color = if (selected) colors.primary else colors.outline,
              shape = RoundedCornerShape(14.dp),
            )
            .clickable { onSelectProFormat(format) }
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag("settings_pro_format_${format.name.lowercase()}"),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(
            imageVector = if (selected) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
            contentDescription = null,
            tint = if (selected) colors.primary else colors.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
          )
          Spacer(modifier = Modifier.width(12.dp))
          Column {
            Text(
              text = format.label,
              style = MaterialTheme.typography.labelLarge,
              color = if (selected) colors.primary else colors.onSurface,
            )
            Text(
              text = format.description,
              style = MaterialTheme.typography.bodyMedium,
              color = colors.onSurfaceVariant,
            )
          }
        }
      }

      HorizontalDivider(
        modifier = Modifier.padding(vertical = 18.dp),
        color = colors.outline,
      )

      // 3. Qualité vidéo
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
          imageVector = Icons.Outlined.Videocam,
          contentDescription = null,
          tint = colors.primary,
          modifier = Modifier.size(20.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
          text = stringResource(R.string.settings_video_title),
          style = MaterialTheme.typography.titleMedium,
          color = colors.onSurface,
        )
      }
      Spacer(modifier = Modifier.height(10.dp))

      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(bottom = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        VideoQualityOption.entries.forEach { option ->
          val selected = state.settings.videoQuality == option
          Box(
            modifier = Modifier
              .weight(1f)
              .minimumInteractiveComponentSize()
              .clip(RoundedCornerShape(14.dp))
              .background(if (selected) colors.primary else colors.surfaceVariant)
              .border(
                width = 0.8.dp,
                color = if (selected) colors.primary else colors.outline,
                shape = RoundedCornerShape(14.dp),
              )
              .clickable { onSelectVideoQuality(option) }
              .padding(vertical = 12.dp, horizontal = 6.dp)
              .testTag("settings_video_${option.name.lowercase()}"),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = option.label,
              style = MaterialTheme.typography.labelMedium,
              color = if (selected) colors.onPrimary else colors.onSurface,
            )
          }
        }
      }
    }
  }
}
