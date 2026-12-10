package com.example.camera.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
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
import androidx.compose.material.icons.outlined.HighQuality
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Photo
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Tune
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
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.camera.model.AppThemeMode
import com.example.camera.model.CameraUiState
import com.example.camera.model.ProOutputFormat
import com.example.camera.model.VideoQualityOption
import com.example.ui.theme.SapphireBlue
import com.example.ui.theme.TurboEmerald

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

  // Solid opaque MIUI / HyperOS style sheet (explicitly zero glass/blur transparency)
  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = colors.background,
    contentColor = colors.onBackground,
    dragHandle = {
      Box(
        modifier = Modifier
          .padding(top = 12.dp, bottom = 6.dp)
          .width(40.dp)
          .height(4.dp)
          .clip(CircleShape)
          .background(colors.outline),
      )
    },
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .widthIn(max = 580.dp)
        .align(Alignment.CenterHorizontally)
        .verticalScroll(rememberScrollState())
        .navigationBarsPadding()
        .padding(horizontal = 20.dp, vertical = 6.dp),
    ) {
      // Header
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(bottom = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = stringResource(R.string.settings_title),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = colors.onBackground,
          )
          Spacer(modifier = Modifier.height(6.dp))
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Text(
              text = stringResource(R.string.settings_subtitle),
              style = MaterialTheme.typography.labelMedium,
              color = colors.onSurfaceVariant,
            )
            val engineReady = state.nativeLoadedCount >= state.nativeTotalCount
            val badgeBg = if (engineReady) TurboEmerald.copy(alpha = 0.16f) else colors.primaryContainer
            val badgeFg = if (engineReady) TurboEmerald else colors.primary
            Row(
              modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(badgeBg)
                .padding(horizontal = 8.dp, vertical = 3.dp)
                .testTag("settings_native_status_pill"),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Icon(
                imageVector = Icons.Outlined.Memory,
                contentDescription = null,
                tint = badgeFg,
                modifier = Modifier.size(13.dp),
              )
              Spacer(modifier = Modifier.width(4.dp))
              Text(
                text = "${state.nativeLoadedCount}/${state.nativeTotalCount} moteurs C++",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = badgeFg,
              )
            }
          }
        }

        IconButton(
          onClick = onDismiss,
          modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(CircleShape)
            .background(colors.surfaceVariant)
            .testTag("settings_close_button"),
        ) {
          Icon(
            imageVector = Icons.Outlined.Close,
            contentDescription = stringResource(R.string.cd_close),
            tint = colors.onSurface,
            modifier = Modifier.size(20.dp),
          )
        }
      }

      // Section 1: Apparence (Opaque HyperOS card + Segmented Pill)
      GroupSectionLabel(text = stringResource(R.string.settings_section_appearance))
      GroupedOpaqueCard {
        Column(modifier = Modifier.padding(16.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            SquircleIconBadge(
              icon = Icons.Outlined.Palette,
              accent = SapphireBlue,
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = stringResource(R.string.settings_theme_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
              )
              Text(
                text = state.settings.themeMode.label,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
              )
            }
          }

          Spacer(modifier = Modifier.height(14.dp))

          Row(
            modifier = Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(16.dp))
              .background(colors.surfaceVariant)
              .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            AppThemeMode.entries.forEach { mode ->
              val selected = state.settings.themeMode == mode
              val bgColor by animateColorAsState(
                targetValue = if (selected) colors.primaryContainer else Color.Transparent,
                animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                label = "theme_pill_bg",
              )
              val borderColor by animateColorAsState(
                targetValue = if (selected) colors.primary else Color.Transparent,
                animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                label = "theme_pill_border",
              )
              val icon = when (mode) {
                AppThemeMode.LIGHT -> Icons.Outlined.LightMode
                AppThemeMode.DARK -> Icons.Outlined.DarkMode
                AppThemeMode.SYSTEM -> Icons.Outlined.BrightnessAuto
              }
              Row(
                modifier = Modifier
                  .weight(1f)
                  .minimumInteractiveComponentSize()
                  .clip(RoundedCornerShape(12.dp))
                  .background(bgColor)
                  .border(1.dp, borderColor, RoundedCornerShape(12.dp))
                  .clickable { onSelectTheme(mode) }
                  .padding(horizontal = 6.dp, vertical = 10.dp)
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
        }
      }

      Spacer(modifier = Modifier.height(20.dp))

      // Section 2: Sortie Photo PRO (Opaque HyperOS grouped radio list)
      GroupSectionLabel(text = stringResource(R.string.settings_section_photo))
      GroupedOpaqueCard {
        ProOutputFormat.entries.forEachIndexed { index, format ->
          val selected = state.settings.proOutputFormat == format
          val (badgeIcon, badgeColor) = when (format) {
            ProOutputFormat.JPEG -> Icons.Outlined.Photo to SapphireBlue
            ProOutputFormat.RAW_DNG -> Icons.Outlined.Tune to colors.primary
            ProOutputFormat.RAW_AND_JPEG -> Icons.Outlined.Layers to TurboEmerald
          }
          GroupedOptionRow(
            icon = badgeIcon,
            badgeColor = badgeColor,
            title = format.label,
            subtitle = format.description,
            selected = selected,
            tagPill = null,
            onClick = { onSelectProFormat(format) },
            modifier = Modifier.testTag("settings_pro_format_${format.name.lowercase()}"),
          )
          if (index < ProOutputFormat.entries.lastIndex) {
            HorizontalDivider(
              modifier = Modifier.padding(start = 60.dp, end = 16.dp),
              thickness = 0.7.dp,
              color = colors.outline.copy(alpha = 0.45f),
            )
          }
        }
      }

      Spacer(modifier = Modifier.height(20.dp))

      // Section 3: Qualité Vidéo (Opaque HyperOS grouped rows with definition pill)
      GroupSectionLabel(text = stringResource(R.string.settings_section_video))
      GroupedOpaqueCard {
        VideoQualityOption.entries.forEachIndexed { index, option ->
          val selected = state.settings.videoQuality == option
          val (icon, badgeColor, resBadge) = when (option) {
            VideoQualityOption.FHD_1080P_30 -> Triple(Icons.Outlined.Videocam, SapphireBlue, "FHD")
            VideoQualityOption.FHD_1080P_60 -> Triple(Icons.Outlined.Speed, TurboEmerald, "60 FPS")
            VideoQualityOption.UHD_4K_30 -> Triple(Icons.Outlined.HighQuality, colors.primary, "4K UHD")
          }
          GroupedOptionRow(
            icon = icon,
            badgeColor = badgeColor,
            title = option.label,
            subtitle = option.detailLabel,
            selected = selected,
            tagPill = resBadge,
            onClick = { onSelectVideoQuality(option) },
            modifier = Modifier.testTag("settings_video_${option.name.lowercase()}"),
          )
          if (index < VideoQualityOption.entries.lastIndex) {
            HorizontalDivider(
              modifier = Modifier.padding(start = 60.dp, end = 16.dp),
              thickness = 0.7.dp,
              color = colors.outline.copy(alpha = 0.45f),
            )
          }
        }
      }

      Spacer(modifier = Modifier.height(28.dp))
    }
  }
}

