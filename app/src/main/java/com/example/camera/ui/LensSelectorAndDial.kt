package com.example.camera.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Spa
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
import androidx.compose.ui.draw.scale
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
import kotlin.math.PI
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
  onSelectLens: (TucanaLens) -> Unit,
  onToggleZoomWheel: () -> Unit,
  onZoomChange: (Float, Boolean, Boolean) -> Unit,
  onCloseWheel: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val haptic = LocalHapticFeedback.current
  val canUseZoomWheel = mode != CameraMode.PRO && selectedLens != TucanaLens.SELFIE && selectedLens != TucanaLens.MACRO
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
      SemiCircularZoomDial(
        zoomRatio = zoomRatio,
        minZoom = safeMin,
        maxZoom = safeMax,
        onZoomChange = onZoomChange,
        onClose = onCloseWheel,
      )
    }

    val lenses = listOf(
      TucanaLens.ULTRA_WIDE,
      TucanaLens.MAIN,
      TucanaLens.TELE_2X,
      TucanaLens.TELE_5X,
      TucanaLens.MACRO,
    )

    var dragZoomAccum by remember { mutableFloatStateOf(zoomRatio) }

    // Sleek iOS/HyperOS single frosted capsule without double borders
    Row(
      modifier = Modifier
        .clip(RoundedCornerShape(24.dp))
        .background(Color(0x88101218))
        .pointerInput(canUseZoomWheel, safeMin, safeMax) {
          if (!canUseZoomWheel) return@pointerInput
          detectHorizontalDragGestures(
            onDragStart = {
              dragZoomAccum = latestZoom.coerceIn(safeMin, safeMax)
              onZoomChange(dragZoomAccum, true, true)
            },
            onHorizontalDrag = { _, dragAmount ->
              val factor = exp(-dragAmount / 240f)
              dragZoomAccum = (dragZoomAccum * factor).coerceIn(safeMin, safeMax)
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
        .padding(horizontal = 6.dp, vertical = 4.dp)
        .testTag("lens_selector_row"),
      horizontalArrangement = Arrangement.spacedBy(4.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      lenses.forEach { lens ->
        val isSelected = selectedLens == lens
        val scale by animateFloatAsState(
          targetValue = if (isSelected) 1.08f else 0.94f,
          animationSpec = spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMediumLow),
          label = "lens_pill_scale",
        )
        val labelText = when {
          isSelected && canUseZoomWheel && lens != TucanaLens.MACRO &&
            kotlin.math.abs(zoomRatio - lens.defaultZoomRatio) > 0.08f -> {
            if (zoomRatio >= 9.95f) "${zoomRatio.roundToInt()}x" else String.format("%.1fx", zoomRatio)
          }
          else -> lens.shortLabel
        }

        Box(
          modifier = Modifier
            .size(38.dp)
            .scale(scale)
            .clip(CircleShape)
            .background(
              if (isSelected) Color.White.copy(alpha = 0.22f) else Color.Transparent
            )
            .clickable {
              haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
              if (isSelected && canUseZoomWheel) {
                onToggleZoomWheel()
              } else {
                onSelectLens(lens)
              }
            }
            .testTag("lens_${lens.physicalId}"),
          contentAlignment = Alignment.Center,
        ) {
          if (lens == TucanaLens.MACRO) {
            Icon(
              imageVector = Icons.Outlined.Spa,
              contentDescription = stringResource(R.string.cd_macro),
              tint = if (isSelected) LeicaAmber else PureWhite.copy(alpha = 0.85f),
              modifier = Modifier.size(17.dp),
            )
          } else {
            Text(
              text = labelText,
              style = MaterialTheme.typography.labelSmall,
              color = if (isSelected) LeicaAmber else PureWhite.copy(alpha = 0.85f),
            )
          }
        }
      }
    }
  }
}

@Composable
private fun SemiCircularZoomDial(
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
      .width(304.dp)
      .clip(RoundedCornerShape(24.dp))
      .background(Color(0xA6101218))
      .padding(top = 8.dp, bottom = 4.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    val presets = listOf(1f, 2f, 5f, 10f, 25f, 50f).filter { it >= minZoom - 0.05f && it <= maxZoom + 0.05f }

    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 12.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = if (maxZoom >= 49f) "50x OPT+HYB" else "MAX ${maxZoom.roundToInt()}x",
        style = MaterialTheme.typography.labelSmall,
        color = OpticalGray,
      )
      Text(
        text = if (effectiveDisplayZoom >= 10f && kotlin.math.abs(effectiveDisplayZoom - effectiveDisplayZoom.roundToInt()) < 0.08f) {
          "${effectiveDisplayZoom.roundToInt()}x"
        } else {
          String.format("%.1fx", effectiveDisplayZoom)
        },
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

    if (presets.size >= 2) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 10.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        presets.forEach { preset ->
          val active = kotlin.math.abs(effectiveDisplayZoom - preset) < (if (preset >= 10f) 0.8f else 0.25f)
          Box(
            modifier = Modifier
              .clip(RoundedCornerShape(10.dp))
              .background(if (active) LeicaAmber else Color.White.copy(alpha = 0.12f))
              .clickable {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                dragZoom = preset.coerceIn(minZoom, maxZoom)
                onZoomChange(dragZoom, false, true)
              }
              .padding(horizontal = 8.dp, vertical = 4.dp)
              .testTag("zoom_preset_${preset.roundToInt()}x"),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = "${preset.roundToInt()}x",
              style = MaterialTheme.typography.labelSmall,
              color = if (active) Color.Black else PureWhite,
            )
          }
        }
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
              val tickIndex = (nextNorm * 24f).roundToInt().toFloat()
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

        val totalTicks = 40
        val sweepDeg = 76f
        for (i in 0..totalTicks) {
          val tickNorm = i.toFloat() / totalTicks.toFloat()
          val angleDeg = -90f + (tickNorm - norm) * sweepDeg
          if (angleDeg in -132f..-48f) {
            val rad = angleDeg * (PI / 180.0)
            val isMajor = i % 5 == 0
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
          strokeWidth = 2.4.dp.toPx(),
          cap = StrokeCap.Round,
        )
      }
    }
  }
}
