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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.camera.model.CameraUiState
import com.example.camera.model.ProOutputFormat
import com.example.camera.model.VideoQualityOption
import com.example.ui.theme.DeepSlateSurface
import com.example.ui.theme.ElevatedControl
import com.example.ui.theme.LeicaAmber
import com.example.ui.theme.OpticalGray
import com.example.ui.theme.PureWhite
import com.example.ui.theme.SubtleBorder
import com.example.ui.theme.TurboEmerald

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(
  state: CameraUiState,
  onSelectProFormat: (ProOutputFormat) -> Unit,
  onSelectVideoQuality: (VideoQualityOption) -> Unit,
  onToggleGrid: (Boolean) -> Unit,
  onToggleLogicalSat: (Boolean) -> Unit,
  onToggleTurbo: (Boolean) -> Unit,
  onDismiss: () -> Unit,
) {
  BackHandler(enabled = true, onBack = onDismiss)
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = DeepSlateSurface,
    contentColor = PureWhite,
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
          color = PureWhite,
        )
        IconButton(
          onClick = onDismiss,
          modifier = Modifier.testTag("settings_close_button"),
        ) {
          Icon(
            imageVector = Icons.Outlined.Close,
            contentDescription = stringResource(R.string.cd_close),
            tint = OpticalGray,
          )
        }
      }

      Spacer(modifier = Modifier.height(14.dp))

      // PRO Output Format (JPEG / RAW DNG / RAW + JPEG)
      Text(
        text = stringResource(R.string.settings_pro_format_title),
        style = MaterialTheme.typography.titleMedium,
        color = PureWhite,
      )
      Text(
        text = stringResource(R.string.settings_pro_format_desc),
        style = MaterialTheme.typography.bodyMedium,
        color = OpticalGray,
        modifier = Modifier.padding(top = 4.dp, bottom = 10.dp),
      )

      ProOutputFormat.entries.forEach { format ->
        val selected = state.settings.proOutputFormat == format
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) LeicaAmber.copy(alpha = 0.14f) else ElevatedControl)
            .border(
              width = if (selected) 1.dp else 0.5.dp,
              color = if (selected) LeicaAmber else SubtleBorder,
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
            tint = if (selected) LeicaAmber else OpticalGray,
            modifier = Modifier.size(20.dp),
          )
          Spacer(modifier = Modifier.width(12.dp))
          Column {
            Text(
              text = format.label,
              style = MaterialTheme.typography.labelLarge,
              color = if (selected) LeicaAmber else PureWhite,
            )
            Text(
              text = format.description,
              style = MaterialTheme.typography.bodyMedium,
              color = OpticalGray,
            )
          }
        }
      }

      HorizontalDivider(
        modifier = Modifier.padding(vertical = 16.dp),
        color = SubtleBorder,
      )

      // Video Quality
      Text(
        text = stringResource(R.string.settings_video_title),
        style = MaterialTheme.typography.titleMedium,
        color = PureWhite,
      )
      Spacer(modifier = Modifier.height(10.dp))
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        VideoQualityOption.entries.forEach { option ->
          val selected = state.settings.videoQuality == option
          Box(
            modifier = Modifier
              .weight(1f)
              .clip(RoundedCornerShape(12.dp))
              .background(if (selected) LeicaAmber else ElevatedControl)
              .border(0.8.dp, if (selected) LeicaAmber else SubtleBorder, RoundedCornerShape(12.dp))
              .clickable { onSelectVideoQuality(option) }
              .padding(vertical = 10.dp)
              .testTag("settings_video_${option.name.lowercase()}"),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = option.label,
              style = MaterialTheme.typography.labelMedium,
              color = if (selected) DeepSlateSurface else PureWhite,
            )
          }
        }
      }

      HorizontalDivider(
        modifier = Modifier.padding(vertical = 16.dp),
        color = SubtleBorder,
      )

      // Composition Grid Toggle
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = stringResource(R.string.settings_grid_title),
          style = MaterialTheme.typography.titleMedium,
          color = PureWhite,
        )
        Switch(
          checked = state.settings.showGrid,
          onCheckedChange = onToggleGrid,
          modifier = Modifier.testTag("settings_grid_switch"),
          colors = SwitchDefaults.colors(
            checkedThumbColor = DeepSlateSurface,
            checkedTrackColor = LeicaAmber,
          ),
        )
      }

      Spacer(modifier = Modifier.height(12.dp))

      // GCam Direct Sensor vs MIUI SAT Toggle
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
          Text(
            text = stringResource(R.string.settings_sat_title),
            style = MaterialTheme.typography.titleMedium,
            color = PureWhite,
          )
          Text(
            text = stringResource(R.string.settings_sat_desc),
            style = MaterialTheme.typography.bodyMedium,
            color = OpticalGray,
          )
        }
        Switch(
          checked = state.settings.useLogicalSat,
          onCheckedChange = onToggleLogicalSat,
          modifier = Modifier.testTag("settings_sat_switch"),
          colors = SwitchDefaults.colors(
            checkedThumbColor = DeepSlateSurface,
            checkedTrackColor = LeicaAmber,
          ),
        )
      }

      Spacer(modifier = Modifier.height(12.dp))

      // Turbo Mode C++ JNI Toggle & Diagnostics
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
          Text(
            text = stringResource(R.string.settings_turbo_title),
            style = MaterialTheme.typography.titleMedium,
            color = PureWhite,
          )
          Text(
            text = stringResource(R.string.settings_turbo_desc),
            style = MaterialTheme.typography.bodyMedium,
            color = OpticalGray,
          )
        }
        Switch(
          checked = state.settings.turboEnabled,
          onCheckedChange = onToggleTurbo,
          modifier = Modifier.testTag("settings_turbo_switch"),
          colors = SwitchDefaults.colors(
            checkedThumbColor = DeepSlateSurface,
            checkedTrackColor = TurboEmerald,
          ),
        )
      }

      Row(
        modifier = Modifier
          .padding(top = 8.dp)
          .fillMaxWidth()
          .clip(RoundedCornerShape(12.dp))
          .background(ElevatedControl)
          .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Box(
          modifier = Modifier
            .size(9.dp)
            .clip(CircleShape)
            .background(if (state.turboMetrics.libraryLoaded) TurboEmerald else OpticalGray)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
          text = if (state.turboMetrics.libraryLoaded) {
            stringResource(R.string.settings_turbo_loaded)
          } else {
            stringResource(R.string.settings_turbo_missing)
          },
          style = MaterialTheme.typography.labelMedium,
          color = if (state.turboMetrics.libraryLoaded) TurboEmerald else OpticalGray,
        )
      }

      HorizontalDivider(
        modifier = Modifier.padding(vertical = 16.dp),
        color = SubtleBorder,
      )

      // Tucana HAL Diagnostics Card
      Text(
        text = stringResource(R.string.settings_hal_info),
        style = MaterialTheme.typography.titleMedium,
        color = PureWhite,
      )
      Column(
        modifier = Modifier
          .padding(top = 8.dp, bottom = 20.dp)
          .fillMaxWidth()
          .clip(RoundedCornerShape(14.dp))
          .background(ElevatedControl)
          .border(0.6.dp, SubtleBorder, RoundedCornerShape(14.dp))
          .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Text(
          text = if (state.isPrivApp) {
            stringResource(R.string.settings_system_badge_priv)
          } else {
            stringResource(R.string.settings_system_badge_user)
          },
          style = MaterialTheme.typography.labelMedium,
          color = if (state.isPrivApp) TurboEmerald else LeicaAmber,
        )
        val pkgName = LocalContext.current.packageName
        Text(
          text = "Paquet : $pkgName",
          style = MaterialTheme.typography.labelSmall,
          color = OpticalGray,
        )
        Text(
          text = "Caméra active : ID ${state.capabilities.activeCameraId} (${state.selectedLens.shortLabel})",
          style = MaterialTheme.typography.bodyMedium,
          color = PureWhite,
        )
        Text(
          text = "IDs détectés : ${state.capabilities.availableIds.joinToString(", ").ifEmpty { "Aucun" }}",
          style = MaterialTheme.typography.labelSmall,
          color = OpticalGray,
        )
        Text(
          text = "Résolution JPEG active : ${state.capabilities.activeHighResLabel ?: (if (state.capabilities.supports108Mp) "Prêt (27/108 MP)" else "Standard")}",
          style = MaterialTheme.typography.labelSmall,
          color = OpticalGray,
        )
      }
    }
  }
}
