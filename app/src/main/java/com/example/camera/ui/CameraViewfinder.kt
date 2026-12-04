package com.example.camera.ui

import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.view.TextureView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import android.util.Range
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.example.camera.model.AspectRatioOption
import com.example.camera.model.CameraMode
import com.example.camera.model.TurboFrameMetrics
import com.example.ui.theme.GlassSurface
import com.example.ui.theme.LeicaAmber
import com.example.ui.theme.ObsidianBlack
import com.example.ui.theme.PureWhite
import com.example.ui.theme.TurboEmerald
import kotlin.math.roundToInt

@Composable
fun CameraViewfinder(
  aspectRatio: AspectRatioOption,
  mode: CameraMode,
  showGrid: Boolean,
  turboEnabled: Boolean,
  turboMetrics: TurboFrameMetrics,
  focusPointNormalized: Pair<Float, Float>?,
  exposureSteps: Int,
  aeCompRange: Range<Int>,
  aeCompStep: Float,
  previewSize: android.util.Size,
  isFrontCamera: Boolean,
  onSurfaceAvailable: (SurfaceTexture) -> Unit,
  onSurfaceDestroyed: () -> Unit,
  onTapToFocus: (Float, Float) -> Unit,
  onExposureChange: (Int, Boolean) -> Unit,
  modifier: Modifier = Modifier,
) {
  var textureViewRef by remember { mutableStateOf<TextureView?>(null) }
  val latestPreviewSize by rememberUpdatedState(previewSize)

  BoxWithConstraints(
    modifier = modifier
      .fillMaxSize()
      .background(ObsidianBlack),
    contentAlignment = Alignment.Center,
  ) {
    val maxW = maxWidth
    val maxH = maxHeight
    val targetRatio = aspectRatio.ratioValue
    val viewfinderModifier = if (targetRatio != null && maxW > 0.dp && maxH > 0.dp) {
      val maxRatio = maxW.value / maxH.value
      if (maxRatio > targetRatio) {
        Modifier
          .height(maxH)
          .width(maxH * targetRatio)
      } else {
        Modifier
          .width(maxW)
          .height(maxW / targetRatio)
      }
    } else {
      Modifier.fillMaxSize()
    }

    Box(
      modifier = viewfinderModifier
        .clip(RoundedCornerShape(if (aspectRatio == AspectRatioOption.FULL_SCREEN) 0.dp else 18.dp))
        .testTag("camera_viewfinder")
        .pointerInput(Unit) {
          detectTapGestures { offset ->
            val nx = (offset.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
            val ny = (offset.y / size.height.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
            onTapToFocus(nx, ny)
          }
        },
    ) {
      AndroidView(
        factory = { ctx ->
          TextureView(ctx).apply {
            isOpaque = true
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
              override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                applyCenterCropTransform(this@apply, width, height, latestPreviewSize)
                onSurfaceAvailable(surface)
              }

              override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
                applyCenterCropTransform(this@apply, width, height, latestPreviewSize)
              }

              override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                onSurfaceDestroyed()
                return true
              }

              override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
            }
            textureViewRef = this
          }
        },
        update = { view ->
          if (view.width > 0 && view.height > 0) {
            applyCenterCropTransform(view, view.width, view.height, previewSize)
          }
        },
        modifier = Modifier.fillMaxSize(),
      )

      // Portrait subtle depth vignette
      if (mode == CameraMode.PORTRAIT) {
        Box(
          modifier = Modifier
            .fillMaxSize()
            .background(
              Brush.radialGradient(
                colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.28f)),
                radius = 950f,
              )
            )
        )
      }

      // Rule of Thirds Grid strictly confined inside the clipped viewfinder frame
      if (showGrid) {
        Canvas(modifier = Modifier.fillMaxSize()) {
          val strokeW = 0.75.dp.toPx()
          val lineColor = PureWhite.copy(alpha = 0.24f)
          val thirdW = size.width / 3f
          val thirdH = size.height / 3f
          drawLine(lineColor, Offset(thirdW, 0f), Offset(thirdW, size.height), strokeW)
          drawLine(lineColor, Offset(thirdW * 2f, 0f), Offset(thirdW * 2f, size.height), strokeW)
          drawLine(lineColor, Offset(0f, thirdH), Offset(size.width, thirdH), strokeW)
          drawLine(lineColor, Offset(0f, thirdH * 2f), Offset(size.width, thirdH * 2f), strokeW)
        }
      }

      // Turbo C++ Focus Peaking Points Overlay
      if (turboEnabled && turboMetrics.libraryLoaded && turboMetrics.peakingPoints.isNotEmpty()) {
        Canvas(modifier = Modifier.fillMaxSize()) {
          val radius = 2.dp.toPx()
          for ((px, py) in turboMetrics.peakingPoints) {
            drawCircle(
              color = TurboEmerald.copy(alpha = 0.82f),
              radius = radius,
              center = Offset(px * size.width, py * size.height),
            )
          }
        }
      }

      // Tap-to-focus reticle + GCam vertical EV brightness slider
      AnimatedVisibility(
        visible = focusPointNormalized != null,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier.fillMaxSize(),
      ) {
        focusPointNormalized?.let { (nx, ny) ->
          val reticleSize = 68.dp
          val reticlePx = with(LocalDensity.current) { reticleSize.toPx() }
          val scale by animateFloatAsState(
            targetValue = 1f,
            animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
            label = "focus_reticle_scale",
          )
          BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val wPx = with(LocalDensity.current) { maxWidth.toPx() }
            val hPx = with(LocalDensity.current) { maxHeight.toPx() }
            val xOff = (nx * wPx - reticlePx / 2f).roundToInt().coerceIn(8, (wPx - reticlePx - 8).toInt().coerceAtLeast(8))
            val yOff = (ny * hPx - reticlePx / 2f).roundToInt().coerceIn(8, (hPx - reticlePx - 8).toInt().coerceAtLeast(8))
            Canvas(
              modifier = Modifier
                .offset { IntOffset(xOff, yOff) }
                .size(reticleSize)
                .scale(scale)
            ) {
              val stroke = 1.4.dp.toPx()
              drawRoundRect(
                color = LeicaAmber,
                cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                style = Stroke(width = stroke),
              )
              val tick = 6.dp.toPx()
              val cx = size.width / 2f
              val cy = size.height / 2f
              drawLine(LeicaAmber, Offset(cx, 0f), Offset(cx, tick), stroke)
              drawLine(LeicaAmber, Offset(cx, size.height - tick), Offset(cx, size.height), stroke)
              drawLine(LeicaAmber, Offset(0f, cy), Offset(tick, cy), stroke)
              drawLine(LeicaAmber, Offset(size.width - tick, cy), Offset(size.width, cy), stroke)
            }

            if (mode != CameraMode.PRO) {
              val sliderWidthPx = with(LocalDensity.current) { 34.dp.toPx() }
              val sliderHeightPx = with(LocalDensity.current) { 128.dp.toPx() }
              val placeOnLeft = xOff + reticlePx + sliderWidthPx + 24f > wPx
              val evX = if (placeOnLeft) {
                (xOff - sliderWidthPx - 14f).roundToInt().coerceAtLeast(8)
              } else {
                (xOff + reticlePx + 14f).roundToInt()
              }
              val evY = (yOff + reticlePx / 2f - sliderHeightPx / 2f)
                .roundToInt()
                .coerceIn(16, (hPx - sliderHeightPx - 16).toInt().coerceAtLeast(16))
              val minStep = aeCompRange.lower
              val maxStep = aeCompRange.upper
              val span = (maxStep - minStep).coerceAtLeast(1)
              val normEv = ((exposureSteps - minStep).toFloat() / span.toFloat()).coerceIn(0f, 1f)
              var dragNorm by remember(exposureSteps) { mutableFloatStateOf(normEv) }

              Box(
                modifier = Modifier
                  .offset { IntOffset(evX, evY) }
                  .width(34.dp)
                  .height(128.dp)
                  .clip(RoundedCornerShape(17.dp))
                  .background(Color(0x88101218))
                  .pointerInput(minStep, maxStep) {
                    detectVerticalDragGestures(
                      onDragStart = { dragNorm = normEv },
                      onVerticalDrag = { _, dragAmount ->
                        dragNorm = (dragNorm - dragAmount / sliderHeightPx).coerceIn(0f, 1f)
                        val targetStep = (minStep + dragNorm * span).roundToInt().coerceIn(minStep, maxStep)
                        onExposureChange(targetStep, true)
                      },
                      onDragEnd = {
                        val targetStep = (minStep + dragNorm * span).roundToInt().coerceIn(minStep, maxStep)
                        onExposureChange(targetStep, false)
                      },
                    )
                  }
                  .testTag("gcam_ev_slider"),
                contentAlignment = Alignment.Center,
              ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                  val trackX = size.width / 2f
                  val topY = 16.dp.toPx()
                  val bottomY = size.height - 16.dp.toPx()
                  drawLine(
                    color = PureWhite.copy(alpha = 0.28f),
                    start = Offset(trackX, topY),
                    end = Offset(trackX, bottomY),
                    strokeWidth = 2.dp.toPx(),
                    cap = StrokeCap.Round,
                  )
                  val thumbY = bottomY - normEv * (bottomY - topY)
                  drawLine(
                    color = LeicaAmber,
                    start = Offset(trackX, (topY + bottomY) / 2f),
                    end = Offset(trackX, thumbY),
                    strokeWidth = 2.4.dp.toPx(),
                    cap = StrokeCap.Round,
                  )
                  drawCircle(
                    color = LeicaAmber,
                    radius = 5.dp.toPx(),
                    center = Offset(trackX, thumbY),
                  )
                }
                Icon(
                  imageVector = Icons.Outlined.WbSunny,
                  contentDescription = stringResource(R.string.cd_ev_slider),
                  tint = LeicaAmber,
                  modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 4.dp)
                    .size(12.dp),
                )
              }
            }
          }
        }
      }
    }

    // Turbo Live Histogram HUD
    if (turboEnabled && turboMetrics.libraryLoaded && turboMetrics.histogramBins.isNotEmpty()) {
      Column(
        modifier = Modifier
          .align(Alignment.TopEnd)
          .statusBarsPadding()
          .padding(top = 66.dp, end = 16.dp)
          .clip(RoundedCornerShape(10.dp))
          .background(GlassSurface)
          .padding(horizontal = 10.dp, vertical = 6.dp),
      ) {
        Text(
          text = "TURBO HISTOGRAM",
          style = MaterialTheme.typography.labelSmall,
          color = TurboEmerald,
        )
        Canvas(
          modifier = Modifier
            .padding(top = 4.dp)
            .width(120.dp)
            .height(34.dp),
        ) {
          val bins = turboMetrics.histogramBins
          val barW = size.width / bins.size.coerceAtLeast(1)
          bins.forEachIndexed { idx, value ->
            val h = value * size.height
            drawRect(
              color = PureWhite.copy(alpha = 0.85f),
              topLeft = Offset(idx * barW, size.height - h),
              size = Size((barW * 0.82f).coerceAtLeast(1f), h),
            )
          }
        }
      }
    }
  }
}

