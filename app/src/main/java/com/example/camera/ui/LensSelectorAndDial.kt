package com.example.camera.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.camera.model.CameraMode
import com.example.camera.model.TucanaLens
import com.example.ui.theme.LeicaAmber
import com.example.ui.theme.OpticalGray
import com.example.ui.theme.PureWhite
import com.example.ui.theme.SubtleBorder
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun LensSelectorAndDial(
  mode: CameraMode,
  selectedLens: TucanaLens,
  zoomRatio: Float,
  minZoom: Float,
  maxZoom: Float,
  isZoomWheelOpen: Boolean,
  onToggleZoomWheel: () -> Unit,
  onZoomChange: (Float, Boolean, Boolean) -> Unit,
  onCloseWheel: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val haptic = LocalHapticFeedback.current
  val canUseZoomWheel = mode != CameraMode.PRO &&
    mode != CameraMode.MP_108 &&
    mode != CameraMode.MACRO &&
    selectedLens != TucanaLens.SELFIE &&
    selectedLens != TucanaLens.MACRO
  val safeMin = minZoom.coerceAtLeast(0.5f)
  val safeMax = maxZoom.coerceAtLeast(safeMin + 1f)
  val latestZoom by rememberUpdatedState(zoomRatio)

  Column(
    modifier = modifier.fillMaxWidth(),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    AnimatedVisibility(
      visible = isZoomWheelOpen && canUseZoomWheel,
      enter = fadeIn() + slideInVertically { it / 2 },
      exit = fadeOut() + slideOutVertically { it / 2 },
    ) {
      MiuiContinuousZoomArc(
        zoomRatio = zoomRatio,
        minZoom = safeMin,
        maxZoom = safeMax,
        onZoomChange = onZoomChange,
        onClose = onCloseWheel,
      )
    }

    if (canUseZoomWheel) {
      var dragZoomAccum by remember { mutableFloatStateOf(zoomRatio) }
      var lastHapticBucket by remember { mutableFloatStateOf(-1f) }

      Row(
        modifier = Modifier
          .widthIn(min = 128.dp)
          .heightIn(min = 48.dp)
          .clip(RoundedCornerShape(24.dp))
          .background(Color(0x900C0D12))
          .border(1.dp, SubtleBorder, RoundedCornerShape(24.dp))
          .pointerInput(safeMin, safeMax) {
            detectHorizontalDragGestures(
              onDragStart = {
                dragZoomAccum = latestZoom.coerceIn(safeMin, safeMax)
                onZoomChange(dragZoomAccum, true, true)
              },
              onHorizontalDrag = { _, dragAmount ->
                val factor = exp(-dragAmount / 210f)
                dragZoomAccum = (dragZoomAccum * factor).coerceIn(safeMin, safeMax)
                val bucket = (ln(dragZoomAccum) * 10f).roundToInt().toFloat()
                if (bucket != lastHapticBucket) {
                  lastHapticBucket = bucket
                  haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
                onZoomChange(dragZoomAccum, true, true)
              },
              onDragEnd = {
                onZoomChange(dragZoomAccum, false, true)
              },
              onDragCancel = {
                onZoomChange(dragZoomAccum, false, true)
              },
            )
          }
          .clickable {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onToggleZoomWheel()
          }
          .padding(horizontal = 18.dp, vertical = 10.dp)
          .testTag("continuous_zoom_pill"),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Box(
          modifier = Modifier
            .size(4.dp)
            .clip(CircleShape)
            .background(OpticalGray.copy(alpha = 0.65f)),
        )
        Spacer(modifier = Modifier.width(10.dp))
        Text(
          text = formatZoomLabel(zoomRatio),
          style = MaterialTheme.typography.titleSmall,
          maxLines = 1,
          color = LeicaAmber,
        )
        Spacer(modifier = Modifier.width(10.dp))
        Box(
          modifier = Modifier
            .size(4.dp)
            .clip(CircleShape)
            .background(OpticalGray.copy(alpha = 0.65f)),
        )
      }
    }
  }
}

@Composable
private fun MiuiContinuousZoomArc(
  zoomRatio: Float,
  minZoom: Float,
  maxZoom: Float,
  onZoomChange: (Float, Boolean, Boolean) -> Unit,
  onClose: () -> Unit,
) {
  val haptic = LocalHapticFeedback.current
  val logMin = ln(minZoom.coerceAtLeast(0.5f))
  val logMax = ln(maxZoom.coerceAtLeast(minZoom + 0.5f))
  val logSpan = (logMax - logMin).coerceAtLeast(0.01f)
  val latestZoom by rememberUpdatedState(zoomRatio)
  var dragZoom by remember { mutableFloatStateOf(zoomRatio) }
  var isDragging by remember { mutableFloatStateOf(0f) }
  var lastStopIndex by remember { mutableFloatStateOf(-1f) }

  val effectiveDisplayZoom = if (isDragging > 0.5f) dragZoom else zoomRatio

  Column(
    modifier = Modifier
      .padding(bottom = 8.dp)
      .width(320.dp)
      .clip(RoundedCornerShape(26.dp))
      .background(Color(0xA80A0B0F))
      .border(0.8.dp, SubtleBorder, RoundedCornerShape(26.dp))
      .padding(top = 8.dp, bottom = 4.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = stringResource(R.string.zoom_continuous_label),
        style = MaterialTheme.typography.labelSmall,
        color = OpticalGray,
      )
      Text(
        text = formatZoomLabel(effectiveDisplayZoom),
        style = MaterialTheme.typography.titleMedium,
        color = LeicaAmber,
      )
      IconButton(
        onClick = onClose,
        modifier = Modifier
          .size(32.dp)
          .minimumInteractiveComponentSize()
          .testTag("close_zoom_dial_button"),
      ) {
        Icon(
          imageVector = Icons.Outlined.Close,
          contentDescription = stringResource(R.string.cd_close),
          tint = OpticalGray,
          modifier = Modifier.size(16.dp),
        )
      }
    }

    Box(
      modifier = Modifier
        .fillMaxWidth()
        .height(86.dp)
        .pointerInput(minZoom, maxZoom) {
          detectHorizontalDragGestures(
            onDragStart = {
              dragZoom = latestZoom.coerceIn(minZoom, maxZoom)
              isDragging = 1f
            },
            onHorizontalDrag = { _, dragAmount ->
              val currentNorm = ((ln(dragZoom.coerceIn(minZoom, maxZoom)) - logMin) / logSpan)
                .coerceIn(0f, 1f)
              val nextNorm = (currentNorm - dragAmount / 520f).coerceIn(0f, 1f)
              dragZoom = exp(logMin + nextNorm * logSpan).coerceIn(minZoom, maxZoom)
              val tickIndex = (nextNorm * 32f).roundToInt().toFloat()
              if (tickIndex != lastStopIndex) {
                lastStopIndex = tickIndex
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
              }
              onZoomChange(dragZoom, true, true)
            },
            onDragEnd = {
              isDragging = 0f
              onZoomChange(dragZoom, false, true)
            },
            onDragCancel = {
              isDragging = 0f
              onZoomChange(dragZoom, false, true)
            },
          )
        }
        .testTag("zoom_wheel_canvas"),
    ) {
      Canvas(modifier = Modifier.fillMaxWidth().height(86.dp)) {
        val centerX = size.width / 2f
        val radius = size.width * 0.72f
        val arcCenterY = radius + 16.dp.toPx()

        val norm = ((ln(effectiveDisplayZoom.coerceIn(minZoom, maxZoom)) - logMin) / logSpan)
          .coerceIn(0f, 1f)

        drawArc(
          color = SubtleBorder,
          startAngle = 225f,
          sweepAngle = 90f,
          useCenter = false,
          topLeft = Offset(centerX - radius, arcCenterY - radius),
          size = Size(radius * 2f, radius * 2f),
          style = Stroke(width = 1.dp.toPx()),
        )

        val totalTicks = 54
        val sweepDeg = 82f
        for (i in 0..totalTicks) {
          val tickNorm = i.toFloat() / totalTicks.toFloat()
          val angleDeg = -90f + (tickNorm - norm) * sweepDeg
          if (angleDeg in -132f..-48f) {
            val rad = angleDeg * (PI / 180.0)
            val isMajor = i % 6 == 0
            val innerR = radius - (if (isMajor) 14.dp.toPx() else 7.dp.toPx())
            val outerR = radius
            val start = Offset(
              centerX + (innerR * cos(rad)).toFloat(),
              arcCenterY + (innerR * sin(rad)).toFloat(),
            )
            val end = Offset(
              centerX + (outerR * cos(rad)).toFloat(),
              arcCenterY + (outerR * sin(rad)).toFloat(),
            )
            drawLine(
              color = if (isMajor) PureWhite else OpticalGray.copy(alpha = 0.55f),
              start = start,
              end = end,
              strokeWidth = if (isMajor) 1.8.dp.toPx() else 1.dp.toPx(),
              cap = StrokeCap.Round,
            )
          }
        }

        drawLine(
          color = LeicaAmber,
          start = Offset(centerX, arcCenterY - radius - 8.dp.toPx()),
          end = Offset(centerX, arcCenterY - radius + 18.dp.toPx()),
          strokeWidth = 2.6.dp.toPx(),
          cap = StrokeCap.Round,
        )
      }
    }
  }
}

internal fun formatZoomLabel(zoom: Float): String {
  return when {
    zoom >= 9.95f -> "${zoom.roundToInt()}x"
    zoom >= 0.95f && abs(zoom - zoom.roundToInt()) < 0.05f -> "${zoom.roundToInt()}.0x"
    else -> String.format(Locale.US, "%.1fx", zoom)
  }
}
