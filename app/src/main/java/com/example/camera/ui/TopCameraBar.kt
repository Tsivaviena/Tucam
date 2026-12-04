package com.example.camera.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AspectRatio
import androidx.compose.material.icons.outlined.FlashAuto
import androidx.compose.material.icons.outlined.FlashOff
import androidx.compose.material.icons.outlined.FlashOn
import androidx.compose.material.icons.outlined.Highlight
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.camera.model.AspectRatioOption
import com.example.camera.model.CameraMode
import com.example.camera.model.CameraUiState
import com.example.camera.model.FlashMode
import com.example.camera.model.HdrMode
import com.example.camera.model.TimerOption
import com.example.ui.theme.LeicaAmber
import com.example.ui.theme.OpticalGray
import com.example.ui.theme.PureWhite
import com.example.ui.theme.RecordingRed
import com.example.ui.theme.TurboEmerald

@Composable
fun TopCameraBar(
  state: CameraUiState,
  onFlashClick: () -> Unit,
  onHdrClick: () -> Unit,
  onTimerClick: () -> Unit,
  onRatioClick: () -> Unit,
  on108MpClick: () -> Unit,
  onSettingsClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val topScrimAlpha = if (state.aspectRatio == AspectRatioOption.FULL_SCREEN) 0.48f else 0.72f

  Column(
    modifier = modifier
      .fillMaxWidth()
      .background(
        Brush.verticalGradient(
          colors = listOf(
            Color.Black.copy(alpha = topScrimAlpha),
            Color.Black.copy(alpha = topScrimAlpha * 0.45f),
            Color.Transparent,
          )
        )
      )
      .statusBarsPadding()
      .padding(horizontal = 10.dp, vertical = 4.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Row(
      modifier = Modifier
        .widthIn(max = 600.dp)
        .fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      IconButton(
        onClick = onFlashClick,
        modifier = Modifier
          .minimumInteractiveComponentSize()
          .testTag("flash_button"),
      ) {
        val (icon, tint) = when (state.flashMode) {
          FlashMode.AUTO -> Icons.Outlined.FlashAuto to PureWhite
          FlashMode.ON -> Icons.Outlined.FlashOn to LeicaAmber
          FlashMode.TORCH -> Icons.Outlined.Highlight to LeicaAmber
          FlashMode.OFF -> Icons.Outlined.FlashOff to OpticalGray
        }
        Icon(
          imageVector = icon,
          contentDescription = stringResource(R.string.cd_flash),
          tint = tint,
          modifier = Modifier.size(21.dp),
        )
      }

      val hdrLabel = when (state.hdrMode) {
        HdrMode.AUTO -> stringResource(R.string.label_hdr_auto)
        HdrMode.ON -> stringResource(R.string.label_hdr_on)
        HdrMode.OFF -> stringResource(R.string.label_hdr_off)
      }
      val hdrColor = when (state.hdrMode) {
        HdrMode.AUTO -> PureWhite
        HdrMode.ON -> LeicaAmber
        HdrMode.OFF -> OpticalGray
      }
      Box(
        modifier = Modifier
          .minimumInteractiveComponentSize()
          .clip(RoundedCornerShape(16.dp))
          .clickable(onClick = onHdrClick)
          .padding(horizontal = 8.dp, vertical = 6.dp)
          .testTag("hdr_button"),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = hdrLabel,
          style = MaterialTheme.typography.labelMedium,
          color = hdrColor,
        )
      }

      Box(
        modifier = Modifier
          .minimumInteractiveComponentSize()
          .clip(RoundedCornerShape(16.dp))
          .clickable(onClick = onTimerClick)
          .padding(horizontal = 8.dp, vertical = 6.dp)
          .testTag("timer_button"),
        contentAlignment = Alignment.Center,
      ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Icon(
            imageVector = Icons.Outlined.Timer,
            contentDescription = stringResource(R.string.cd_timer),
            tint = if (state.timerOption == TimerOption.OFF) PureWhite else LeicaAmber,
            modifier = Modifier.size(20.dp),
          )
          if (state.timerOption != TimerOption.OFF) {
            Spacer(modifier = Modifier.width(3.dp))
            Text(
              text = "${state.timerOption.seconds}s",
              style = MaterialTheme.typography.labelSmall,
              color = LeicaAmber,
            )
          }
        }
      }

      val ratioLabel = when (state.aspectRatio) {
        AspectRatioOption.RATIO_4_3 -> stringResource(R.string.label_ratio_4_3)
        AspectRatioOption.RATIO_16_9 -> stringResource(R.string.label_ratio_16_9)
        AspectRatioOption.FULL_SCREEN -> stringResource(R.string.label_ratio_full)
      }
      Box(
        modifier = Modifier
          .minimumInteractiveComponentSize()
          .clip(RoundedCornerShape(16.dp))
          .clickable(onClick = onRatioClick)
          .padding(horizontal = 8.dp, vertical = 6.dp)
          .testTag("ratio_button"),
        contentAlignment = Alignment.Center,
      ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Icon(
            imageVector = Icons.Outlined.AspectRatio,
            contentDescription = stringResource(R.string.cd_aspect_ratio),
            tint = PureWhite,
            modifier = Modifier.size(18.dp),
          )
          Spacer(modifier = Modifier.width(4.dp))
          Text(
            text = ratioLabel,
            style = MaterialTheme.typography.labelMedium,
            color = PureWhite,
          )
        }
      }

      Box(
        modifier = Modifier
          .minimumInteractiveComponentSize()
          .clip(RoundedCornerShape(14.dp))
          .background(
            if (state.is108MpEnabled) LeicaAmber else Color.White.copy(alpha = 0.14f)
          )
          .clickable(onClick = on108MpClick)
          .padding(horizontal = 10.dp, vertical = 5.dp)
          .testTag("button_108mp"),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = stringResource(R.string.label_108mp),
          style = MaterialTheme.typography.labelSmall,
          color = if (state.is108MpEnabled) Color.Black else PureWhite,
        )
      }

      IconButton(
        onClick = onSettingsClick,
        modifier = Modifier
          .minimumInteractiveComponentSize()
          .testTag("settings_button"),
      ) {
        Icon(
          imageVector = Icons.Outlined.Tune,
          contentDescription = stringResource(R.string.cd_settings),
          tint = PureWhite,
          modifier = Modifier.size(21.dp),
        )
      }
    }

    // Subtle single floating pill for Recording / Status / 108MP Resolution / PRO / Aux Warning
    val showAuxHint = !state.capabilities.auxCamerasVisible &&
      state.selectedLens != com.example.camera.model.TucanaLens.MAIN &&
      state.selectedLens != com.example.camera.model.TucanaLens.SELFIE
    val highResText = if (state.is108MpEnabled) state.capabilities.activeHighResLabel else null

    AnimatedVisibility(
      visible = state.isRecording || state.statusBanner != null || highResText != null ||
        state.mode == CameraMode.PRO || state.mode == CameraMode.PORTRAIT ||
        (state.turboMetrics.libraryLoaded && state.settings.turboEnabled) || showAuxHint,
      enter = fadeIn(),
      exit = fadeOut(),
    ) {
      when {
        state.isRecording -> {
          val mins = state.recordingElapsedSec / 60L
          val secs = state.recordingElapsedSec % 60L
          Row(
            modifier = Modifier
              .padding(top = 4.dp)
              .clip(RoundedCornerShape(16.dp))
              .background(RecordingRed.copy(alpha = 0.9f))
              .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Box(
              modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(PureWhite)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
              text = "%02d:%02d  •  %s".format(mins, secs, state.settings.videoQuality.label),
              style = MaterialTheme.typography.labelSmall,
              color = PureWhite,
            )
          }
        }
        state.statusBanner != null -> {
          Box(
            modifier = Modifier
              .padding(top = 4.dp)
              .clip(RoundedCornerShape(14.dp))
              .background(Color.Black.copy(alpha = 0.52f))
              .padding(horizontal = 12.dp, vertical = 4.dp),
          ) {
            Text(
              text = state.statusBanner,
              style = MaterialTheme.typography.labelSmall,
              color = LeicaAmber,
            )
          }
        }
        highResText != null -> {
          Box(
            modifier = Modifier
              .padding(top = 4.dp)
              .clip(RoundedCornerShape(14.dp))
              .background(Color.Black.copy(alpha = 0.52f))
              .padding(horizontal = 12.dp, vertical = 4.dp),
          ) {
            Text(
              text = highResText,
              style = MaterialTheme.typography.labelSmall,
              color = LeicaAmber,
            )
          }
        }
        state.mode == CameraMode.PORTRAIT -> {
          val bokehLabel = if (state.capabilities.activeCameraId == "6") {
            "Bokeh Dual-Cam (ID 6) • f/${state.portraitFNumber}"
          } else {
            "Bokeh Live GPU • f/${state.portraitFNumber}"
          }
          Box(
            modifier = Modifier
              .padding(top = 4.dp)
              .clip(RoundedCornerShape(14.dp))
              .background(Color.Black.copy(alpha = 0.52f))
              .padding(horizontal = 12.dp, vertical = 4.dp),
          ) {
            Text(
              text = bokehLabel,
              style = MaterialTheme.typography.labelSmall,
              color = LeicaAmber,
            )
          }
        }
        state.mode == CameraMode.PRO -> {
          val rawText = when {
            !state.selectedLens.supportsRaw -> stringResource(R.string.pro_raw_blocked)
            state.isRawActiveForCurrentShot -> state.settings.proOutputFormat.label
            else -> "JPEG"
          }
          Row(
            modifier = Modifier
              .padding(top = 4.dp)
              .clip(RoundedCornerShape(14.dp))
              .background(Color.Black.copy(alpha = 0.52f))
              .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = "ID ${state.capabilities.activeCameraId}  •  $rawText",
              style = MaterialTheme.typography.labelSmall,
              color = if (state.isRawActiveForCurrentShot) LeicaAmber else PureWhite,
            )
            if (state.turboMetrics.libraryLoaded && state.settings.turboEnabled) {
              Spacer(modifier = Modifier.width(8.dp))
              Text(
                text = "TURBO",
                style = MaterialTheme.typography.labelSmall,
                color = TurboEmerald,
              )
            }
          }
        }
        showAuxHint -> {
          Box(
            modifier = Modifier
              .padding(top = 4.dp)
              .clip(RoundedCornerShape(14.dp))
              .background(Color.Black.copy(alpha = 0.52f))
              .padding(horizontal = 12.dp, vertical = 4.dp),
          ) {
            Text(
              text = "Capteur ID ${state.capabilities.activeCameraId} (Zoom %.1fx • pkg test)"
                .format(state.zoomRatio),
              style = MaterialTheme.typography.labelSmall,
              color = OpticalGray,
            )
          }
        }
        state.turboMetrics.libraryLoaded && state.settings.turboEnabled -> {
          Box(
            modifier = Modifier
              .padding(top = 4.dp)
              .clip(RoundedCornerShape(14.dp))
              .background(Color.Black.copy(alpha = 0.52f))
              .padding(horizontal = 10.dp, vertical = 3.dp),
          ) {
            Text(
              text = "TURBO C++",
              style = MaterialTheme.typography.labelSmall,
              color = TurboEmerald,
            )
          }
        }
      }
    }
  }
}