@Composable
private fun GroupSectionLabel(text: String) {
  Text(
    text = text.uppercase(),
    style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.8.sp),
    fontWeight = FontWeight.SemiBold,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(start = 10.dp, bottom = 8.dp),
  )
}

@Composable
private fun GroupedOpaqueCard(
  content: @Composable () -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(22.dp))
      .background(colors.surface)
      .border(0.8.dp, colors.outline, RoundedCornerShape(22.dp)),
  ) {
    content()
  }
}

@Composable
private fun SquircleIconBadge(
  icon: ImageVector,
  accent: Color,
) {
  Box(
    modifier = Modifier
      .size(34.dp)
      .clip(RoundedCornerShape(10.dp))
      .background(accent.copy(alpha = 0.16f)),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      tint = accent,
      modifier = Modifier.size(19.dp),
    )
  }
}

@Composable
private fun GroupedOptionRow(
  icon: ImageVector,
  badgeColor: Color,
  title: String,
  subtitle: String,
  selected: Boolean,
  tagPill: String?,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val rowBg by animateColorAsState(
    targetValue = if (selected) colors.primaryContainer.copy(alpha = 0.48f) else colors.surface,
    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
    label = "row_bg",
  )

  Row(
    modifier = modifier
      .fillMaxWidth()
      .minimumInteractiveComponentSize()
      .background(rowBg)
      .clickable(onClick = onClick)
      .padding(horizontal = 16.dp, vertical = 14.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    SquircleIconBadge(icon = icon, accent = badgeColor)
    Spacer(modifier = Modifier.width(12.dp))

    Column(modifier = Modifier.weight(1f)) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(
          text = title,
          style = MaterialTheme.typography.titleMedium,
          fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
          color = if (selected) colors.primary else colors.onSurface,
        )
        if (tagPill != null) {
          Box(
            modifier = Modifier
              .clip(RoundedCornerShape(7.dp))
              .background(
                if (selected) colors.primary.copy(alpha = 0.2f) else colors.surfaceVariant
              )
              .padding(horizontal = 7.dp, vertical = 2.dp),
          ) {
            Text(
              text = tagPill,
              style = MaterialTheme.typography.labelSmall,
              fontWeight = FontWeight.SemiBold,
              color = if (selected) colors.primary else colors.onSurfaceVariant,
            )
          }
        }
      }
      Spacer(modifier = Modifier.height(2.dp))
      Text(
        text = subtitle,
        style = MaterialTheme.typography.bodyMedium,
        color = colors.onSurfaceVariant,
      )
    }

    Spacer(modifier = Modifier.width(12.dp))

    Box(
      modifier = Modifier
        .size(22.dp)
        .clip(CircleShape)
        .background(if (selected) colors.primary else colors.surfaceVariant)
        .border(
          width = if (selected) 0.dp else 1.dp,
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
