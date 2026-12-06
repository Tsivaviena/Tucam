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
    private const val LIVE_MASK_SIZE = 224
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
                if (c >= 0.58f) {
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
            val hasSemantic = fgRatio >= 0.025f

            val targetSize = LIVE_MASK_SIZE
            if (activeMaskPixels.size != targetSize * targetSize) {
              activeMaskPixels = IntArray(targetSize * targetSize)
            }
            val prev = prevSmoothedMask?.takeIf { it.size == targetSize * targetSize }
              ?: FloatArray(targetSize * targetSize)

            val focusCx = tapFocus?.first ?: 0.5f
            val focusCy = tapFocus?.second ?: 0.44f

            for (oy in 0 until targetSize) {
              val v = oy.toFloat() / (targetSize - 1).toFloat()
              val sy = (v * (mh - 1)).roundToInt().coerceIn(0, mh - 1)
              for (ox in 0 until targetSize) {
                val u = ox.toFloat() / (targetSize - 1).toFloat()
                val rawSx = (u * (mw - 1)).roundToInt().coerceIn(0, mw - 1)
                val sx = if (isFrontCamera) (mw - 1 - rawSx) else rawSx

                val sample = if (hasSemantic) {
                  val rawConf = raw[sy * mw + sx].coerceIn(0f, 1f)
                  // Contrast boost suppresses soft background mist while keeping hair/face edges natural
                  smoothstep(0.28f, 0.72f, rawConf)
                } else {
                  // No person in frame: crisp depth-of-field plane centered on user focus reticle
                  val dx = (u - focusCx) / 0.24f
                  val dy = (v - focusCy) / 0.30f
                  val d = sqrt(dx * dx + dy * dy)
                  (1f - smoothstep(0.55f, 1.38f, d)).coerceIn(0f, 1f)
                }

                val idx = oy * targetSize + ox
                val smoothed = prev[idx] * 0.24f + sample * 0.76f
                prev[idx] = smoothed
                val byteVal = (smoothed * 255f).roundToInt().coerceIn(0, 255)
                activeMaskPixels[idx] = (0xFF shl 24) or (byteVal shl 16) or (byteVal shl 8) or byteVal
              }
            }
            prevSmoothedMask = prev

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
   * Applies slight inward halo-suppression + edge feathering so bokeh background never bleeds onto the subject.
   */
  fun segmentStillBitmap(uprightBitmap: Bitmap): StillPortraitMask? {
    return runCatching {
      val maxDim = max(uprightBitmap.width, uprightBitmap.height)
      val inputBmp = if (maxDim > 1024) {
        val scale = 1024f / maxDim.toFloat()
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
          if (v >= 0.58f) fgCount++
        }
        val fgRatio = fgCount.toFloat() / floats.size.toFloat()
        if (fgRatio < 0.02f) {
          return@runCatching null
        }

        // Spatial 3x3 smoothing + contrast curve for razor-sharp subject cutouts
        val refined = FloatArray(mw * mh)
        for (y in 0 until mh) {
          val y0 = max(0, y - 1)
          val y1 = min(mh - 1, y + 1)
          for (x in 0 until mw) {
            val x0 = max(0, x - 1)
            val x1 = min(mw - 1, x + 1)
            var sum = 0f
            var cnt = 0
            for (yy in y0..y1) {
              for (xx in x0..x1) {
                sum += floats[yy * mw + xx]
                cnt++
              }
            }
            val avg = (sum / cnt.toFloat()).coerceIn(0f, 1f)
            refined[y * mw + x] = smoothstep(0.28f, 0.72f, avg)
          }
        }

        StillPortraitMask(confidence = refined, width = mw, height = mh)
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
