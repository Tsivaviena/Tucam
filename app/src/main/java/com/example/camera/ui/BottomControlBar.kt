package com.example.camera.ui

import android.net.Uri
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.camera.model.CameraMode
import com.example.ui.theme.GlassChip
import com.example.ui.theme.LeicaAmber
import com.example.ui.theme.OpticalGray
import com.example.ui.theme.PureWhite
import com.example.ui.theme.RecordingRed
import com.example.ui.theme.SubtleBorder

@Composable
fun BottomControlBar(
  activeMode: CameraMode,
  isRecording: Boolean,
  isCapturing: Boolean,
  lastMediaUri: Uri?,
  lastMediaIsVideo: Boolean,
  onSelectMode: (CameraMode) -> Unit,
  onShutterClick: () -> Unit,
  onLastPhotoClick: () -> Unit,
  onSwitchCameraClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val haptic = LocalHapticFeedback.current
  val modes = CameraMode.entries

  Column(
    modifier = modifier
      .fillMaxWidth()
      .background(
        Brush.verticalGradient(
          colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.58f), Color.Black.copy(alpha = 0.88f))
        )
      )
      .navigationBarsPadding()
      .padding(top = 10.dp, bottom = 14.dp, start = 16.dp, end = 16.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    // Horizontal swipeable mode carousel
    var dragAccum by remember { mutableFloatStateOf(0f) }
    Row(
      modifier = Modifier
        .widthIn(max = 520.dp)
        .fillMaxWidth()
        .pointerInput(activeMode, isRecording) {
          if (isRecording) return@pointerInput
          detectHorizontalDragGestures(
            onDragStart = { dragAccum = 0f },
            onHorizontalDrag = { _, delta ->
              dragAccum += delta
              if (dragAccum > 68f) {
                val idx = modes.indexOf(activeMode)
                if (idx > 0) {
                  haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                  onSelectMode(modes[idx - 1])
                }
                dragAccum = 0f
              } else if (dragAccum < -68f) {
                val idx = modes.indexOf(activeMode)
                if (idx < modes.lastIndex) {
                  haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                  onSelectMode(modes[idx + 1])
                }
                dragAccum = 0f
              }
            },
          )
        }
        .padding(vertical = 6.dp)
        .testTag("mode_carousel"),
      horizontalArrangement = Arrangement.SpaceEvenly,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      modes.forEach { mode ->
        val selected = mode == activeMode
        Column(
          modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = !isRecording) {
              haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
              onSelectMode(mode)
            }
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .testTag("mode_${mode.name.lowercase()}"),
          horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          Text(
            text = mode.label,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) LeicaAmber else OpticalGray,
          )
          Spacer(modifier = Modifier.height(4.dp))
          Box(
            modifier = Modifier
              .size(if (selected) 5.dp else 0.dp)
              .clip(CircleShape)
              .background(LeicaAmber)
          )
        }
      }
    }

    Spacer(modifier = Modifier.height(10.dp))

    // Primary Action Deck: Thumbnail | Shutter | Selfie Switch
    Row(
      modifier = Modifier
        .widthIn(max = 520.dp)
        .fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      // Circular last photo thumbnail
      Box(
        modifier = Modifier
          .padding(start = 12.dp)
          .size(50.dp)
          .clip(CircleShape)
          .background(GlassChip)
          .border(1.2.dp, SubtleBorder, CircleShape)
          .clickable(onClick = onLastPhotoClick)
          .testTag("last_photo_button"),
        contentAlignment = Alignment.Center,
      ) {
        if (lastMediaUri != null) {
          AsyncImage(
            model = lastMediaUri,
            contentDescription = stringResource(R.string.cd_last_photo),
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
          )
          if (lastMediaIsVideo) {
            Icon(
              imageVector = Icons.Outlined.PlayArrow,
              contentDescription = null,
              tint = PureWhite,
              modifier = Modifier
                .size(20.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.5f)),
            )
          }
        } else {
          Icon(
            imageVector = Icons.Outlined.PhotoLibrary,
            contentDescription = stringResource(R.string.cd_last_photo),
            tint = OpticalGray,
            modifier = Modifier.size(22.dp),
          )
        }
      }

      // Large white animated shutter button (morphs for Video mode)
      var isPressed by remember { mutableStateOf(false) }
      val shutterScale by animateFloatAsState(
        targetValue = when {
          isPressed -> 0.86f
          isCapturing -> 0.92f
          else -> 1f
        },
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "shutter_scale",
      )
      val innerColor by animateColorAsState(
        targetValue = when {
          activeMode == CameraMode.VIDEO -> RecordingRed
          else -> PureWhite
        },
        label = "shutter_inner_color",
      )
      val innerSize by animateDpAsState(
        targetValue = if (isRecording) 28.dp else 60.dp,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "shutter_inner_size",
      )
      val innerCorner by animateDpAsState(
        targetValue = if (isRecording) 8.dp else 30.dp,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "shutter_inner_corner",
      )

      Box(
        modifier = Modifier
          .size(76.dp)
          .clip(CircleShape)
          .border(3.dp, PureWhite, CircleShape)
          .pointerInput(Unit) {
            detectTapGestures(
              onPress = {
                isPressed = true
                val released = tryAwaitRelease()
                isPressed = false
                if (released) {
                  haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                  onShutterClick()
                }
              }
            )
          }
          .testTag("shutter_button"),
        contentAlignment = Alignment.Center,
      ) {
        Box(
          modifier = Modifier
            .size(innerSize)
            .scale(shutterScale)
            .clip(RoundedCornerShape(innerCorner))
            .background(innerColor)
        )
      }

      // Selfie Switch Button
      IconButton(
        onClick = {
          haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
          onSwitchCameraClick()
        },
        enabled = !isRecording,
        modifier = Modifier
          .padding(end = 12.dp)
          .size(50.dp)
          .clip(CircleShape)
          .background(GlassChip)
          .border(1.dp, SubtleBorder, CircleShape)
          .testTag("switch_camera_button"),
      ) {
        Icon(
          imageVector = Icons.Rounded.Cameraswitch,
          contentDescription = stringResource(R.string.cd_switch_camera),
          tint = PureWhite,
          modifier = Modifier.size(24.dp),
        )
      }
    }
  }
}