/**
 * Exact CENTER_CROP matrix for TextureView in upright portrait orientation.
 * TextureView stretches the SurfaceTexture to fill (viewWidth x viewHeight) at scale (1,1).
 * Scaling by (bufferAspect/viewAspect, 1) or (1, viewAspect/bufferAspect) restores 1:1 pixels
 * while guaranteeing 100% full-bleed edge-to-edge coverage in FULL_SCREEN mode.
 */
private fun applyCenterCropTransform(
  view: TextureView,
  viewWidth: Int,
  viewHeight: Int,
  previewSize: android.util.Size,
) {
  if (viewWidth <= 0 || viewHeight <= 0 || previewSize.width <= 0 || previewSize.height <= 0) return
  val matrix = Matrix()
  val centerX = viewWidth / 2f
  val centerY = viewHeight / 2f

  val viewAspect = viewWidth.toFloat() / viewHeight.toFloat()
  val bufferAspect = previewSize.height.toFloat() / previewSize.width.toFloat()

  val sx: Float
  val sy: Float
  if (bufferAspect > viewAspect) {
    sx = bufferAspect / viewAspect
    sy = 1f
  } else {
    sx = 1f
    sy = viewAspect / bufferAspect
  }

  matrix.setScale(sx, sy, centerX, centerY)
  view.setTransform(matrix)
}
