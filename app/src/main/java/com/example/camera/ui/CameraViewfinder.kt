package com.example.camera.ui

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.graphics.SurfaceTexture
import android.os.Build
import android.util.Range
import android.view.TextureView
import androidx.annotation.RequiresApi
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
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
import com.example.ui.theme.GlassSurface
import com.example.ui.theme.LeicaAmber
import com.example.ui.theme.ObsidianBlack
import com.example.ui.theme.PureWhite
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

private data class TransformCacheKey(
  val viewWidth: Int,
  val viewHeight: Int,
  val previewWidth: Int,
  val previewHeight: Int,
)

@Composable
fun CameraViewfinder(
  aspectRatio: AspectRatioOption,
  mode: CameraMode,
  isBusy: Boolean,
  focusPointNormalized: Pair<Float, Float>?,
  detectedFaceCenter: Pair<Float, Float>?,
  detectedFaceRadius: Pair<Float, Float>?,
  portraitMask: Bitmap?,
  portraitFNumber: Float,
  exposureSteps: Int,
  aeCompRange: Range<Int>,
  previewSize: android.util.Size,
  isFrontCamera: Boolean,
  zoomRatio: Float,
  minZoom: Float,
  maxZoom: Float,
  canPinchZoom: Boolean,
  onSurfaceAvailable: (SurfaceTexture) -> Unit,
  onSurfaceDestroyed: () -> Unit,
  onStreamStalled: () -> Unit,
  onScreenAspectMeasured: (Float) -> Unit,
  onTapToFocus: (Float, Float) -> Unit,
  onExposureChange: (Int, Boolean) -> Unit,
  onPinchZoom: (Float, Boolean) -> Unit,
  modifier: Modifier = Modifier,
) {
  val latestPreviewSize by rememberUpdatedState(previewSize)
  val latestZoomRatio by rememberUpdatedState(zoomRatio)
  val latestMinZoom by rememberUpdatedState(minZoom.coerceAtLeast(0.5f))
  val latestMaxZoom by rememberUpdatedState(maxZoom.coerceAtLeast(minZoom + 0.5f))
  val latestCanPinch by rememberUpdatedState(canPinchZoom && !isFrontCamera)
  val latestIsBusy by rememberUpdatedState(isBusy)
  val latestOnPinchZoom by rememberUpdatedState(onPinchZoom)
  val latestOnTapToFocus by rememberUpdatedState(onTapToFocus)
  val latestOnStreamStalled by rememberUpdatedState(onStreamStalled)
  var isPinchingZoom by remember { mutableStateOf(false) }
  var lastFrameTickMs by remember { mutableLongStateOf(0L) }

  // Watchdog: recovers automatically if HAL stops delivering frames after extended usage
  LaunchedEffect(Unit) {
    while (true) {
      delay(2500L)
      if (latestIsBusy) {
        lastFrameTickMs = System.currentTimeMillis()
        continue
      }
      val lastTick = lastFrameTickMs
      if (lastTick > 0L && System.currentTimeMillis() - lastTick > 4500L) {
        lastFrameTickMs = System.currentTimeMillis()
        latestOnStreamStalled()
      }
    }
  }

  val targetSubject = detectedFaceCenter ?: focusPointNormalized ?: (0.5f to 0.44f)
  val targetRadius = detectedFaceRadius ?: (0.24f to 0.30f)
  val smoothCx by animateFloatAsState(
    targetValue = targetSubject.first,
    animationSpec = spring(stiffness = Spring.StiffnessLow),
    label = "bokeh_cx",
  )
  val smoothCy by animateFloatAsState(
    targetValue = targetSubject.second,
    animationSpec = spring(stiffness = Spring.StiffnessLow),
    label = "bokeh_cy",
  )
  val smoothRx by animateFloatAsState(
    targetValue = targetRadius.first,
    animationSpec = spring(stiffness = Spring.StiffnessLow),
    label = "bokeh_rx",
  )
  val smoothRy by animateFloatAsState(
    targetValue = targetRadius.second,
    animationSpec = spring(stiffness = Spring.StiffnessLow),
    label = "bokeh_ry",
  )

  val shouldApplyShaderBokeh = mode == CameraMode.PORTRAIT && portraitFNumber < 15.5f
  val targetBlurRadius = if (shouldApplyShaderBokeh) {
    ((5.2f / portraitFNumber.coerceIn(1.4f, 16f)) * 10.5f).coerceIn(0f, 36f)
  } else {
    0f
  }
  val smoothBlurRadius by animateFloatAsState(
    targetValue = targetBlurRadius,
    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
    label = "bokeh_blur_radius",
  )

  BoxWithConstraints(
    modifier = modifier
      .fillMaxSize()
      .background(ObsidianBlack),
    contentAlignment = Alignment.Center,
  ) {
    val maxW = maxWidth
    val maxH = maxHeight
    val screenAspect = if (maxW > 0.dp && maxH > 0.dp) maxW.value / maxH.value else (9f / 19.5f)
    LaunchedEffect(screenAspect) {
      onScreenAspectMeasured(screenAspect)
    }
    val targetRatio = aspectRatio.ratioValue
    val (targetW, targetH) = if (targetRatio != null && maxW > 0.dp && maxH > 0.dp) {
      val maxRatio = maxW.value / maxH.value
      if (maxRatio > targetRatio) {
        (maxH * targetRatio) to maxH
      } else {
        maxW to (maxW / targetRatio)
      }
    } else {
      maxW to maxH
    }

    val animW by animateDpAsState(
      targetValue = targetW,
      animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow),
      label = "vf_width",
    )
    val animH by animateDpAsState(
      targetValue = targetH,
      animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow),
      label = "vf_height",
    )
    val animCorner by animateDpAsState(
      targetValue = if (aspectRatio == AspectRatioOption.FULL_SCREEN) 0.dp else 18.dp,
      animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
      label = "vf_corner",
    )

    Box(
      modifier = Modifier
        .width(animW)
        .height(animH)
        .clip(RoundedCornerShape(animCorner))
        .testTag("camera_viewfinder")
        .pointerInput(Unit) {
          val touchSlop = viewConfiguration.touchSlop
          awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            var multiTouchStarted = false
            var totalDragDist = 0f
            var lastSinglePos = down.position
            var pinchZoom = latestZoomRatio.coerceIn(latestMinZoom, latestMaxZoom)

            while (true) {
              val event = awaitPointerEvent()
              val pressedCount = event.changes.count { it.pressed }
              if (pressedCount >= 2 && latestCanPinch) {
                if (!multiTouchStarted) {
                  multiTouchStarted = true
                  pinchZoom = latestZoomRatio.coerceIn(latestMinZoom, latestMaxZoom)
                  isPinchingZoom = true
                }
                val zoomChange = event.calculateZoom()
                if (abs(zoomChange - 1f) > 0.002f) {
                  pinchZoom = (pinchZoom * zoomChange).coerceIn(latestMinZoom, latestMaxZoom)
                  latestOnPinchZoom(pinchZoom, true)
                }
                event.changes.forEach { it.consume() }
              } else if (!multiTouchStarted && pressedCount == 1) {
                val change = event.changes.firstOrNull { it.id == down.id }
                if (change != null) {
                  totalDragDist += (change.position - lastSinglePos).getDistance()
                  lastSinglePos = change.position
                }
              }

              if (event.changes.none { it.pressed }) {
                if (multiTouchStarted) {
                  isPinchingZoom = false
                  latestOnPinchZoom(pinchZoom, false)
                } else if (totalDragDist < touchSlop) {
                  val nx = (down.position.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                  val ny = (down.position.y / size.height.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                  latestOnTapToFocus(nx, ny)
                }
                break
              }
            }
          }
        },
    ) {
      AndroidView(
        factory = { ctx ->
          TextureView(ctx).apply {
            isOpaque = true
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
              override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                lastFrameTickMs = System.currentTimeMillis()
                applyCenterCropTransformIfChanged(this@apply, width, height, latestPreviewSize)
                onSurfaceAvailable(surface)
              }

              override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
                applyCenterCropTransformIfChanged(this@apply, width, height, latestPreviewSize)
              }

              override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                lastFrameTickMs = 0L
                onSurfaceDestroyed()
                return true
              }

              override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
                lastFrameTickMs = System.currentTimeMillis()
              }
            }
          }
        },
        update = { view ->
          @Suppress("UNUSED_VARIABLE")
          val wTrigger = animW.value
          @Suppress("UNUSED_VARIABLE")
          val hTrigger = animH.value
          if (view.width > 0 && view.height > 0) {
            applyCenterCropTransformIfChanged(view, view.width, view.height, previewSize)
          }
          applyPortraitBokehEffect(
            view = view,
            blurRadius = smoothBlurRadius,
            previewSize = previewSize,
            maskBitmap = portraitMask,
            subjectCenterX = smoothCx,
            subjectCenterY = smoothCy,
            subjectRadiusX = smoothRx,
            subjectRadiusY = smoothRy,
          )
        },
        modifier = Modifier.fillMaxSize(),
      )

      // Subtle subject bounding frame in Portrait mode when tracking a subject
      if (mode == CameraMode.PORTRAIT) {
        detectedFaceCenter?.let { (fx, fy) ->
          val rx = detectedFaceRadius?.first ?: 0.2f
          val ry = detectedFaceRadius?.second ?: 0.24f
          Canvas(modifier = Modifier.fillMaxSize()) {
            val boxW = (rx * 1.45f * size.width).coerceIn(58.dp.toPx(), size.width * 0.62f)
            val boxH = (ry * 1.45f * size.height).coerceIn(68.dp.toPx(), size.height * 0.62f)
            val left = (fx * size.width - boxW / 2f).coerceIn(8f, size.width - boxW - 8f)
            val top = (fy * size.height - boxH / 2f).coerceIn(8f, size.height - boxH - 8f)
            drawRoundRect(
              color = LeicaAmber.copy(alpha = 0.72f),
              topLeft = Offset(left, top),
              size = Size(boxW, boxH),
              cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx()),
              style = Stroke(width = 1.4.dp.toPx()),
            )
          }
        }
      }

      // Live Pinch Zoom Pill
      AnimatedVisibility(
        visible = isPinchingZoom,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier
          .align(Alignment.TopCenter)
          .padding(top = 18.dp),
      ) {
        Box(
          modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(GlassSurface)
            .padding(horizontal = 12.dp, vertical = 5.dp),
        ) {
          Text(
            text = if (zoomRatio >= 9.95f) "${zoomRatio.roundToInt()}x" else String.format("%.1fx", zoomRatio),
            style = MaterialTheme.typography.labelLarge,
            color = LeicaAmber,
          )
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
          val reticleScale = remember { Animatable(1.32f) }
          LaunchedEffect(nx, ny) {
            reticleScale.snapTo(1.32f)
            reticleScale.animateTo(
              targetValue = 1.0f,
              animationSpec = spring(dampingRatio = 0.58f, stiffness = Spring.StiffnessMedium),
            )
          }
          BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val wPx = with(LocalDensity.current) { maxWidth.toPx() }
            val hPx = with(LocalDensity.current) { maxHeight.toPx() }
            val xOff = (nx * wPx - reticlePx / 2f).roundToInt().coerceIn(8, (wPx - reticlePx - 8).toInt().coerceAtLeast(8))
            val yOff = (ny * hPx - reticlePx / 2f).roundToInt().coerceIn(8, (hPx - reticlePx - 8).toInt().coerceAtLeast(8))
            Canvas(
              modifier = Modifier
                .offset { IntOffset(xOff, yOff) }
                .size(reticleSize)
                .scale(reticleScale.value)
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
              val latestNormEv by rememberUpdatedState(normEv)
              var dragNorm by remember { mutableFloatStateOf(normEv) }

              Box(
                modifier = Modifier
                  .offset { IntOffset(evX, evY) }
                  .width(34.dp)
                  .height(128.dp)
                  .clip(RoundedCornerShape(17.dp))
                  .background(Color(0x88101218))
                  .pointerInput(minStep, maxStep) {
                    detectVerticalDragGestures(
                      onDragStart = { dragNorm = latestNormEv },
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
  }
}

private fun applyCenterCropTransformIfChanged(
  view: TextureView,
  viewWidth: Int,
  viewHeight: Int,
  previewSize: android.util.Size,
) {
  if (viewWidth <= 0 || viewHeight <= 0 || previewSize.width <= 0 || previewSize.height <= 0) return
  val key = TransformCacheKey(viewWidth, viewHeight, previewSize.width, previewSize.height)
  if (view.tag == key) return
  view.tag = key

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

/**
 * Semantic Mask AGSL Bokeh Shader (Android 13+):
 * Reads pixel-level subject confidence from ML Kit segmentation mask, suppresses
 * foreground color bleeding at subject edges, and renders circular highlight bloom.
 */
private const val PORTRAIT_BOKEH_MASKED_AGSL = """
uniform shader content;
uniform shader mask;
uniform float blurRadius;

half4 sampleTap(float2 coord, float2 off, float r, float centerBg, inout float wSum) {
    float2 tapPos = coord + off * r;
    half4 s = content.eval(tapPos);
    float tapFg = float(mask.eval(tapPos).r);
    float tapBg = 1.0 - smoothstep(0.28, 0.72, tapFg);
    float leakGuard = mix(0.05, 1.0, tapBg);
    half luma = dot(s.rgb, half3(0.299, 0.587, 0.114));
    float bloom = 1.0 + float(luma) * float(luma) * 1.45 * centerBg;
    float w = leakGuard * bloom;
    wSum += w;
    return s * w;
}

half4 main(float2 fragCoord) {
    half4 centerPx = content.eval(fragCoord);
    if (blurRadius <= 0.5) {
        return centerPx;
    }
    float fg = float(mask.eval(fragCoord).r);
    float bg = 1.0 - smoothstep(0.28, 0.72, fg);
    if (bg <= 0.02) {
        return centerPx;
    }
    float r = blurRadius * bg;
    half4 acc = centerPx;
    float wSum = 1.0;
    acc += sampleTap(fragCoord, float2( 0.35,  0.00), r, bg, wSum);
    acc += sampleTap(fragCoord, float2(-0.24,  0.34), r, bg, wSum);
    acc += sampleTap(fragCoord, float2( 0.04, -0.50), r, bg, wSum);
    acc += sampleTap(fragCoord, float2( 0.36,  0.47), r, bg, wSum);
    acc += sampleTap(fragCoord, float2(-0.65, -0.14), r, bg, wSum);
    acc += sampleTap(fragCoord, float2( 0.54, -0.49), r, bg, wSum);
    acc += sampleTap(fragCoord, float2(-0.18,  0.77), r, bg, wSum);
    acc += sampleTap(fragCoord, float2(-0.46, -0.71), r, bg, wSum);
    acc += sampleTap(fragCoord, float2( 0.89,  0.09), r, bg, wSum);
    acc += sampleTap(fragCoord, float2(-0.79,  0.48), r, bg, wSum);
    acc += sampleTap(fragCoord, float2( 0.31, -0.90), r, bg, wSum);
    acc += sampleTap(fragCoord, float2( 0.34,  0.94), r, bg, wSum);
    acc += sampleTap(fragCoord, float2(-0.94, -0.26), r, bg, wSum);
    acc += sampleTap(fragCoord, float2( 0.72,  0.65), r, bg, wSum);
    return acc / max(wSum, 0.001);
}
"""

private const val PORTRAIT_BOKEH_FALLBACK_AGSL = """
uniform shader content;
uniform float2 resolution;
uniform float2 focusCenter;
uniform float2 focusRadius;
uniform float blurRadius;

half4 sampleTap(float2 coord, float2 off, float r, inout float wSum) {
    half4 s = content.eval(coord + off * r);
    half luma = dot(s.rgb, half3(0.299, 0.587, 0.114));
    float w = 1.0 + float(luma) * float(luma) * 1.25;
    wSum += w;
    return s * w;
}

half4 main(float2 fragCoord) {
    if (blurRadius <= 0.5) {
        return content.eval(fragCoord);
    }
    float2 res = max(resolution, float2(1.0, 1.0));
    float2 uv = fragCoord / res;
    float2 d = (uv - focusCenter) / max(focusRadius, float2(0.10, 0.10));
    float dist = length(d);
    float mask = smoothstep(0.75, 1.75, dist);
    if (mask <= 0.02) {
        return content.eval(fragCoord);
    }
    float r = blurRadius * mask;
    half4 acc = content.eval(fragCoord);
    float wSum = 1.0;
    acc += sampleTap(fragCoord, float2( 0.35,  0.00), r, wSum);
    acc += sampleTap(fragCoord, float2(-0.24,  0.34), r, wSum);
    acc += sampleTap(fragCoord, float2( 0.04, -0.50), r, wSum);
    acc += sampleTap(fragCoord, float2( 0.36,  0.47), r, wSum);
    acc += sampleTap(fragCoord, float2(-0.65, -0.14), r, wSum);
    acc += sampleTap(fragCoord, float2( 0.54, -0.49), r, wSum);
    acc += sampleTap(fragCoord, float2(-0.18,  0.77), r, wSum);
    acc += sampleTap(fragCoord, float2(-0.46, -0.71), r, wSum);
    acc += sampleTap(fragCoord, float2( 0.89,  0.09), r, wSum);
    acc += sampleTap(fragCoord, float2(-0.79,  0.48), r, wSum);
    acc += sampleTap(fragCoord, float2( 0.31, -0.90), r, wSum);
    acc += sampleTap(fragCoord, float2( 0.34,  0.94), r, wSum);
    return acc / wSum;
}
"""

private var cachedMaskedShader: Any? = null
private var cachedFallbackShader: Any? = null
private var bokehShaderFailed: Boolean = false

private fun applyPortraitBokehEffect(
  view: TextureView,
  blurRadius: Float,
  previewSize: android.util.Size,
  maskBitmap: Bitmap?,
  subjectCenterX: Float,
  subjectCenterY: Float,
  subjectRadiusX: Float,
  subjectRadiusY: Float,
) {
  if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
  if (blurRadius <= 0.6f || view.width <= 0 || view.height <= 0 || bokehShaderFailed) {
    runCatching { view.setRenderEffect(null) }
    return
  }
  applyPortraitBokehEffectApi33(
    view = view,
    blurRadius = blurRadius,
    previewSize = previewSize,
    maskBitmap = maskBitmap,
    subjectCenterX = subjectCenterX,
    subjectCenterY = subjectCenterY,
    subjectRadiusX = subjectRadiusX,
    subjectRadiusY = subjectRadiusY,
  )
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun applyPortraitBokehEffectApi33(
  view: TextureView,
  blurRadius: Float,
  previewSize: android.util.Size,
  maskBitmap: Bitmap?,
  subjectCenterX: Float,
  subjectCenterY: Float,
  subjectRadiusX: Float,
  subjectRadiusY: Float,
) {
  runCatching {
    if (maskBitmap != null && !maskBitmap.isRecycled && maskBitmap.width > 0 && maskBitmap.height > 0) {
      val shader = (cachedMaskedShader as? RuntimeShader)
        ?: RuntimeShader(PORTRAIT_BOKEH_MASKED_AGSL).also { cachedMaskedShader = it }
      val maskShader = BitmapShader(maskBitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
      val vw = view.width.toFloat()
      val vh = view.height.toFloat()
      val scaleMatrix = Matrix().apply {
        setScale(vw / maskBitmap.width.toFloat(), vh / maskBitmap.height.toFloat())
        if (previewSize.width > 0 && previewSize.height > 0) {
          val viewAspect = vw / vh
          val bufferAspect = previewSize.height.toFloat() / previewSize.width.toFloat()
          val sx = if (bufferAspect > viewAspect) bufferAspect / viewAspect else 1f
          val sy = if (bufferAspect > viewAspect) 1f else viewAspect / bufferAspect
          postScale(sx, sy, vw / 2f, vh / 2f)
        }
      }
      maskShader.setLocalMatrix(scaleMatrix)
      shader.setInputShader("mask", maskShader)
      shader.setFloatUniform("blurRadius", blurRadius.coerceIn(0f, 36f))
      view.setRenderEffect(RenderEffect.createRuntimeShaderEffect(shader, "content"))
    } else {
      val shader = (cachedFallbackShader as? RuntimeShader)
        ?: RuntimeShader(PORTRAIT_BOKEH_FALLBACK_AGSL).also { cachedFallbackShader = it }
      shader.setFloatUniform("resolution", view.width.toFloat(), view.height.toFloat())
      shader.setFloatUniform("focusCenter", subjectCenterX.coerceIn(0.1f, 0.9f), subjectCenterY.coerceIn(0.1f, 0.9f))
      shader.setFloatUniform("focusRadius", subjectRadiusX.coerceIn(0.14f, 0.45f), subjectRadiusY.coerceIn(0.18f, 0.55f))
      shader.setFloatUniform("blurRadius", blurRadius.coerceIn(0f, 36f))
      view.setRenderEffect(RenderEffect.createRuntimeShaderEffect(shader, "content"))
    }
  }.onFailure {
    bokehShaderFailed = true
    runCatching { view.setRenderEffect(null) }
  }
}
