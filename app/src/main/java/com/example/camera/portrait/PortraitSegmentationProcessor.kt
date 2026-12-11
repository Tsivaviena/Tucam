package com.example.camera.portrait

import android.graphics.Bitmap
import android.media.Image
import android.util.Log
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class LivePortraitMask(
  val maskBitmap: Bitmap,
  val subjectCenter: Pair<Float, Float>?,
  val subjectRadius: Pair<Float, Float>?,
  val hasSemanticSubject: Boolean,
)

data class StillPortraitMask(
  val confidence: FloatArray,
  val width: Int,
  val height: Int,
)

/**
 * 100% pure-Kotlin offline subject saliency & portrait bokeh matte generator
 * (zero .so / JNI native libraries, safe for /system/priv-app execution on Android 16/17).
 */
class PortraitSegmentationProcessor {
  companion object {
    private const val TAG = "PortraitSegProcessor"
    private const val ANALYSIS_GRID = 96
    private const val LIVE_MASK_SIZE = 256
  }

  private val worker = Executors.newSingleThreadExecutor { r ->
    Thread(r, "TucamPurePortraitWorker").apply { isDaemon = true }
  }
  private val isClosed = AtomicBoolean(false)
  private val isLiveBusy = AtomicBoolean(false)

  private var reusableNv21: ByteArray = ByteArray(0)
  private var prevSmoothedMask: FloatArray? = null
  private var gridScores: FloatArray = FloatArray(ANALYSIS_GRID * ANALYSIS_GRID)
  private var gridLuma: FloatArray = FloatArray(ANALYSIS_GRID * ANALYSIS_GRID)
  private var workConfidence: FloatArray = FloatArray(LIVE_MASK_SIZE * LIVE_MASK_SIZE)
  private var activeMaskPixels: IntArray = IntArray(LIVE_MASK_SIZE * LIVE_MASK_SIZE)

