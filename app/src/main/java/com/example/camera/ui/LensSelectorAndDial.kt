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
import com.example.ui.theme.GlassChip
import com.example.ui.theme.GlassSurface
import com.example.ui.theme.LeicaAmber
import com.example.ui.theme.OpticalGray
import com.example.ui.theme.PureWhite
import com.example.ui.theme.SubtleBorder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun LensSelectorAndDial(
  mode: CameraMode,
  selectedLens: TucanaLens,
  zoomRatio: Float,
  maxZoom: Float,
  isZoomWheelOpen: Boolean,
  onSelectLens: (TucanaLens) -> Unit,
  onZoomChange: (Float, Boolean) -> Unit,
  onCloseWheel: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val haptic = LocalHapticFeedback.current
  val canUseZoomWheel = mode != CameraMode.PRO && selectedLens != TucanaLens.SELFIE && selectedLens != TucanaLens.MACRO

  Column(
    modifier = modifier.fillMaxWidth(),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    // Semi-circular iOS-style graduated zoom wheel
    AnimatedVisibility(
      visible = isZoomWheelOpen && canUseZoomWheel,
      enter = fadeIn() + slideInVertically { it / 2 },
      exit = fadeOut() + slideOutVertically { it / 2 },
    ) {
      SemiCircularZoomDial(
        zoomRatio = zoomRatio,
        maxZoom = maxZoom.coerceAtLeast(10f),
        onZoomChange = { z, dragging ->
          onZoomChange(z, dragging)
        },
        onClose = onCloseWheel,
      )
    }

    // Lens selector pills (0.6x, 1x, 2x, 5x, Macro)
    val lenses = listOf(
      TucanaLens.ULTRA_WIDE,
      TucanaLens.MAIN,
      TucanaLens.TELE_2X,
      TucanaLens.TELE_5X,
      TucanaLens.MACRO,
    )

    var dragZoomAccum by remember(zoomRatio) { mutableFloatStateOf(zoomRatio) }

    Row(
      modifier = Modifier
        .clip(RoundedCornerShape(28.dp))
        .background(GlassSurface)
        .border(0.8.dp, SubtleBorder, RoundedCornerShape(28.dp))
        .pointerInput(canUseZoomWheel, maxZoom) {
          if (!canUseZoomWheel) return@pointerInput
          detectHorizontalDragGestures(
            onDragStart = {
              dragZoomAccum = zoomRatio
              onZoomChange(dragZoomAccum, true)
            },
            onHorizontalDrag = { _, dragAmount ->
              val factor = exp(-dragAmount / 260f)
              dragZoomAccum = (dragZoomAccum * factor).coerceIn(0.6f, maxZoom.coerceAtLeast(10f))
              onZoomChange(dragZoomAccum, true)
            },
            onDragEnd = {
              onZoomChange(dragZoomAccum, true)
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
          targetValue = if (isSelected) 1.08f else 1f,
          animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
          label = "lens_pill_scale",
        )
        val labelText = when {
          isSelected && canUseZoomWheel && lens != TucanaLens.MACRO &&
            kotlin.math.abs(zoomRatio - lens.defaultZoomRatio) > 0.08f -> {
            String.format("%.1fx", zoomRatio)
          }
          else -> lens.shortLabel
        }

        Box(
          modifier = Modifier
            .size(40.dp)
            .scale(scale)
            .clip(CircleShape)
            .background(if (isSelected) PureWhite.copy(alpha = 0.22f) else GlassChip.copy(alpha = 0.55f))
            .border(
              width = if (isSelected) 1.2.dp else 0.5.dp,
              color = if (isSelected) LeicaAmber else SubtleBorder,
              shape = CircleShape,
            )
            .clickable {
              haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
              onSelectLens(lens)
            }
            .testTag("lens_${lens.physicalId}"),
          contentAlignment = Alignment.Center,
        ) {
          if (lens == TucanaLens.MACRO) {
            Icon(
              imageVector = Icons.Outlined.Spa,
              contentDescription = stringResource(R.string.cd_macro),
              tint = if (isSelected) LeicaAmber else PureWhite,
              modifier = Modifier.size(18.dp),
            )
          } else {
            Text(
              text = labelText,
              style = MaterialTheme.typography.labelSmall,
              color = if (isSelected) LeicaAmber else PureWhite,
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
  maxZoom: Float,
  onZoomChange: (Float, Boolean) -> Unit,
  onClose: () -> Unit,
) {
  val haptic = LocalHapticFeedback.current
  val minZoom = 0.6f
  val logMin = ln(minZoom)
  val logMax = ln(maxZoom)
  var lastStopIndex by remember { mutableFloatStateOf(-1f) }

  Column(
    modifier = Modifier
      .padding(bottom = 8.dp)
      .width(300.dp)
      .clip(RoundedCornerShape(24.dp))
      .background(GlassSurface)
      .border(0.8.dp, SubtleBorder, RoundedCornerShape(24.dp))
      .padding(top = 8.dp, bottom = 4.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 12.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Spacer(modifier = Modifier.size(32.dp))
      Text(
        text = String.format("%.1fx", zoomRatio),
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
        .height(92.dp)
        .pointerInput(maxZoom) {
          detectHorizontalDragGestures(
            onHorizontalDrag = { _, dragAmount ->
              val currentNorm = ((ln(zoomRatio.coerceIn(minZoom, maxZoom)) - logMin) / (logMax - logMin))
                .coerceIn(0f, 1f)
              val nextNorm = (currentNorm - dragAmount / 520f).coerceIn(0f, 1f)
              val nextZoom = exp(logMin + nextNorm * (logMax - logMin))
              val tickIndex = (nextNorm * 24f).roundToInt().toFloat()
              if (tickIndex != lastStopIndex) {
                lastStopIndex = tickIndex
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
              }
              onZoomChange(nextZoom, true)
            },
          )
        }
        .testTag("zoom_wheel_canvas"),
    ) {
      Canvas(modifier = Modifier.fillMaxWidth().height(92.dp)) {
        val centerX = size.width / 2f
        val radius = size.width * 0.72f
        val arcCenterY = radius + 16.dp.toPx()

        val norm = ((ln(zoomRatio.coerceIn(minZoom, maxZoom)) - logMin) / (logMax - logMin))
          .coerceIn(0f, 1f)

        // Subtle outer arc guide
        drawArc(
          color = SubtleBorder,
          startAngle = 225f,
          sweepAngle = 90f,
          useCenter = false,
          topLeft = Offset(centerX - radius, arcCenterY - radius),
          size = Size(radius * 2f, radius * 2f),
          style = Stroke(width = 1.dp.toPx()),
        )

        // Graduated radial ticks rotating around center needle (-90 deg)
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

        // Fixed amber center pointer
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
