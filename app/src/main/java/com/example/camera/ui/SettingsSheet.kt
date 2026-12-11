package com.example.camera.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.HighQuality
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Photo
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Share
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.BuildConfig
import com.example.R
import com.example.camera.model.AppThemeMode
import com.example.camera.model.CameraUiState
import com.example.camera.model.ProOutputFormat
import com.example.camera.model.VideoQualityOption

private data class SettingsPalette(
  val sheetBg: Color,
  val cardSurface: Color,
  val controlWell: Color,
  val activeSegment: Color,
  val primaryInk: Color,
  val secondaryInk: Color,
  val hairline: Color,
  val checkFill: Color,
  val checkGlyph: Color,
  val subtleSage: Color,
)

@Composable
private fun rememberSettingsPalette(themeMode: AppThemeMode): SettingsPalette {
  val isDark = when (themeMode) {
    AppThemeMode.DARK -> true
    AppThemeMode.LIGHT -> false
    AppThemeMode.SYSTEM -> isSystemInDarkTheme()
  }
  return if (isDark) {
    SettingsPalette(
      sheetBg = Color(0xFF0D0E12),
      cardSurface = Color(0xFF17181D),
      controlWell = Color(0xFF22242C),
      activeSegment = Color(0xFF333642),
      primaryInk = Color(0xFFF3F4F6),
      secondaryInk = Color(0xFF9398A4),
      hairline = Color(0x1CFFFFFF),
      checkFill = Color(0xFFF3F4F6),
      checkGlyph = Color(0xFF111216),
      subtleSage = Color(0xFF6B9E82),
    )
  } else {
    SettingsPalette(
      sheetBg = Color(0xFFF2F2F7),
      cardSurface = Color(0xFFFFFFFF),
      controlWell = Color(0xFFE7E9EF),
      activeSegment = Color(0xFFFFFFFF),
      primaryInk = Color(0xFF14161B),
      secondaryInk = Color(0xFF686D78),
      hairline = Color(0x14000000),
      checkFill = Color(0xFF1C1F26),
      checkGlyph = Color(0xFFFFFFFF),
      subtleSage = Color(0xFF4C7F63),
    )
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(
  state: CameraUiState,
  onSelectTheme: (AppThemeMode) -> Unit,
  onSelectProFormat: (ProOutputFormat) -> Unit,
  onSelectVideoQuality: (VideoQualityOption) -> Unit,
  onRunHalAudit: () -> Unit,
  onExportHalLog: () -> Unit,
  onShareHalLog: () -> Unit,
  onRequestAllFilesAccess: () -> Unit,
  onDismiss: () -> Unit,
) {
  BackHandler(enabled = true, onBack = onDismiss)
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val palette = rememberSettingsPalette(state.settings.themeMode)

  // Calm monochrome editorial HyperOS / iOS Camera style (solid opaque cards, zero loud colors)
  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = palette.sheetBg,
    contentColor = palette.primaryInk,
    dragHandle = {
      Box(
        modifier = Modifier
          .padding(top = 12.dp, bottom = 6.dp)
          .width(38.dp)
          .height(4.dp)
          .clip(CircleShape)
          .background(palette.hairline),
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
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(bottom = 16.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = stringResource(R.string.settings_title),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = palette.primaryInk,
          )
          Spacer(modifier = Modifier.height(6.dp))
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Text(
              text = "${stringResource(R.string.settings_subtitle)} v${BuildConfig.VERSION_NAME}",
              style = MaterialTheme.typography.labelMedium,
              color = palette.secondaryInk,
            )
            val sensorCount = state.capabilities.availableIds.size
            Row(
              modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(palette.controlWell)
                .padding(horizontal = 8.dp, vertical = 3.dp)
                .testTag("settings_kotlin_status_pill"),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Box(
                modifier = Modifier
                  .size(6.dp)
                  .clip(CircleShape)
                  .background(palette.subtleSage),
              )
              Spacer(modifier = Modifier.width(5.dp))
              Icon(
                imageVector = Icons.Outlined.Memory,
                contentDescription = null,
                tint = palette.secondaryInk,
                modifier = Modifier.size(12.dp),
              )
              Spacer(modifier = Modifier.width(4.dp))
              Text(
                text = if (sensorCount > 0) {
                  "${stringResource(R.string.settings_kotlin_badge)} · $sensorCount IDs"
                } else {
                  stringResource(R.string.settings_kotlin_badge)
                },
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = palette.secondaryInk,
              )
            }
          }
        }

        IconButton(
          onClick = onDismiss,
          modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(CircleShape)
            .background(palette.controlWell)
            .testTag("settings_close_button"),
        ) {
          Icon(
            imageVector = Icons.Outlined.Close,
            contentDescription = stringResource(R.string.cd_close),
            tint = palette.primaryInk,
            modifier = Modifier.size(19.dp),
          )
        }
      }

      GroupSectionLabel(text = stringResource(R.string.settings_section_appearance), palette = palette)
      GroupedOpaqueCard(palette = palette) {
        Column(modifier = Modifier.padding(16.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            NeutralIconTile(
              icon = Icons.Outlined.Palette,
              active = true,
              palette = palette,
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = stringResource(R.string.settings_theme_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = palette.primaryInk,
              )
              Text(
                text = state.settings.themeMode.label,
                style = MaterialTheme.typography.bodyMedium,
                color = palette.secondaryInk,
              )
            }
          }

          Spacer(modifier = Modifier.height(14.dp))

          Row(
            modifier = Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(14.dp))
              .background(palette.controlWell)
              .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            AppThemeMode.entries.forEach { mode ->
              val selected = state.settings.themeMode == mode
              val segBg by animateColorAsState(
                targetValue = if (selected) palette.activeSegment else Color.Transparent,
                animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                label = "theme_seg_bg",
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
                  .clip(RoundedCornerShape(10.dp))
                  .background(segBg)
                  .clickable { onSelectTheme(mode) }
                  .padding(horizontal = 6.dp, vertical = 10.dp)
                  .testTag("settings_theme_${mode.name.lowercase()}"),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Icon(
                  imageVector = icon,
                  contentDescription = null,
                  tint = if (selected) palette.primaryInk else palette.secondaryInk,
                  modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                  text = mode.label,
                  style = MaterialTheme.typography.labelLarge,
                  fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                  color = if (selected) palette.primaryInk else palette.secondaryInk,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
            }
          }
        }
      }

      Spacer(modifier = Modifier.height(20.dp))

      GroupSectionLabel(text = stringResource(R.string.settings_section_photo), palette = palette)
      GroupedOpaqueCard(palette = palette) {
        ProOutputFormat.entries.forEachIndexed { index, format ->
          val selected = state.settings.proOutputFormat == format
          val icon = when (format) {
            ProOutputFormat.JPEG -> Icons.Outlined.Photo
            ProOutputFormat.RAW_DNG -> Icons.Outlined.Tune
            ProOutputFormat.RAW_AND_JPEG -> Icons.Outlined.Layers
          }
          GroupedOptionRow(
            icon = icon,
            title = format.label,
            subtitle = format.description,
            selected = selected,
            tagPill = null,
            palette = palette,
            onClick = { onSelectProFormat(format) },
            modifier = Modifier.testTag("settings_pro_format_${format.name.lowercase()}"),
          )
          if (index < ProOutputFormat.entries.lastIndex) {
            HorizontalDivider(
              modifier = Modifier.padding(start = 60.dp, end = 16.dp),
              thickness = 0.7.dp,
              color = palette.hairline,
            )
          }
        }
      }

      Spacer(modifier = Modifier.height(20.dp))

      GroupSectionLabel(text = stringResource(R.string.settings_section_video), palette = palette)
      GroupedOpaqueCard(palette = palette) {
        VideoQualityOption.entries.forEachIndexed { index, option ->
          val selected = state.settings.videoQuality == option
          val (icon, resBadge) = when (option) {
            VideoQualityOption.FHD_1080P_30 -> Icons.Outlined.Videocam to "FHD"
            VideoQualityOption.FHD_1080P_60 -> Icons.Outlined.Speed to "60 FPS"
            VideoQualityOption.UHD_4K_30 -> Icons.Outlined.HighQuality to "4K UHD"
          }
          GroupedOptionRow(
            icon = icon,
            title = option.label,
            subtitle = option.detailLabel,
            selected = selected,
            tagPill = resBadge,
            palette = palette,
            onClick = { onSelectVideoQuality(option) },
            modifier = Modifier.testTag("settings_video_${option.name.lowercase()}"),
          )
          if (index < VideoQualityOption.entries.lastIndex) {
            HorizontalDivider(
              modifier = Modifier.padding(start = 60.dp, end = 16.dp),
              thickness = 0.7.dp,
              color = palette.hairline,
            )
          }
        }
      }

      Spacer(modifier = Modifier.height(20.dp))

      GroupSectionLabel(text = stringResource(R.string.settings_section_diagnostics), palette = palette)
      GroupedOpaqueCard(palette = palette) {
        val logStatus = state.halLogStatus
        val logSubtitle = buildString {
          append(logStatus.activeDirectory)
          if (logStatus.activeFileName.isNotBlank()) {
            append("/")
            append(logStatus.activeFileName)
          }
          if (logStatus.discoveredIdsSummary.isNotBlank()) {
            append("\n")
            append(logStatus.discoveredIdsSummary)
          }
        }

        GroupedActionRow(
          icon = Icons.Outlined.Description,
          title = if (logStatus.isMirrorFallback) {
            stringResource(R.string.settings_hal_storage_grant_title)
          } else {
            stringResource(R.string.settings_hal_storage_active_title)
          },
          subtitle = if (logStatus.isMirrorFallback) {
            "${stringResource(R.string.settings_hal_storage_grant_subtitle)}\n$logSubtitle"
          } else {
            logSubtitle
          },
          trailingBadge = if (logStatus.isMirrorFallback) "Autoriser" else "Actif",
          trailingIcon = Icons.Outlined.FolderOpen,
          isPositive = !logStatus.isMirrorFallback,
          palette = palette,
          onClick = if (logStatus.isMirrorFallback) onRequestAllFilesAccess else onRunHalAudit,
          modifier = Modifier.testTag("settings_hal_storage_row"),
        )

        HorizontalDivider(
          modifier = Modifier.padding(start = 60.dp, end = 16.dp),
          thickness = 0.7.dp,
          color = palette.hairline,
        )

        GroupedActionRow(
          icon = Icons.Outlined.Refresh,
          title = stringResource(R.string.settings_hal_audit_title),
          subtitle = stringResource(R.string.settings_hal_audit_subtitle),
          trailingBadge = logStatus.lastAuditTime ?: "Audit",
          trailingIcon = null,
          isPositive = false,
          palette = palette,
          onClick = onRunHalAudit,
          modifier = Modifier.testTag("settings_rerun_hal_audit"),
        )

        HorizontalDivider(
          modifier = Modifier.padding(start = 60.dp, end = 16.dp),
          thickness = 0.7.dp,
          color = palette.hairline,
        )

        GroupedActionRow(
          icon = Icons.Outlined.Download,
          title = stringResource(R.string.settings_hal_export_title),
          subtitle = stringResource(R.string.settings_hal_export_subtitle),
          trailingBadge = "Exporter",
          trailingIcon = null,
          isPositive = true,
          palette = palette,
          onClick = onExportHalLog,
          modifier = Modifier.testTag("settings_export_hal_log"),
        )

        HorizontalDivider(
          modifier = Modifier.padding(start = 60.dp, end = 16.dp),
          thickness = 0.7.dp,
          color = palette.hairline,
        )

        GroupedActionRow(
          icon = Icons.Outlined.Share,
          title = stringResource(R.string.settings_hal_share_title),
          subtitle = stringResource(R.string.settings_hal_share_subtitle),
          trailingBadge = "Partager",
          trailingIcon = null,
          isPositive = false,
          palette = palette,
          onClick = onShareHalLog,
          modifier = Modifier.testTag("settings_share_hal_log"),
        )

        if (logStatus.previewSnippet.isNotBlank()) {
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .padding(start = 16.dp, end = 16.dp, bottom = 14.dp, top = 4.dp)
              .clip(RoundedCornerShape(12.dp))
              .background(palette.controlWell)
              .padding(12.dp)
              .testTag("settings_hal_live_preview"),
          ) {
            Text(
              text = logStatus.previewSnippet,
              style = MaterialTheme.typography.bodySmall.copy(
                fontFamily = FontFamily.Monospace,
                fontSize = 10.sp,
                lineHeight = 14.sp,
              ),
              color = palette.secondaryInk,
            )
          }
        }
      }

      Spacer(modifier = Modifier.height(28.dp))
    }
  }
}