  /**
   * Copies compact YUV_420_888 plane synchronously into NV21 (<0.3ms) so Camera2
   * never holds an ImageReader buffer, then computes a smooth pure-Kotlin bokeh matte.
   */
  fun processLiveImage(
    image: Image,
    rotationDegrees: Int,
    isFrontCamera: Boolean,
    tapFocus: Pair<Float, Float>?,
    onResult: (LivePortraitMask) -> Unit,
  ) {
    if (isClosed.get() || !isLiveBusy.compareAndSet(false, true)) return

    val width = image.width
    val height = image.height
    val nv21 = extractNv21Copy(image, width, height)
    if (nv21 == null) {
      isLiveBusy.set(false)
      return
    }
    val nv21Copy = nv21.copyOf()

    worker.execute {
      try {
        val g = ANALYSIS_GRID
        val yPlaneSize = width * height
        val focusCx = (tapFocus?.first ?: 0.50f).coerceIn(0.18f, 0.82f)
        val focusCy = (tapFocus?.second ?: 0.42f).coerceIn(0.18f, 0.78f)

        var skinCount = 0
        var skinSumX = 0f
        var skinSumY = 0f
        var minSkinX = g
        var maxSkinX = 0
        var minSkinY = g
        var maxSkinY = 0
        var coreLumaSum = 0f
        var coreLumaCount = 0

        for (gy in 0 until g) {
          val v = gy.toFloat() / (g - 1).toFloat()
          for (gx in 0 until g) {
            val u = gx.toFloat() / (g - 1).toFloat()
            val normX = if (isFrontCamera) (1f - u) else u
            val (sx, sy) = mapDisplayToSensor(
              dispU = normX,
              dispV = v,
              sensorW = width,
              sensorH = height,
              rotationDegrees = rotationDegrees,
            )
            val yVal = nv21Copy[sy * width + sx].toInt() and 0xFF
            val uvIdx = yPlaneSize + (sy shr 1) * width + (sx and 0xFFFE)
            val vChroma = if (uvIdx < nv21Copy.size) nv21Copy[uvIdx].toInt() and 0xFF else 128
            val uChroma = if (uvIdx + 1 < nv21Copy.size) nv21Copy[uvIdx + 1].toInt() and 0xFF else 128

            val lumaF = yVal / 255f
            gridLuma[gy * g + gx] = lumaF

            // Adaptive portrait skin-tone + warm central subject prior
            val isSkin = yVal > 42 && uChroma in 77..130 && vChroma in 132..178
            val dxFocus = (u - focusCx) / 0.30f
            val dyFocus = (v - focusCy) / 0.36f
            val radialFocus = sqrt(dxFocus * dxFocus + dyFocus * dyFocus)
            val inCentralSubjectZone = radialFocus < 1.15f

            if (isSkin && inCentralSubjectZone) {
              skinCount++
              skinSumX += u
              skinSumY += v
              if (gx < minSkinX) minSkinX = gx
              if (gx > maxSkinX) maxSkinX = gx
              if (gy < minSkinY) minSkinY = gy
              if (gy > maxSkinY) maxSkinY = gy
            }
            if (radialFocus < 0.42f) {
              coreLumaSum += lumaF
              coreLumaCount++
            }
          }
        }

        val skinRatio = skinCount.toFloat() / (g * g).toFloat()
        val hasSemanticSubject = skinRatio >= 0.018f
        val subjectCx = if (hasSemanticSubject && tapFocus == null) {
          (skinSumX / skinCount.toFloat()).coerceIn(0.22f, 0.78f)
        } else {
          focusCx
        }
        val subjectCy = if (hasSemanticSubject && tapFocus == null) {
          // Shift anchor slightly downward from face centroid to protect shoulders/torso
          ((skinSumY / skinCount.toFloat()) + 0.08f).coerceIn(0.24f, 0.72f)
        } else {
          focusCy
        }
        val coreLumaMean = if (coreLumaCount > 0) coreLumaSum / coreLumaCount else 0.5f

        val radiusX = if (hasSemanticSubject && maxSkinX > minSkinX) {
          max(0.23f, ((maxSkinX - minSkinX).toFloat() / g.toFloat()) * 0.95f).coerceIn(0.22f, 0.38f)
        } else {
          0.25f
        }
        val radiusY = if (hasSemanticSubject && maxSkinY > minSkinY) {
          max(0.28f, ((maxSkinY - minSkinY).toFloat() / g.toFloat()) * 1.15f).coerceIn(0.26f, 0.46f)
        } else {
          0.32f
        }

        for (gy in 0 until g) {
          val v = gy.toFloat() / (g - 1).toFloat()
          // Lower body widens naturally for shoulders
          val shoulderBoost = ((v - subjectCy).coerceIn(0f, 0.45f)) * 0.42f
          val effRx = radiusX + shoulderBoost
          for (gx in 0 until g) {
            val u = gx.toFloat() / (g - 1).toFloat()
            val idx = gy * g + gx
            val dx = (u - subjectCx) / effRx
            val dy = (v - subjectCy) / radiusY
            val dist = sqrt(dx * dx + dy * dy)
            val shapePrior = 1f - smoothstep(0.62f, 1.38f, dist)

            val lumaDiff = abs(gridLuma[idx] - coreLumaMean)
            val lumaSimilarity = exp(-lumaDiff * lumaDiff * 5.5f)
            val blended = (shapePrior * 0.80f + shapePrior * lumaSimilarity * 0.28f).coerceIn(0f, 1f)
            gridScores[idx] = smoothstep(0.18f, 0.82f, blended)
          }
        }

        val targetSize = LIVE_MASK_SIZE
        val total = targetSize * targetSize
        if (activeMaskPixels.size != total) activeMaskPixels = IntArray(total)
        if (workConfidence.size != total) workConfidence = FloatArray(total)
        val prev = prevSmoothedMask?.takeIf { it.size == total } ?: FloatArray(total)

        for (oy in 0 until targetSize) {
          val v = oy.toFloat() / (targetSize - 1).toFloat()
          val fy = (v * (g - 1)).coerceIn(0f, (g - 1).toFloat())
          val y0 = fy.toInt()
          val y1 = min(y0 + 1, g - 1)
          val ty = fy - y0
          for (ox in 0 until targetSize) {
            val u = ox.toFloat() / (targetSize - 1).toFloat()
            val fx = (u * (g - 1)).coerceIn(0f, (g - 1).toFloat())
            val x0 = fx.toInt()
            val x1 = min(x0 + 1, g - 1)
            val tx = fx - x0

            val c00 = gridScores[y0 * g + x0]
            val c10 = gridScores[y0 * g + x1]
            val c01 = gridScores[y1 * g + x0]
            val c11 = gridScores[y1 * g + x1]
            val top = c00 + (c10 - c00) * tx
            val bot = c01 + (c11 - c01) * tx
            val sample = (top + (bot - top) * ty).coerceIn(0f, 1f)

            val outIdx = oy * targetSize + ox
            val temporal = prev[outIdx] * 0.30f + sample * 0.70f
            prev[outIdx] = temporal
            workConfidence[outIdx] = temporal
          }
        }
        prevSmoothedMask = prev

        // 3x3 Gaussian feather pass
        for (oy in 0 until targetSize) {
          val yA = max(0, oy - 1) * targetSize
          val yB = oy * targetSize
          val yC = min(targetSize - 1, oy + 1) * targetSize
          for (ox in 0 until targetSize) {
            val xL = max(0, ox - 1)
            val xR = min(targetSize - 1, ox + 1)
            val blurred = (
              workConfidence[yA + xL] + workConfidence[yA + ox] * 2f + workConfidence[yA + xR] +
                workConfidence[yB + xL] * 2f + workConfidence[yB + ox] * 4f + workConfidence[yB + xR] * 2f +
                workConfidence[yC + xL] + workConfidence[yC + ox] * 2f + workConfidence[yC + xR]
              ) / 16f
            val byteVal = (blurred * 255f).roundToInt().coerceIn(0, 255)
            activeMaskPixels[yB + ox] = (0xFF shl 24) or (byteVal shl 16) or (byteVal shl 8) or byteVal
          }
        }

        val bmp = Bitmap.createBitmap(
          activeMaskPixels,
          targetSize,
          targetSize,
          Bitmap.Config.ARGB_8888,
        )

        onResult(
          LivePortraitMask(
            maskBitmap = bmp,
            subjectCenter = subjectCx to subjectCy,
            subjectRadius = radiusX to radiusY,
            hasSemanticSubject = hasSemanticSubject,
          )
        )
      } catch (t: Throwable) {
        Log.d(TAG, "Pure-Kotlin portrait frame skipped: ${t.message}")
      } finally {
        isLiveBusy.set(false)
      }
    }
  }

