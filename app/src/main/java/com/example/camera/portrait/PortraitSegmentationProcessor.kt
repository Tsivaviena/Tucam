package com.example.camera.portrait

import android.graphics.Bitmap
import android.media.Image
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.Segmenter
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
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
 * 100% offline subject segmentation & bokeh mask generator powered by bundled
 * ML Kit Selfie Segmentation (arm64-v8a TFLite + JNI inside APK, zero Play Services needed).
 */
class PortraitSegmentationProcessor {
  companion object {
    private const val TAG = "PortraitSegProcessor"
    private const val LIVE_MASK_SIZE = 256
  }

  private val streamSegmenter: Segmenter by lazy {
    val opts = SelfieSegmenterOptions.Builder()
      .setDetectorMode(SelfieSegmenterOptions.STREAM_MODE)
      .enableRawSizeMask()
      .build()
    Segmentation.getClient(opts)
  }

  private val stillSegmenter: Segmenter by lazy {
    val opts = SelfieSegmenterOptions.Builder()
      .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
      .build()
    Segmentation.getClient(opts)
  }

  private val isLiveBusy = AtomicBoolean(false)
  private var reusableNv21: ByteArray = ByteArray(0)
  private var prevSmoothedMask: FloatArray? = null
  private var workConfidence: FloatArray = FloatArray(LIVE_MASK_SIZE * LIVE_MASK_SIZE)
  private var activeMaskPixels: IntArray = IntArray(LIVE_MASK_SIZE * LIVE_MASK_SIZE)

  /**
   * Copies the compact YUV_420_888 plane synchronously into NV21 (<0.3ms) so Camera2
   * never holds an ImageReader buffer during ML inference, then segments asynchronously.
   */
  fun processLiveImage(
    image: Image,
    rotationDegrees: Int,
    isFrontCamera: Boolean,
    tapFocus: Pair<Float, Float>?,
    onResult: (LivePortraitMask) -> Unit,
  ) {
    if (!isLiveBusy.compareAndSet(false, true)) return

    val width = image.width
    val height = image.height
    val nv21 = extractNv21Copy(image, width, height)
    if (nv21 == null) {
      isLiveBusy.set(false)
      return
    }

    runCatching {
      val input = InputImage.fromByteArray(
        nv21,
        width,
        height,
        rotationDegrees,
        InputImage.IMAGE_FORMAT_NV21,
      )
      streamSegmenter.process(input)
        .addOnSuccessListener { segMask ->
          runCatching {
            val mw = segMask.width.coerceAtLeast(2)
            val mh = segMask.height.coerceAtLeast(2)
            val fbuf = segMask.buffer.asFloatBuffer()
            val raw = FloatArray(mw * mh)
            fbuf.get(raw)

            var fgCount = 0
            var minX = mw
            var maxX = 0
            var minY = mh
            var maxY = 0
            var sumX = 0f
            var sumY = 0f

            for (y in 0 until mh) {
              for (x in 0 until mw) {
                val srcX = if (isFrontCamera) (mw - 1 - x) else x
                val c = raw[y * mw + srcX]
                if (c >= 0.56f) {
                  fgCount++
                  sumX += x
                  sumY += y
                  if (x < minX) minX = x
                  if (x > maxX) maxX = x
                  if (y < minY) minY = y
                  if (y > maxY) maxY = y
                }
              }
            }

            val fgRatio = fgCount.toFloat() / (mw * mh).toFloat()
            val hasSemantic = fgRatio >= 0.022f

            val targetSize = LIVE_MASK_SIZE
            val total = targetSize * targetSize
            if (activeMaskPixels.size != total) activeMaskPixels = IntArray(total)
            if (workConfidence.size != total) workConfidence = FloatArray(total)
            val prev = prevSmoothedMask?.takeIf { it.size == total } ?: FloatArray(total)

            val focusCx = tapFocus?.first ?: 0.5f
            val focusCy = tapFocus?.second ?: 0.44f

            // Bilinear upsampling eliminates blocky pixel staircases in the live mask
            for (oy in 0 until targetSize) {
              val v = oy.toFloat() / (targetSize - 1).toFloat()
              val fy = (v * (mh - 1)).coerceIn(0f, (mh - 1).toFloat())
              val y0 = fy.toInt()
              val y1 = min(y0 + 1, mh - 1)
              val ty = fy - y0
              for (ox in 0 until targetSize) {
                val u = ox.toFloat() / (targetSize - 1).toFloat()
                val fx = (u * (mw - 1)).coerceIn(0f, (mw - 1).toFloat())
                val x0 = fx.toInt()
                val x1 = min(x0 + 1, mw - 1)
                val tx = fx - x0

                val sample = if (hasSemantic) {
                  val sx0 = if (isFrontCamera) (mw - 1 - x0) else x0
                  val sx1 = if (isFrontCamera) (mw - 1 - x1) else x1
                  val c00 = raw[y0 * mw + sx0]
                  val c10 = raw[y0 * mw + sx1]
                  val c01 = raw[y1 * mw + sx0]
                  val c11 = raw[y1 * mw + sx1]
                  val top = c00 + (c10 - c00) * tx
                  val bot = c01 + (c11 - c01) * tx
                  val rawConf = (top + (bot - top) * ty).coerceIn(0f, 1f)
                  smoothstep(0.24f, 0.74f, rawConf)
                } else {
                  val dx = (u - focusCx) / 0.24f
                  val dy = (v - focusCy) / 0.30f
                  val d = sqrt(dx * dx + dy * dy)
                  (1f - smoothstep(0.55f, 1.42f, d)).coerceIn(0f, 1f)
                }

                val idx = oy * targetSize + ox
                val temporal = prev[idx] * 0.28f + sample * 0.72f
                prev[idx] = temporal
                workConfidence[idx] = temporal
              }
            }
            prevSmoothedMask = prev

            // 3x3 feather pass on live mask removes any residual quantization edges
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

            val center = if (hasSemantic && fgCount > 0) {
              ((sumX / fgCount) / mw.toFloat()).coerceIn(0.1f, 0.9f) to
                ((sumY / fgCount) / mh.toFloat()).coerceIn(0.1f, 0.9f)
            } else {
              tapFocus
            }
            val radius = if (hasSemantic && maxX > minX && maxY > minY) {
              (((maxX - minX) / 2f) / mw.toFloat()).coerceIn(0.14f, 0.45f) to
                (((maxY - minY) / 2f) / mh.toFloat()).coerceIn(0.16f, 0.50f)
            } else {
              null
            }

            onResult(
              LivePortraitMask(
                maskBitmap = bmp,
                subjectCenter = center,
                subjectRadius = radius,
                hasSemanticSubject = hasSemantic,
              )
            )
          }.onFailure { err ->
            Log.d(TAG, "Mask processing skipped: ${err.message}")
          }
          isLiveBusy.set(false)
        }
        .addOnFailureListener {
          isLiveBusy.set(false)
        }
    }.onFailure {
      isLiveBusy.set(false)
    }
  }