@Composable
private fun GroupSectionLabel(text: String, palette: SettingsPalette) {
  Text(
    text = text.uppercase(),
    style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.8.sp),
    fontWeight = FontWeight.SemiBold,
    color = palette.secondaryInk,
    modifier = Modifier.padding(start = 10.dp, bottom = 8.dp),
  )
}

@Composable
private fun GroupedOpaqueCard(
  palette: SettingsPalette,
  content: @Composable () -> Unit,
) {
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(20.dp))
      .background(palette.cardSurface)
      .border(0.7.dp, palette.hairline, RoundedCornerShape(20.dp)),
  ) {
    content()
  }
}

@Composable
private fun NeutralIconTile(
  icon: ImageVector,
  active: Boolean,
  palette: SettingsPalette,
) {
  Box(
    modifier = Modifier
      .size(34.dp)
      .clip(RoundedCornerShape(10.dp))
      .background(palette.controlWell),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      tint = if (active) palette.primaryInk else palette.secondaryInk,
      modifier = Modifier.size(18.dp),
    )
  }
}

@Composable
private fun GroupedOptionRow(
  icon: ImageVector,
  title: String,
  subtitle: String,
  selected: Boolean,
  tagPill: String?,
  palette: SettingsPalette,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier = modifier
      .fillMaxWidth()
      .minimumInteractiveComponentSize()
      .background(palette.cardSurface)
      .clickable(onClick = onClick)
      .padding(horizontal = 16.dp, vertical = 14.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    NeutralIconTile(icon = icon, active = selected, palette = palette)
    Spacer(modifier = Modifier.width(12.dp))

    Column(modifier = Modifier.weight(1f)) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(
          text = title,
          style = MaterialTheme.typography.titleMedium,
          fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
          color = palette.primaryInk,
        )
        if (tagPill != null) {
          Box(
            modifier = Modifier
              .clip(RoundedCornerShape(6.dp))
              .background(palette.controlWell)
              .padding(horizontal = 7.dp, vertical = 2.dp),
          ) {
            Text(
              text = tagPill,
              style = MaterialTheme.typography.labelSmall,
              fontWeight = FontWeight.Medium,
              color = if (selected) palette.primaryInk else palette.secondaryInk,
            )
          }
        }
      }
      Spacer(modifier = Modifier.height(2.dp))
      Text(
        text = subtitle,
        style = MaterialTheme.typography.bodyMedium,
        color = palette.secondaryInk,
      )
    }

    Spacer(modifier = Modifier.width(12.dp))

    Box(
      modifier = Modifier
        .size(22.dp)
        .clip(CircleShape)
        .background(if (selected) palette.checkFill else palette.controlWell)
        .border(
          width = if (selected) 0.dp else 0.8.dp,
          color = if (selected) palette.checkFill else palette.hairline,
          shape = CircleShape,
        ),
      contentAlignment = Alignment.Center,
    ) {
      if (selected) {
        Icon(
          imageVector = Icons.Outlined.Check,
          contentDescription = null,
          tint = palette.checkGlyph,
          modifier = Modifier.size(14.dp),
        )
      }
    }
  }
}

