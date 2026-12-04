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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.camera.model.ProParamType
import com.example.camera.model.ProParameters
import com.example.camera.model.SensorCapabilities
import com.example.ui.theme.GlassChip
import com.example.ui.theme.GlassSurface
import com.example.ui.theme.LeicaAmber
import com.example.ui.theme.OpticalGray
import com.example.ui.theme.PureWhite
import com.example.ui.theme.SubtleBorder
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt

@Composable
fun ProControlPanel(
  proParams: ProParameters,
  activeParam: ProParamType?,
  capabilities: SensorCapabilities,
  onSelectParam: (ProParamType) -> Unit,
  onUpdateIso: (Int?) -> Unit,
  onUpdateShutter: (Long?) -> Unit,
  onUpdateFocus: (Float?) -> Unit,
  onUpdateWb: (Int?) -> Unit,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier
      .widthIn(max = 560.dp)
      .fillMaxWidth()
      .padding(horizontal = 16.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    // Active parameter smooth tactile ruler slider
    AnimatedVisibility(
      visible = activeParam != null,
      enter = fadeIn() + slideInVertically { it / 2 },
      exit = fadeOut() + slideOutVertically { it / 2 },
    ) {
      activeParam?.let { param ->
        ProRulerCard(
          param = param,
          proParams = proParams,
          capabilities = capabilities,
          onUpdateIso = onUpdateIso,
          onUpdateShutter = onUpdateShutter,
          onUpdateFocus = onUpdateFocus,
          onUpdateWb = onUpdateWb,
        )
      }
    }

    // 4 PRO Parameter Pills above lenses
    Row(
      modifier = Modifier
        .padding(top = 6.dp, bottom = 8.dp)
        .fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      ProPill(
        title = stringResource(R.string.pro_iso),
        value = proParams.iso?.toString() ?: stringResource(R.string.pro_auto),
        isSelected = activeParam == ProParamType.ISO,
        isManual = proParams.iso != null,
        testTag = "pro_pill_iso",
        onClick = { onSelectParam(ProParamType.ISO) },
      )
      ProPill(
        title = stringResource(R.string.pro_shutter),
        value = formatShutter(proParams.shutterSpeedNs) ?: stringResource(R.string.pro_auto),
        isSelected = activeParam == ProParamType.SHUTTER,
        isManual = proParams.shutterSpeedNs != null,
        testTag = "pro_pill_shutter",
        onClick = { onSelectParam(ProParamType.SHUTTER) },
      )
      ProPill(
        title = stringResource(R.string.pro_focus),
        value = proParams.focusDistance?.let {
          if (it <= 0.1f) "∞" else String.format("%.1fd", it)
        } ?: stringResource(R.string.pro_auto),
        isSelected = activeParam == ProParamType.FOCUS,
        isManual = proParams.focusDistance != null,
        testTag = "pro_pill_focus",
        onClick = { onSelectParam(ProParamType.FOCUS) },
      )
      ProPill(
        title = stringResource(R.string.pro_wb),
        value = proParams.wbKelvin?.let { "${it}K" } ?: stringResource(R.string.pro_auto),
        isSelected = activeParam == ProParamType.WB,
        isManual = proParams.wbKelvin != null,
        testTag = "pro_pill_wb",
        onClick = { onSelectParam(ProParamType.WB) },
      )
    }
  }
}

@Composable
private fun ProPill(
  title: String,
  value: String,
  isSelected: Boolean,
  isManual: Boolean,
  testTag: String,
  onClick: () -> Unit,
) {
  Column(
    modifier = Modifier
      .minimumInteractiveComponentSize()
      .clip(RoundedCornerShape(14.dp))
      .background(if (isSelected) LeicaAmber.copy(alpha = 0.22f) else GlassSurface)
      .border(
        width = if (isSelected) 1.2.dp else 0.8.dp,
        color = when {
          isSelected -> LeicaAmber
          isManual -> LeicaAmber.copy(alpha = 0.65f)
          else -> SubtleBorder
        },
        shape = RoundedCornerShape(14.dp),
      )
      .clickable(onClick = onClick)
      .padding(horizontal = 12.dp, vertical = 6.dp)
      .testTag(testTag),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Text(
      text = title,
      style = MaterialTheme.typography.labelSmall,
      color = if (isSelected || isManual) LeicaAmber else OpticalGray,
    )
    Text(
      text = value,
      style = MaterialTheme.typography.labelMedium,
      color = PureWhite,
    )
  }
}

