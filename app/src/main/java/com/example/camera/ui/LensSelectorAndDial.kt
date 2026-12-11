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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Face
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

// Complete aligned 6-lens layout for Xiaomi Mi Note 10 (5 rear physical + 1 front selfie):
// Rear: M (ID 4 Macro) · 0.6 (ID 3 UW) · 1 (ID 0 Main) · 2 (ID 2 Tele) · 5 (ID 11/5/2 Tele 5x) | Front (ID 1 Selfie)
private val REAR_CAPSULE_LENSES = listOf(
  TucanaLens.MACRO,
  TucanaLens.ULTRA_WIDE,
  TucanaLens.MAIN,
  TucanaLens.TELE_2X,
  TucanaLens.TELE_5X,
)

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

    var dragZoomAccum by remember { mutableFloatStateOf(zoomRatio) }
    var lastHapticBucket by remember { mutableFloatStateOf(-1f) }

    val capsuleModifier = Modifier
      .clip(RoundedCornerShape(28.dp))
      .background(Color(0x960C0D12))
      .border(1.dp, SubtleBorder, RoundedCornerShape(28.dp))
      .let { base ->
        if (canUseZoomWheel) {
          base.pointerInput(safeMin, safeMax) {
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
        } else {
          base
        }
      }
      .horizontalScroll(rememberScrollState())
      .padding(horizontal = 5.dp, vertical = 2.dp)
      .testTag("lens_selector_capsule")

    Row(
      modifier = capsuleModifier,
      horizontalArrangement = Arrangement.spacedBy(0.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      REAR_CAPSULE_LENSES.forEach { lens ->
        val isActive = selectedLens == lens
        val activeLabel = when {
          lens == TucanaLens.MACRO -> "M"
          canUseZoomWheel -> formatZoomLabel(zoomRatio)
          else -> lens.shortLabel
        }
        val inactiveLabel = when (lens) {
          TucanaLens.MACRO -> "M"
          TucanaLens.ULTRA_WIDE -> "0.6"
          TucanaLens.MAIN -> "1"
          TucanaLens.TELE_2X -> "2"
          TucanaLens.TELE_5X -> "5"
          else -> lens.shortLabel
        }
        val lensDesc = "Objectif ${lens.shortLabel}"

        Box(
          modifier = Modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clip(CircleShape)
            .clickable {
              haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
              if (isActive && canUseZoomWheel) {
                onToggleZoomWheel()
              } else {
                onSelectLens(lens)
              }
            }
            .semantics { contentDescription = lensDesc }
            .testTag("lens_pill_${lens.physicalId}"),
          contentAlignment = Alignment.Center,
        ) {
          Box(
            modifier = Modifier
              .size(if (isActive) 38.dp else 34.dp)
              .clip(CircleShape)
              .background(if (isActive) Color(0xCC161820) else Color.Transparent)
              .then(
                if (isActive) {
                  Modifier.border(1.4.dp, LeicaAmber, CircleShape)
                } else {
                  Modifier
                }
              ),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = if (isActive) activeLabel else inactiveLabel,
              style = MaterialTheme.typography.labelMedium.copy(
                fontSize = if (isActive && activeLabel.length > 3) 9.5.sp else 12.sp,
                fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
              ),
              maxLines = 1,
              color = if (isActive) LeicaAmber else PureWhite.copy(alpha = 0.85f),
            )
          }
        }
      }

      Box(
        modifier = Modifier
          .padding(horizontal = 3.dp)
          .width(1.dp)
          .height(18.dp)
          .background(SubtleBorder),
      )

      val isSelfieActive = selectedLens == TucanaLens.SELFIE
      Box(
        modifier = Modifier
          .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
          .clip(CircleShape)
          .clickable {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onSelectLens(TucanaLens.SELFIE)
          }
          .semantics { contentDescription = "Objectif Frontal Selfie" }
          .testTag("lens_pill_${TucanaLens.SELFIE.physicalId}"),
        contentAlignment = Alignment.Center,
      ) {
        Box(
          modifier = Modifier
            .size(if (isSelfieActive) 38.dp else 34.dp)
            .clip(CircleShape)
            .background(if (isSelfieActive) Color(0xCC161820) else Color.Transparent)
            .then(
              if (isSelfieActive) {
                Modifier.border(1.4.dp, LeicaAmber, CircleShape)
              } else {
                Modifier
              }
            ),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.Outlined.Face,
            contentDescription = null,
            tint = if (isSelfieActive) LeicaAmber else PureWhite.copy(alpha = 0.85f),
            modifier = Modifier.size(18.dp),
          )
        }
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