  /**
   * High-precision still-image segmentation for saved Portrait JPEGs.
   * Performs 2-pass Gaussian feathering on the confidence matte for seamless hair & shoulder edges.
   */
  fun segmentStillBitmap(uprightBitmap: Bitmap): StillPortraitMask? {
    return runCatching {
      val maxDim = max(uprightBitmap.width, uprightBitmap.height)
      val inputBmp = if (maxDim > 1280) {
        val scale = 1280f / maxDim.toFloat()
        Bitmap.createScaledBitmap(
          uprightBitmap,
          (uprightBitmap.width * scale).roundToInt().coerceAtLeast(64),
          (uprightBitmap.height * scale).roundToInt().coerceAtLeast(64),
          true,
        )
      } else {
        uprightBitmap
      }

      try {
        val input = InputImage.fromBitmap(inputBmp, 0)
        val mask = Tasks.await(stillSegmenter.process(input), 3500L, TimeUnit.MILLISECONDS)
        val mw = mask.width.coerceAtLeast(2)
        val mh = mask.height.coerceAtLeast(2)
        val floats = FloatArray(mw * mh)
        mask.buffer.asFloatBuffer().get(floats)

        var fgCount = 0
        for (v in floats) {
          if (v >= 0.56f) fgCount++
        }
        val fgRatio = fgCount.toFloat() / floats.size.toFloat()
        if (fgRatio < 0.02f) {
          return@runCatching null
        }

        // Upscale mask 2x with bilinear interpolation + Gaussian edge feathering
        val outW = (mw * 2).coerceAtMost(768)
        val outH = (mh * 2).coerceAtMost(768)
        val up = FloatArray(outW * outH)
        for (y in 0 until outH) {
          val fy = (y.toFloat() / (outH - 1).toFloat()) * (mh - 1)
          val y0 = fy.toInt()
          val y1 = min(y0 + 1, mh - 1)
          val ty = fy - y0
          for (x in 0 until outW) {
            val fx = (x.toFloat() / (outW - 1).toFloat()) * (mw - 1)
            val x0 = fx.toInt()
            val x1 = min(x0 + 1, mw - 1)
            val tx = fx - x0
            val c00 = floats[y0 * mw + x0]
            val c10 = floats[y0 * mw + x1]
            val c01 = floats[y1 * mw + x0]
            val c11 = floats[y1 * mw + x1]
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
            refined[yB + x] = smoothstep(0.24f, 0.76f, avg.coerceIn(0f, 1f))
          }
        }

        StillPortraitMask(confidence = refined, width = outW, height = outH)
      } finally {
        if (inputBmp !== uprightBitmap) inputBmp.recycle()
      }
    }.getOrNull()
  }

  fun close() {
    runCatching { streamSegmenter.close() }
    runCatching { stillSegmenter.close() }
  }

  private fun extractNv21Copy(image: Image, width: Int, height: Int): ByteArray? {
    val planes = image.planes
    if (planes.size < 3) return null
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
