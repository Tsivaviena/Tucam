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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BrightnessAuto
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
    dragHandle = {
      Box(
        modifier = Modifier
          .padding(top = 12.dp, bottom = 4.dp)
          .width(36.dp)
          .height(4.dp)
          .clip(CircleShape)
          .background(colors.outline),
      )
    },
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .widthIn(max = 560.dp)
        .align(Alignment.CenterHorizontally)
        .verticalScroll(rememberScrollState())
        .navigationBarsPadding()
        .padding(horizontal = 24.dp, vertical = 8.dp),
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

      Spacer(modifier = Modifier.height(16.dp))

      // 1. Thème de l'interface (Clair / Sombre / Système)
      SectionHeader(
        title = stringResource(R.string.settings_theme_title),
        icon = Icons.Outlined.BrightnessAuto,
      )
      Spacer(modifier = Modifier.height(10.dp))
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(18.dp))
          .background(colors.surfaceVariant)
          .border(0.8.dp, colors.outline, RoundedCornerShape(18.dp))
          .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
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
                width = if (selected) 1.dp else 0.dp,
                color = if (selected) colors.primary else colors.surfaceVariant,
                shape = RoundedCornerShape(14.dp),
              )
              .clickable { onSelectTheme(mode) }
              .padding(horizontal = 8.dp, vertical = 10.dp)
              .testTag("settings_theme_${mode.name.lowercase()}"),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Icon(
              imageVector = icon,
              contentDescription = null,
              tint = if (selected) colors.primary else colors.onSurfaceVariant,
              modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
              text = mode.label,
              style = MaterialTheme.typography.labelLarge,
              fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
              color = if (selected) colors.primary else colors.onSurfaceVariant,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }

      Spacer(modifier = Modifier.height(24.dp))

      // 2. Sortie d'images (JPEG / RAW / RAW + JPEG)
      SectionHeader(
        title = stringResource(R.string.settings_pro_format_title),
        icon = Icons.Outlined.PhotoCamera,
      )
      Spacer(modifier = Modifier.height(10.dp))

      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ProOutputFormat.entries.forEach { format ->
          val selected = state.settings.proOutputFormat == format
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .minimumInteractiveComponentSize()
              .clip(RoundedCornerShape(16.dp))
              .background(if (selected) colors.primaryContainer else colors.surfaceVariant)
              .border(
                width = if (selected) 1.2.dp else 0.7.dp,
                color = if (selected) colors.primary else colors.outline,
                shape = RoundedCornerShape(16.dp),
              )
              .clickable { onSelectProFormat(format) }
              .padding(horizontal = 16.dp, vertical = 12.dp)
              .testTag("settings_pro_format_${format.name.lowercase()}"),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = format.label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) colors.primary else colors.onSurface,
              )
              Spacer(modifier = Modifier.height(2.dp))
              Text(
                text = format.description,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
              )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Box(
              modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(if (selected) colors.primary else colors.surface)
                .border(
                  width = if (selected) 0.dp else 1.2.dp,
                  color = if (selected) colors.primary else colors.outline,
                  shape = CircleShape,
                ),
              contentAlignment = Alignment.Center,
            ) {
              if (selected) {
                Icon(
                  imageVector = Icons.Outlined.Check,
                  contentDescription = null,
                  tint = colors.onPrimary,
                  modifier = Modifier.size(14.dp),
                )
              }
            }
          }
        }
      }

      Spacer(modifier = Modifier.height(24.dp))

      // 3. Qualité vidéo (1080p 30 / 1080p 60 / 4K 30)
      SectionHeader(
        title = stringResource(R.string.settings_video_title),
        icon = Icons.Outlined.Videocam,
      )
      Spacer(modifier = Modifier.height(10.dp))

      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        VideoQualityOption.entries.forEach { option ->
          val selected = state.settings.videoQuality == option
          Column(
            modifier = Modifier
              .weight(1f)
              .minimumInteractiveComponentSize()
              .clip(RoundedCornerShape(16.dp))
              .background(if (selected) colors.primary else colors.surfaceVariant)
              .border(
                width = 0.8.dp,
                color = if (selected) colors.primary else colors.outline,
                shape = RoundedCornerShape(16.dp),
              )
              .clickable { onSelectVideoQuality(option) }
              .padding(vertical = 12.dp, horizontal = 8.dp)
              .testTag("settings_video_${option.name.lowercase()}"),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
          ) {
            Text(
              text = option.label,
              style = MaterialTheme.typography.labelLarge,
              fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
              color = if (selected) colors.onPrimary else colors.onSurface,
              maxLines = 1,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
              text = option.detailLabel,
              style = MaterialTheme.typography.labelSmall,
              color = if (selected) colors.onPrimary.copy(alpha = 0.85f) else colors.onSurfaceVariant,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun SectionHeader(
  title: String,
  icon: androidx.compose.ui.graphics.vector.ImageVector,
) {
  val colors = MaterialTheme.colorScheme
  Row(verticalAlignment = Alignment.CenterVertically) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      tint = colors.primary,
      modifier = Modifier.size(18.dp),
    )
    Spacer(modifier = Modifier.width(8.dp))
    Text(
      text = title,
      style = MaterialTheme.typography.titleMedium,
      color = colors.onSurface,
    )
  }
}