@Composable
private fun ProRulerCard(
  param: ProParamType,
  proParams: ProParameters,
  capabilities: SensorCapabilities,
  onUpdateIso: (Int?) -> Unit,
  onUpdateShutter: (Long?) -> Unit,
  onUpdateFocus: (Float?) -> Unit,
  onUpdateWb: (Int?) -> Unit,
) {
  val haptic = LocalHapticFeedback.current

  val normalizedValue: Float = when (param) {
    ProParamType.ISO -> {
      val min = capabilities.isoRange.lower.toFloat().coerceAtLeast(50f)
      val max = capabilities.isoRange.upper.toFloat().coerceAtLeast(min + 100f)
      val current = (proParams.iso ?: 200).toFloat().coerceIn(min, max)
      (ln(current) - ln(min)) / (ln(max) - ln(min))
    }
    ProParamType.SHUTTER -> {
      val minNs = capabilities.exposureRangeNs.lower.toFloat().coerceAtLeast(100_000f)
      val maxNs = capabilities.exposureRangeNs.upper.toFloat().coerceAtLeast(minNs * 2f)
      val current = (proParams.shutterSpeedNs ?: 16_666_666L).toFloat().coerceIn(minNs, maxNs)
      (ln(current) - ln(minNs)) / (ln(maxNs) - ln(minNs))
    }
    ProParamType.FOCUS -> {
      val maxD = capabilities.minFocusDistance.coerceAtLeast(1f)
      val current = (proParams.focusDistance ?: 0f).coerceIn(0f, maxD)
      current / maxD
    }
    ProParamType.WB -> {
      val current = (proParams.wbKelvin ?: 5200).coerceIn(2200, 7800)
      (current - 2200) / (7800f - 2200f)
    }
  }.coerceIn(0f, 1f)

  val displayLabel = when (param) {
    ProParamType.ISO -> proParams.iso?.let { "ISO $it" } ?: "ISO AUTO"
    ProParamType.SHUTTER -> formatShutter(proParams.shutterSpeedNs)?.let { "Vitesse $it" } ?: "Vitesse AUTO"
    ProParamType.FOCUS -> proParams.focusDistance?.let {
      if (it <= 0.1f) "Mise au point ∞" else String.format("Mise au point %.1f", it)
    } ?: "Mise au point AUTO"
    ProParamType.WB -> proParams.wbKelvin?.let { "Balance ${it}K" } ?: "Balance AUTO"
  }

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(18.dp))
      .background(GlassSurface)
      .border(0.8.dp, SubtleBorder, RoundedCornerShape(18.dp))
      .padding(horizontal = 14.dp, vertical = 8.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = displayLabel,
        style = MaterialTheme.typography.labelMedium,
        color = LeicaAmber,
      )
      Box(
        modifier = Modifier
          .clip(RoundedCornerShape(10.dp))
          .background(GlassChip)
          .clickable {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            when (param) {
              ProParamType.ISO -> onUpdateIso(null)
              ProParamType.SHUTTER -> onUpdateShutter(null)
              ProParamType.FOCUS -> onUpdateFocus(null)
              ProParamType.WB -> onUpdateWb(null)
            }
          }
          .padding(horizontal = 10.dp, vertical = 4.dp)
          .testTag("pro_reset_auto_button"),
      ) {
        Text(
          text = stringResource(R.string.pro_auto),
          style = MaterialTheme.typography.labelSmall,
          color = PureWhite,
        )
      }
    }

    Spacer(modifier = Modifier.height(6.dp))

    val latestNorm by rememberUpdatedState(normalizedValue)
    var dragNorm by remember(param) { mutableFloatStateOf(normalizedValue) }
    var isSliderDragging by remember(param) { mutableFloatStateOf(0f) }
    val displayNorm = if (isSliderDragging > 0.5f) dragNorm else normalizedValue

    Box(
      modifier = Modifier
        .fillMaxWidth()
        .height(36.dp)
        .pointerInput(param, capabilities) {
          detectHorizontalDragGestures(
            onDragStart = {
              dragNorm = latestNorm
              isSliderDragging = 1f
            },
            onHorizontalDrag = { _, dragAmount ->
              dragNorm = (dragNorm - dragAmount / 500f).coerceIn(0f, 1f)
              val nextNorm = dragNorm
              when (param) {
                ProParamType.ISO -> {
                  val min = capabilities.isoRange.lower.toFloat().coerceAtLeast(50f)
                  val max = capabilities.isoRange.upper.toFloat().coerceAtLeast(min + 100f)
                  val isoVal = exp(ln(min) + nextNorm * (ln(max) - ln(min)))
                  val rounded = ((isoVal / 10f).roundToInt() * 10)
                    .coerceIn(capabilities.isoRange.lower, capabilities.isoRange.upper)
                  onUpdateIso(rounded)
                }
                ProParamType.SHUTTER -> {
                  val minNs = capabilities.exposureRangeNs.lower.toFloat().coerceAtLeast(100_000f)
                  val maxNs = capabilities.exposureRangeNs.upper.toFloat().coerceAtLeast(minNs * 2f)
                  val nsVal = exp(ln(minNs) + nextNorm * (ln(maxNs) - ln(minNs))).toLong()
                    .coerceIn(capabilities.exposureRangeNs.lower, capabilities.exposureRangeNs.upper)
                  onUpdateShutter(nsVal)
                }
                ProParamType.FOCUS -> {
                  val maxD = capabilities.minFocusDistance.coerceAtLeast(1f)
                  onUpdateFocus(nextNorm * maxD)
                }
                ProParamType.WB -> {
                  val kelvin = (2200 + (nextNorm * 5600f).roundToInt() / 100 * 100)
                    .coerceIn(2200, 7800)
                  onUpdateWb(kelvin)
                }
              }
            },
            onDragEnd = { isSliderDragging = 0f },
            onDragCancel = { isSliderDragging = 0f },
          )
        }
        .testTag("pro_ruler_slider"),
    ) {
      Canvas(modifier = Modifier.fillMaxWidth().height(36.dp)) {
        val centerX = size.width / 2f
        val spacing = 11.dp.toPx()
        val totalSpan = 36
        val offsetPx = displayNorm * totalSpan * spacing

        for (i in -6..totalSpan + 6) {
          val x = centerX + i * spacing - offsetPx
          if (x in 0f..size.width) {
            val isMajor = i % 4 == 0
            val top = if (isMajor) 8.dp.toPx() else 14.dp.toPx()
            val bottom = size.height - 6.dp.toPx()
            drawLine(
              color = if (isMajor) PureWhite else OpticalGray.copy(alpha = 0.5f),
              start = Offset(x, top),
              end = Offset(x, bottom),
              strokeWidth = if (isMajor) 1.6.dp.toPx() else 1.dp.toPx(),
              cap = StrokeCap.Round,
            )
          }
        }

        // Fixed amber needle
        drawLine(
          color = LeicaAmber,
          start = Offset(centerX, 2.dp.toPx()),
          end = Offset(centerX, size.height),
          strokeWidth = 2.4.dp.toPx(),
          cap = StrokeCap.Round,
        )
      }
    }
  }
}

private fun formatShutter(ns: Long?): String? {
  if (ns == null) return null
  val sec = ns / 1_000_000_000.0
  return if (sec >= 0.45) {
    String.format("%.1fs", sec)
  } else {
    val denom = (1_000_000_000.0 / ns.coerceAtLeast(1L)).roundToInt().coerceAtLeast(1)
    "1/$denom"
  }
}