  /**
   * Pure-Kotlin still-image subject saliency & edge-feathered matte for saved Portrait JPEGs.
   */
  fun segmentStillBitmap(
    uprightBitmap: Bitmap,
    subjectCenterX: Float = 0.50f,
    subjectCenterY: Float = 0.44f,
    subjectRadiusX: Float = 0.25f,
    subjectRadiusY: Float = 0.32f,
  ): StillPortraitMask? {
    return runCatching {
      val maxDim = max(uprightBitmap.width, uprightBitmap.height).coerceAtLeast(1)
      val targetScale = min(1f, 160f / maxDim.toFloat())
      val workW = (uprightBitmap.width * targetScale).roundToInt().coerceIn(32, 192)
      val workH = (uprightBitmap.height * targetScale).roundToInt().coerceIn(32, 192)
      val small = Bitmap.createScaledBitmap(uprightBitmap, workW, workH, true)

      val pixels = IntArray(workW * workH)
      small.getPixels(pixels, 0, workW, 0, 0, workW, workH)
      if (small !== uprightBitmap) small.recycle()

      val cx = subjectCenterX.coerceIn(0.15f, 0.85f)
      val cy = subjectCenterY.coerceIn(0.15f, 0.82f)
      val rx = subjectRadiusX.coerceIn(0.18f, 0.42f)
      val ry = subjectRadiusY.coerceIn(0.20f, 0.48f)

      var coreLumaSum = 0f
      var coreCount = 0
      val lumaArr = FloatArray(workW * workH)
      val skinBoost = FloatArray(workW * workH)

      for (y in 0 until workH) {
        val v = y.toFloat() / (workH - 1).coerceAtLeast(1).toFloat()
        for (x in 0 until workW) {
          val u = x.toFloat() / (workW - 1).coerceAtLeast(1).toFloat()
          val idx = y * workW + x
          val p = pixels[idx]
          val r = (p shr 16) and 0xFF
          val g = (p shr 8) and 0xFF
          val b = p and 0xFF
          val luma = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
          lumaArr[idx] = luma

          val cb = (-0.1687f * r - 0.3313f * g + 0.5f * b + 128f).roundToInt()
          val cr = (0.5f * r - 0.4187f * g - 0.0813f * b + 128f).roundToInt()
          if (luma > 0.16f && cb in 77..130 && cr in 132..178) {
            skinBoost[idx] = 0.22f
          }

          val dx = (u - cx) / rx
          val dy = (v - cy) / ry
          if (dx * dx + dy * dy < 0.22f) {
            coreLumaSum += luma
            coreCount++
          }
        }
      }

      val coreLuma = if (coreCount > 0) coreLumaSum / coreCount else 0.5f
      val raw = FloatArray(workW * workH)
      for (y in 0 until workH) {
        val v = y.toFloat() / (workH - 1).coerceAtLeast(1).toFloat()
        val shoulderBoost = ((v - cy).coerceIn(0f, 0.45f)) * 0.40f
        val effRx = rx + shoulderBoost
        for (x in 0 until workW) {
          val u = x.toFloat() / (workW - 1).coerceAtLeast(1).toFloat()
          val idx = y * workW + x
          val dx = (u - cx) / effRx
          val dy = (v - cy) / ry
          val dist = sqrt(dx * dx + dy * dy)
          val basePrior = 1f - smoothstep(0.60f, 1.38f, dist)
          val lumaDiff = abs(lumaArr[idx] - coreLuma)
          val lumaMatch = exp(-lumaDiff * lumaDiff * 4.5f)
          raw[idx] = (basePrior * 0.78f + basePrior * (lumaMatch * 0.24f + skinBoost[idx]))
            .coerceIn(0f, 1f)
        }
      }

      val outW = (workW * 2).coerceAtMost(384)
      val outH = (workH * 2).coerceAtMost(384)
      val up = FloatArray(outW * outH)
      for (y in 0 until outH) {
        val fy = (y.toFloat() / (outH - 1).coerceAtLeast(1).toFloat()) * (workH - 1)
        val y0 = fy.toInt()
        val y1 = min(y0 + 1, workH - 1)
        val ty = fy - y0
        for (x in 0 until outW) {
          val fx = (x.toFloat() / (outW - 1).coerceAtLeast(1).toFloat()) * (workW - 1)
          val x0 = fx.toInt()
          val x1 = min(x0 + 1, workW - 1)
          val tx = fx - x0
          val c00 = raw[y0 * workW + x0]
          val c10 = raw[y0 * workW + x1]
          val c01 = raw[y1 * workW + x0]
          val c11 = raw[y1 * workW + x1]
          val top = c00 + (c10 - c00) * tx
          val bot = c01 + (c11 - c01) * tx
          up[y * outW + x] = (top + (bot - top) * ty).coerceIn(0f, 1f)
        }
      }

      val refined = FloatArray(outW * outH)
      for (y in 0 until outH) {
        val yA = max(0, y - 1) * outW
        val yB = y * outW
        val yC = min(outH - 1, y + 1) * outW
        for (x in 0 until outW) {
          val xL = max(0, x - 1)
          val xR = min(outW - 1, x + 1)
          val avg = (
            up[yA + xL] + up[yA + x] * 2f + up[yA + xR] +
              up[yB + xL] * 2f + up[yB + x] * 4f + up[yB + xR] * 2f +
              up[yC + xL] + up[yC + x] * 2f + up[yC + xR]
            ) / 16f
          refined[yB + x] = smoothstep(0.22f, 0.78f, avg.coerceIn(0f, 1f))
        }
      }

      StillPortraitMask(confidence = refined, width = outW, height = outH)
    }.getOrNull()
  }