@Composable
private fun GroupedActionRow(
  icon: ImageVector,
  title: String,
  subtitle: String,
  trailingBadge: String,
  trailingIcon: ImageVector?,
  isPositive: Boolean,
  palette: SettingsPalette,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier = modifier
      .fillMaxWidth()
      .minimumInteractiveComponentSize()
      .background(palette.cardSurface)
      .clickable(onClick = onClick)
      .padding(horizontal = 16.dp, vertical = 14.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    NeutralIconTile(icon = icon, active = true, palette = palette)
    Spacer(modifier = Modifier.width(12.dp))

    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Medium,
        color = palette.primaryInk,
      )
      Spacer(modifier = Modifier.height(2.dp))
      Text(
        text = subtitle,
        style = MaterialTheme.typography.bodySmall,
        color = palette.secondaryInk,
      )
    }

    Spacer(modifier = Modifier.width(10.dp))

    Row(
      modifier = Modifier
        .clip(RoundedCornerShape(8.dp))
        .background(palette.controlWell)
        .padding(horizontal = 9.dp, vertical = 5.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      if (isPositive) {
        Box(
          modifier = Modifier
            .size(6.dp)
            .clip(CircleShape)
            .background(palette.subtleSage),
        )
      }
      if (trailingIcon != null) {
        Icon(
          imageVector = trailingIcon,
          contentDescription = null,
          tint = palette.primaryInk,
          modifier = Modifier.size(13.dp),
        )
      }
      Text(
        text = trailingBadge,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Medium,
        color = palette.primaryInk,
      )
    }
  }
}
