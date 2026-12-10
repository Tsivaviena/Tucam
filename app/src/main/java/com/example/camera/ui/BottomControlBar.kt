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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.camera.model.AspectRatioOption
import com.example.camera.model.CameraMode
import com.example.ui.theme.LeicaAmber
import com.example.ui.theme.PureWhite
import com.example.ui.theme.RecordingRed
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun BottomControlBar(
  activeMode: CameraMode,
  aspectRatio: AspectRatioOption,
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
  val activeIndex = modes.indexOf(activeMode).coerceAtLeast(0)
  val scrimAlpha = if (aspectRatio == AspectRatioOption.FULL_SCREEN) 0.52f else 0.88f

  Column(
    modifier = modifier
      .fillMaxWidth()
      .background(
        Brush.verticalGradient(
          colors = listOf(
            Color.Transparent,
            Color.Black.copy(alpha = scrimAlpha * 0.68f),
            Color.Black.copy(alpha = scrimAlpha),
          )
        )
      )
      .navigationBarsPadding()
      .padding(top = 6.dp, bottom = 14.dp, start = 16.dp, end = 16.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    // Centered MIUI horizontal draggable mode wheel with amber underline bar
    val itemWidth = 78.dp
    val density = LocalDensity.current
    val itemWidthPx = with(density) { itemWidth.toPx() }
    var rawDragPx by remember { mutableFloatStateOf(0f) }
    val latestActiveIndex by rememberUpdatedState(activeIndex)
    val centerSlotOffset = (modes.lastIndex / 2f - activeIndex)
    val animatedShift by animateDpAsState(
      targetValue = itemWidth * centerSlotOffset + with(density) { rawDragPx.toDp() },
      animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMedium),
      label = "mode_carousel_shift",
    )

    BoxWithConstraints(
      modifier = Modifier
        .widthIn(max = 500.dp)
        .fillMaxWidth()
        .height(42.dp)
        .clipToBounds()
        .pointerInput(isRecording) {
          if (isRecording) return@pointerInput
          detectHorizontalDragGestures(
            onDragStart = { rawDragPx = 0f },
            onHorizontalDrag = { _, delta ->
              val maxLeft = -(modes.lastIndex - latestActiveIndex) * itemWidthPx
              val maxRight = latestActiveIndex * itemWidthPx
              rawDragPx = (rawDragPx + delta).coerceIn(maxLeft - itemWidthPx * 0.25f, maxRight + itemWidthPx * 0.25f)
            },
            onDragEnd = {
              val stepDelta = (-rawDragPx / itemWidthPx).roundToInt()
              val targetIdx = (latestActiveIndex + stepDelta).coerceIn(0, modes.lastIndex)
              rawDragPx = 0f
              if (targetIdx != latestActiveIndex) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onSelectMode(modes[targetIdx])
              }
            },
            onDragCancel = { rawDragPx = 0f },
          )
        }
        .testTag("mode_carousel"),
      contentAlignment = Alignment.Center,
    ) {
      Row(
        modifier = Modifier
          .wrapContentWidth(unbounded = true)
          .offset(x = animatedShift),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        modes.forEachIndexed { idx, mode ->
          val selected = mode == activeMode
          val distance = abs(idx - activeIndex)
          val itemAlpha by animateFloatAsState(
            targetValue = when (distance) {
              0 -> 1f
              1 -> 0.78f
              2 -> 0.48f
              else -> 0.24f
            },
            label = "mode_alpha",
          )
          val itemScale by animateFloatAsState(
            targetValue = if (selected) 1.04f else 0.94f,
            animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
            label = "mode_scale",
          )
          Column(
            modifier = Modifier
              .width(itemWidth)
              .minimumInteractiveComponentSize()
              .alpha(itemAlpha)
              .scale(itemScale)
              .clip(RoundedCornerShape(12.dp))
              .clickable(enabled = !isRecording) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onSelectMode(mode)
              }
              .testTag("mode_${mode.name.lowercase()}"),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
          ) {
            Text(
              text = mode.label,
              style = MaterialTheme.typography.labelLarge,
              fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
              color = if (selected) LeicaAmber else PureWhite,
              textAlign = TextAlign.Center,
              maxLines = 1,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Box(
              modifier = Modifier
                .width(if (selected) 16.dp else 0.dp)
                .height(2.5.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(if (selected) LeicaAmber else Color.Transparent)
            )
          }
        }
      }
    }

    Spacer(modifier = Modifier.height(10.dp))

    // MIUI Primary Action Deck: Gallery Thumbnail | MIUI Shutter | Flip Camera
    Row(
      modifier = Modifier
        .widthIn(max = 520.dp)
        .fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Box(
        modifier = Modifier
          .padding(start = 16.dp)
          .size(48.dp)
          .clip(CircleShape)
          .background(Color.White.copy(alpha = 0.14f))
          .border(1.dp, Color.White.copy(alpha = 0.24f), CircleShape)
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
            tint = PureWhite.copy(alpha = 0.85f),
            modifier = Modifier.size(22.dp),
          )
        }
      }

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
        targetValue = if (activeMode == CameraMode.VIDEO) RecordingRed else PureWhite,
        label = "shutter_inner_color",
      )
      val innerSize by animateDpAsState(
        targetValue = if (isRecording) 26.dp else 58.dp,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "shutter_inner_size",
      )
      val innerCorner by animateDpAsState(
        targetValue = if (isRecording) 8.dp else 29.dp,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "shutter_inner_corner",
      )

      Box(
        modifier = Modifier
          .size(74.dp)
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

      IconButton(
        onClick = {
          haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
          onSwitchCameraClick()
        },
        enabled = !isRecording,
        modifier = Modifier
          .padding(end = 16.dp)
          .size(48.dp)
          .clip(CircleShape)
          .background(Color.White.copy(alpha = 0.14f))
          .testTag("switch_camera_button"),
      ) {
        Icon(
          imageVector = Icons.Rounded.Cameraswitch,
          contentDescription = stringResource(R.string.cd_switch_camera),
          tint = PureWhite,
          modifier = Modifier.size(23.dp),
        )
      }
    }
  }
}