  fun close() {
    if (isClosed.compareAndSet(false, true)) {
      worker.shutdown()
    }
  }

  private fun mapDisplayToSensor(
    dispU: Float,
    dispV: Float,
    sensorW: Int,
    sensorH: Int,
    rotationDegrees: Int,
  ): Pair<Int, Int> {
    val (su, sv) = when ((rotationDegrees % 360 + 360) % 360) {
      90 -> dispV to (1f - dispU)
      180 -> (1f - dispU) to (1f - dispV)
      270 -> (1f - dispV) to dispU
      else -> dispU to dispV
    }
    val sx = (su * (sensorW - 1)).roundToInt().coerceIn(0, sensorW - 1)
    val sy = (sv * (sensorH - 1)).roundToInt().coerceIn(0, sensorH - 1)
    return sx to sy
  }

  private fun extractNv21Copy(image: Image, width: Int, height: Int): ByteArray? {
    val planes = image.planes
    if (planes.size < 3 || width < 2 || height < 2) return null
    val ySize = width * height
    val uvSize = ySize / 2
    val needed = ySize + uvSize
    if (reusableNv21.size != needed) {
      reusableNv21 = ByteArray(needed)
    }
    val out = reusableNv21

    val yBuf = planes[0].buffer.duplicate()
    val yRowStride = planes[0].rowStride
    val yPixelStride = planes[0].pixelStride

    var pos = 0
    if (yPixelStride == 1 && yRowStride == width) {
      yBuf.position(0)
      yBuf.get(out, 0, ySize)
      pos = ySize
    } else {
      for (row in 0 until height) {
        val rowStart = row * yRowStride
        for (col in 0 until width) {
          out[pos++] = yBuf.get(rowStart + col * yPixelStride)
        }
      }
    }

    val uBuf = planes[1].buffer.duplicate()
    val vBuf = planes[2].buffer.duplicate()
    val uRowStride = planes[1].rowStride
    val vRowStride = planes[2].rowStride
    val uPixelStride = planes[1].pixelStride
    val vPixelStride = planes[2].pixelStride
    val halfH = height / 2
    val halfW = width / 2

    for (row in 0 until halfH) {
      for (col in 0 until halfW) {
        val vIdx = row * vRowStride + col * vPixelStride
        val uIdx = row * uRowStride + col * uPixelStride
        if (pos + 1 < needed) {
          out[pos++] = vBuf.get(vIdx)
          out[pos++] = uBuf.get(uIdx)
        }
      }
    }
    return out
  }

  private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
    val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
  }
}
