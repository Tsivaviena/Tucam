package com.example.camera.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.YuvImage
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.DngCreator
import android.hardware.camera2.TotalCaptureResult
import android.media.ExifInterface
import android.media.Image
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import com.example.camera.model.AspectRatioOption
import com.example.camera.model.CameraMode
import com.example.camera.model.PortraitBokehConfig
import com.example.camera.portrait.PortraitSegmentationProcessor
import com.example.camera.turbo.TucanaNativeSuite
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

class MediaStoreRepository(private val context: Context) {
  companion object {
    private const val TAG = "MediaStoreRepository"
    private const val TARGET_108MP_W = 12032
    private const val TARGET_108MP_H = 9024
  }

  private val dateFmt = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US)

  fun createTimestampName(prefix: String = "IMG"): String = "${prefix}_${dateFmt.format(Date())}"

  fun imageToNv21(yuvImage: Image): ByteArray? {
    val width = yuvImage.width
    val height = yuvImage.height
    val planes = yuvImage.planes
    if (planes.size < 3 || width < 2 || height < 2) return null

    val ySize = width * height
    val nv21 = ByteArray(ySize + ySize / 2)
    val yBuf = planes[0].buffer.duplicate().apply { rewind() }
    val uBuf = planes[1].buffer.duplicate().apply { rewind() }
    val vBuf = planes[2].buffer.duplicate().apply { rewind() }

    val nativeOk = TucanaNativeSuite.yuv420ToNv21(
      yPlane = yBuf,
      uPlane = uBuf,
      vPlane = vBuf,
      width = width,
      height = height,
      yRowStride = planes[0].rowStride,
      yPixelStride = planes[0].pixelStride,
      uRowStride = planes[1].rowStride,
      uPixelStride = planes[1].pixelStride,
      vRowStride = planes[2].rowStride,
      vPixelStride = planes[2].pixelStride,
      outNv21 = nv21,
    )
    if (!nativeOk) {
      kotlinYuv420ToNv21(yuvImage, nv21)
    }
    return nv21
  }

  fun saveYuvAsJpeg(
    yuvImage: Image,
    orientationDegrees: Int,
    baseName: String = createTimestampName("IMG_108MP"),
    mode: CameraMode = CameraMode.PHOTO,
    zoomRatio: Float = 1.0f,
  ): Uri? {
    val width = yuvImage.width
    val height = yuvImage.height
    val nv21 = imageToNv21(yuvImage) ?: return null
    if (width >= 6000 || mode == CameraMode.MP_108) {
      return saveSuperRes108MpBurst(
        framesNv21 = listOf(nv21),
        srcWidth = width,
        srcHeight = height,
        orientationDegrees = orientationDegrees,
        baseName = baseName,
      )
    }
    return saveNv21AsJpeg(
      nv21 = nv21,
      width = width,
      height = height,
      orientationDegrees = orientationDegrees,
      baseName = baseName,
      mode = mode,
      zoomRatio = zoomRatio,
    )
  }

  fun saveSuperRes108MpBurst(
    framesNv21: List<ByteArray>,
    srcWidth: Int,
    srcHeight: Int,
    orientationDegrees: Int,
    baseName: String = createTimestampName("IMG_108MP"),
  ): Uri? {
    if (framesNv21.isEmpty()) return null

    val frameCount = framesNv21.size.coerceAtMost(4)
    val ref = framesNv21[0]
    val shiftsQuarterPx = IntArray(frameCount * 2)
    val tmpShift = IntArray(4)

    for (i in 1 until frameCount) {
      val conf = TucanaNativeSuite.estimateGlobalShift(
        refNv21 = ref,
        movNv21 = framesNv21[i],
        width = srcWidth,
        height = srcHeight,
        maxShift = 24,
        outShiftDxDy = tmpShift,
      )
      if (conf >= 35) {
        shiftsQuarterPx[i * 2] = tmpShift[2]
        shiftsQuarterPx[i * 2 + 1] = tmpShift[3]
      }
    }

    val targetW = TARGET_108MP_W
    val targetH = TARGET_108MP_H
    val framesArray = framesNv21.take(frameCount).toTypedArray()

    val resolver = context.contentResolver
    val values = ContentValues().apply {
      put(MediaStore.Images.Media.DISPLAY_NAME, "$baseName.jpg")
      put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_DCIM}/Camera")
        put(MediaStore.Images.Media.IS_PENDING, 1)
      }
    }

    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
    val encodedOk = try {
      val nativeOk = resolver.openFileDescriptor(uri, "rw")?.use { pfd ->
        TucanaNativeSuite.drizzle108MpToFd(
          frames = framesArray,
          shiftsQuarterPx = shiftsQuarterPx,
          frameCount = frameCount,
          srcW = srcWidth,
          srcH = srcHeight,
          dstW = targetW,
          dstH = targetH,
          sharpenStrength = 0.44f,
          vibrantStrength = 0.65f,
          jpegQuality = 95,
          fd = pfd.fd,
        )
      } ?: false

      if (nativeOk) {
        true
      } else {
        // Streaming zero-OOM Kotlin JFIF fallback also writes full 12032x9024 JPEG
        resolver.openOutputStream(uri, "w")?.use { os ->
          StreamingJpegEncoder.encodeNv21UpscaledToStream(
            srcNv21 = ref,
            srcW = srcWidth,
            srcH = srcHeight,
            dstW = targetW,
            dstH = targetH,
            quality = 94,
            sharpenStrength = 0.36f,
            output = os,
          )
        } ?: false
      }
    } catch (t: Throwable) {
      Log.w(TAG, "108MP streaming encode failure: ${t.message}")
      false
    }

    if (!encodedOk) {
      runCatching { resolver.delete(uri, null, null) }
      return null
    }

    val exifSnapshot = ExifSnapshot(
      orientation = toExifOrientation(orientationDegrees),
      tags = mapOf(
        ExifInterface.TAG_MAKE to Build.MANUFACTURER.ifBlank { "Xiaomi" },
        ExifInterface.TAG_MODEL to Build.MODEL.ifBlank { "Mi Note 10" },
        ExifInterface.TAG_PIXEL_X_DIMENSION to targetW.toString(),
        ExifInterface.TAG_PIXEL_Y_DIMENSION to targetH.toString(),
      ),
    )
    runCatching {
      resolver.openFileDescriptor(uri, "rw")?.use { pfd ->
        writeExifSnapshot(pfd.fileDescriptor, exifSnapshot)
      }
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      values.clear()
      values.put(MediaStore.Images.Media.IS_PENDING, 0)
      runCatching { resolver.update(uri, values, null, null) }
    }
    return uri
  }

  fun saveNv21AsJpeg(
    nv21: ByteArray,
    width: Int,
    height: Int,
    orientationDegrees: Int,
    baseName: String,
    mode: CameraMode = CameraMode.PHOTO,
    zoomRatio: Float = 1.0f,
    quality: Int = 96,
  ): Uri? {
    when {
      mode == CameraMode.NIGHT -> TucanaNativeSuite.processNightNv21(nv21, width, height, 0.88f)
      mode != CameraMode.PRO -> TucanaNativeSuite.toneMapHdrNv21(nv21, width, height, 0.62f)
    }
    if (zoomRatio >= 2.0f && width <= 4200) {
      TucanaNativeSuite.enhanceTeleNv21(nv21, width, height, zoomRatio)
    }

    val outStream = ByteArrayOutputStream((width * height / 6).coerceIn(256_000, 32_000_000))
    val compressed = YuvImage(nv21, ImageFormat.NV21, width, height, null)
      .compressToJpeg(Rect(0, 0, width, height), quality, outStream)
    if (!compressed) return null

    val jpegBytes = outStream.toByteArray()
    val exifOrientation = toExifOrientation(orientationDegrees)
    return writeJpegToMediaStore(
      bytes = jpegBytes,
      baseName = baseName,
      exifSnapshot = ExifSnapshot(
        orientation = exifOrientation,
        tags = mapOf(
          ExifInterface.TAG_MAKE to Build.MANUFACTURER.ifBlank { "Xiaomi" },
          ExifInterface.TAG_MODEL to Build.MODEL.ifBlank { "Mi Note 10" },
        ),
      ),
    )
  }

  private fun kotlinYuv420ToNv21(image: Image, out: ByteArray) {
    val w = image.width
    val h = image.height
    val planes = image.planes
    val yBuf = planes[0].buffer.duplicate().apply { rewind() }
    val yRowStride = planes[0].rowStride
    val yPixelStride = planes[0].pixelStride
    var pos = 0
    if (yPixelStride == 1 && yRowStride == w) {
      yBuf.get(out, 0, w * h)
      pos = w * h
    } else {
      for (r in 0 until h) {
        val start = r * yRowStride
        for (c in 0 until w) {
          out[pos++] = yBuf.get(start + c * yPixelStride)
        }
      }
    }
    val uBuf = planes[1].buffer.duplicate().apply { rewind() }
    val vBuf = planes[2].buffer.duplicate().apply { rewind() }
    val uRowStride = planes[1].rowStride
    val vRowStride = planes[2].rowStride
    val uPixelStride = planes[1].pixelStride
    val vPixelStride = planes[2].pixelStride
    for (r in 0 until h / 2) {
      for (c in 0 until w / 2) {
        if (pos + 1 < out.size) {
          out[pos++] = vBuf.get(r * vRowStride + c * vPixelStride)
          out[pos++] = uBuf.get(r * uRowStride + c * uPixelStride)
        }
      }
    }
  }

  fun saveJpeg(
    bytes: ByteArray,
    baseName: String = createTimestampName("IMG"),
    targetAspectRatio: AspectRatioOption = AspectRatioOption.RATIO_4_3,
    fullScreenAspect: Float? = null,
    portraitBokeh: PortraitBokehConfig? = null,
    segmentationProcessor: PortraitSegmentationProcessor? = null,
    enableLeicaVibrant: Boolean = true,
    zoomRatio: Float = 1.0f,
  ): Uri? {
    val needsCrop = targetAspectRatio != AspectRatioOption.RATIO_4_3
    val needsBokeh = portraitBokeh != null && portraitBokeh.fNumber < 15.5f
    val applyLeicaNative = enableLeicaVibrant && TucanaNativeSuite.isEngineLoaded(TucanaNativeSuite.ENGINE_HDR)

    val exifSnapshot = if (needsCrop || needsBokeh || applyLeicaNative) readExifSnapshot(bytes) else null
    val processed = if (needsCrop || needsBokeh || applyLeicaNative) {
      processJpegBytes(
        bytes = bytes,
        targetAspectRatio = targetAspectRatio,
        fullScreenAspect = fullScreenAspect,
        portraitBokeh = if (needsBokeh) portraitBokeh else null,
        orientation = exifSnapshot?.orientation ?: ExifInterface.ORIENTATION_NORMAL,
        segmentationProcessor = segmentationProcessor,
        applyLeicaVibrant = applyLeicaNative,
        zoomRatio = zoomRatio,
      )
    } else {
      ProcessResult(bytes = bytes, normalizedToUpright = false)
    }

    val adjustedExif = if (exifSnapshot != null) {
      if (processed.normalizedToUpright) {
        exifSnapshot.copy(orientation = ExifInterface.ORIENTATION_NORMAL)
      } else {
        exifSnapshot
      }
    } else null

    return writeJpegToMediaStore(processed.bytes, baseName, adjustedExif)
  }

  private fun writeJpegToMediaStore(
    bytes: ByteArray,
    baseName: String,
    exifSnapshot: ExifSnapshot?,
  ): Uri? {
    val resolver = context.contentResolver
    val values = ContentValues().apply {
      put(MediaStore.Images.Media.DISPLAY_NAME, "$baseName.jpg")
      put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_DCIM}/Camera")
        put(MediaStore.Images.Media.IS_PENDING, 1)
      }
    }

    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
    return try {
      resolver.openOutputStream(uri)?.use { stream ->
        stream.write(bytes)
      } ?: run {
        resolver.delete(uri, null, null)
        return null
      }
      if (exifSnapshot != null) {
        runCatching {
          resolver.openFileDescriptor(uri, "rw")?.use { pfd ->
            writeExifSnapshot(pfd.fileDescriptor, exifSnapshot)
          }
        }
      }
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
      }
      uri
    } catch (_: Throwable) {
      resolver.delete(uri, null, null)
      null
    }
  }

  private data class ProcessResult(
    val bytes: ByteArray,
    val normalizedToUpright: Boolean,
  )

  private data class ExifSnapshot(
    val orientation: Int,
    val tags: Map<String, String>,
  )

  private fun readExifSnapshot(bytes: ByteArray): ExifSnapshot? = runCatching {
    val exif = ExifInterface(ByteArrayInputStream(bytes))
    val orientation = exif.getAttributeInt(
      ExifInterface.TAG_ORIENTATION,
      ExifInterface.ORIENTATION_NORMAL,
    )
    val keys = listOf(
      ExifInterface.TAG_MAKE,
      ExifInterface.TAG_MODEL,
      ExifInterface.TAG_DATETIME,
      ExifInterface.TAG_DATETIME_ORIGINAL,
      ExifInterface.TAG_DATETIME_DIGITIZED,
      ExifInterface.TAG_EXPOSURE_TIME,
      ExifInterface.TAG_F_NUMBER,
      "ISOSpeedRatings",
      ExifInterface.TAG_FOCAL_LENGTH,
      ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM,
      ExifInterface.TAG_WHITE_BALANCE,
      ExifInterface.TAG_FLASH,
    )
    val map = mutableMapOf<String, String>()
    for (k in keys) {
      exif.getAttribute(k)?.let { map[k] = it }
    }
    ExifSnapshot(orientation, map)
  }.getOrNull()

  private fun writeExifSnapshot(fd: java.io.FileDescriptor, snapshot: ExifSnapshot) {
    runCatching {
      val exif = ExifInterface(fd)
      exif.setAttribute(ExifInterface.TAG_ORIENTATION, snapshot.orientation.toString())
      for ((k, v) in snapshot.tags) {
        exif.setAttribute(k, v)
      }
      exif.saveAttributes()
    }
  }

  private fun processJpegBytes(
    bytes: ByteArray,
    targetAspectRatio: AspectRatioOption,
    fullScreenAspect: Float?,
    portraitBokeh: PortraitBokehConfig?,
    orientation: Int,
    segmentationProcessor: PortraitSegmentationProcessor?,
    applyLeicaVibrant: Boolean,
    zoomRatio: Float,
  ): ProcessResult {
    return runCatching {
      val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
      BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
      val rawW = boundsOpts.outWidth
      val rawH = boundsOpts.outHeight
      if (rawW <= 0 || rawH <= 0) return ProcessResult(bytes, false)

      // Skip full-bitmap RGBA Leica pass on massive 108MP HAL JPEGs to keep memory low
      val shouldRunLeicaBitmap = applyLeicaVibrant && rawW < 10000 && rawH < 10000
      val needsCrop = targetAspectRatio != AspectRatioOption.RATIO_4_3
      if (!needsCrop && portraitBokeh == null && !shouldRunLeicaBitmap) {
        return ProcessResult(bytes, false)
      }

      val isSwapped = orientation == ExifInterface.ORIENTATION_ROTATE_90 ||
        orientation == ExifInterface.ORIENTATION_ROTATE_270 ||
        orientation == ExifInterface.ORIENTATION_TRANSPOSE ||
        orientation == ExifInterface.ORIENTATION_TRANSVERSE

      val desiredUprightAspect = when (targetAspectRatio) {
        AspectRatioOption.RATIO_4_3 -> null
        AspectRatioOption.RATIO_16_9 -> 9f / 16f
        AspectRatioOption.FULL_SCREEN -> (fullScreenAspect ?: (9f / 19.5f)).coerceIn(0.38f, 0.72f)
      }

      val cropRect = if (desiredUprightAspect != null) {
        val desiredRawAspect = if (isSwapped) 1f / desiredUprightAspect else desiredUprightAspect
        val currentRawAspect = rawW.toFloat() / rawH.toFloat()
        if (abs(currentRawAspect - desiredRawAspect) < 0.015f) {
          Rect(0, 0, rawW, rawH)
        } else if (currentRawAspect > desiredRawAspect) {
          val targetW = (rawH * desiredRawAspect).roundToInt().coerceIn(2, rawW)
          val left = ((rawW - targetW) / 2).coerceAtLeast(0)
          Rect(left, 0, left + targetW, rawH)
        } else {
          val targetH = (rawW / desiredRawAspect).roundToInt().coerceIn(2, rawH)
          val top = ((rawH - targetH) / 2).coerceAtLeast(0)
          Rect(0, top, rawW, top + targetH)
        }
      } else {
        Rect(0, 0, rawW, rawH)
      }

      var decoded: Bitmap = if (cropRect.width() < rawW || cropRect.height() < rawH) {
        @Suppress("DEPRECATION")
        val decoder = BitmapRegionDecoder.newInstance(bytes, 0, bytes.size, false)
        try {
          decoder.decodeRegion(cropRect, BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inMutable = true
          })
        } finally {
          decoder.recycle()
        }
      } else {
        BitmapFactory.decodeByteArray(
          bytes,
          0,
          bytes.size,
          BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inMutable = true
          },
        )
      } ?: return ProcessResult(bytes, false)

      if (shouldRunLeicaBitmap) {
        val detail = if (zoomRatio >= 2.0f) 0.34f else 0.22f
        TucanaNativeSuite.enhanceBitmapLeicaVibrant(
          bitmap = decoded,
          toneStrength = 0.68f,
          detailBoost = detail,
        )
      }

      var normalizedToUpright = false
      if (portraitBokeh != null) {
        val upright = rotateBitmapToUpright(decoded, orientation)
        if (upright !== decoded) {
          decoded.recycle()
          decoded = upright
        }
        normalizedToUpright = true
        decoded = applyIntelligentPortraitBokeh(
          uprightBitmap = decoded,
          config = portraitBokeh,
          segmentationProcessor = segmentationProcessor,
        )
      }

      val out = ByteArrayOutputStream(bytes.size.coerceAtLeast(256_000))
      decoded.compress(Bitmap.CompressFormat.JPEG, 96, out)
      decoded.recycle()
      ProcessResult(out.toByteArray(), normalizedToUpright)
    }.getOrElse { ProcessResult(bytes, false) }
  }

  private fun rotateBitmapToUpright(bitmap: Bitmap, orientation: Int): Bitmap {
    val matrix = Matrix()
    when (orientation) {
      ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
      ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
      ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
      ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
      ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
      ExifInterface.ORIENTATION_TRANSPOSE -> {
        matrix.postRotate(90f)
        matrix.postScale(-1f, 1f)
      }
      ExifInterface.ORIENTATION_TRANSVERSE -> {
        matrix.postRotate(270f)
        matrix.postScale(-1f, 1f)
      }
      else -> return bitmap
    }
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
  }

  private fun applyIntelligentPortraitBokeh(
    uprightBitmap: Bitmap,
    config: PortraitBokehConfig,
    segmentationProcessor: PortraitSegmentationProcessor?,
  ): Bitmap {
    val strength = (5.4f / config.fNumber.coerceIn(1.4f, 16f)).coerceIn(0.25f, 3.85f)
    if (strength <= 0.25f) return uprightBitmap

    return runCatching {
      val stillMask = segmentationProcessor?.segmentStillBitmap(uprightBitmap)
      val maskW: Int
      val maskH: Int
      val maskFloats: FloatArray

      if (stillMask != null) {
        maskW = stillMask.width
        maskH = stillMask.height
        maskFloats = stillMask.confidence
      } else {
        maskW = 256
        maskH = 256
        maskFloats = FloatArray(maskW * maskH)
        val cx = config.subjectCenterX.coerceIn(0.1f, 0.9f)
        val cy = config.subjectCenterY.coerceIn(0.1f, 0.9f)
        val rx = config.subjectRadiusX.coerceIn(0.18f, 0.42f)
        val ry = config.subjectRadiusY.coerceIn(0.20f, 0.48f)
        for (y in 0 until maskH) {
          val v = y.toFloat() / (maskH - 1).toFloat()
          for (x in 0 until maskW) {
            val u = x.toFloat() / (maskW - 1).toFloat()
            val dx = (u - cx) / rx
            val dy = (v - cy) / ry
            val d = sqrt(dx * dx + dy * dy)
            val t = ((d - 0.62f) / 1.05f).coerceIn(0f, 1f)
            val smooth = t * t * (3f - 2f * t)
            maskFloats[y * maskW + x] = (1f - smooth).coerceIn(0f, 1f)
          }
        }
      }

      // High-res 1280px blur plane + 4-pass float32 Gaussian in libtucana_bokeh.so = zero pixelation
      val maxDim = max(uprightBitmap.width, uprightBitmap.height)
      val dsFactor = max(2, maxDim / 1280)
      val blurW = (uprightBitmap.width / dsFactor).coerceAtLeast(192)
      val blurH = (uprightBitmap.height / dsFactor).coerceAtLeast(192)
      val blurRadiusPx = (strength * 15.0f).roundToInt().coerceIn(5, 68)

      val workBlur = Bitmap.createScaledBitmap(uprightBitmap, blurW, blurH, true)
        .let { bmp ->
          if (bmp.config == Bitmap.Config.ARGB_8888 && bmp.isMutable) bmp
          else bmp.copy(Bitmap.Config.ARGB_8888, true).also { bmp.recycle() }
        }

      val nativeBlurred = TucanaNativeSuite.blurBitmapRgba(workBlur, blurRadiusPx, passes = 4)
      if (!nativeBlurred) {
        kotlinBoxBlurInPlace(workBlur, blurRadiusPx)
      }

      val fullBlur = Bitmap.createScaledBitmap(workBlur, uprightBitmap.width, uprightBitmap.height, true)
      workBlur.recycle()

      val mutableSharp = if (uprightBitmap.config == Bitmap.Config.ARGB_8888 && uprightBitmap.isMutable) {
        uprightBitmap
      } else {
        uprightBitmap.copy(Bitmap.Config.ARGB_8888, true).also { uprightBitmap.recycle() }
      }

      val nativeComposited = TucanaNativeSuite.compositeBokeh(
        sharpBitmap = mutableSharp,
        blurBitmap = fullBlur,
        maskArray = maskFloats,
        maskWidth = maskW,
        maskHeight = maskH,
      )
      if (!nativeComposited) {
        kotlinCompositeBokeh(mutableSharp, fullBlur, maskFloats, maskW, maskH)
      }
      fullBlur.recycle()
      mutableSharp
    }.getOrElse { uprightBitmap }
  }

  private fun kotlinBoxBlurInPlace(bitmap: Bitmap, radius: Int) {
    val w = bitmap.width
    val h = bitmap.height
    val pixels = IntArray(w * h)
    val tmp = IntArray(w * h)
    bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
    val r = radius.coerceIn(2, 32)
    val div = r * 2 + 1

    repeat(3) {
      for (y in 0 until h) {
        val rowOff = y * w
        var sumR = 0
        var sumG = 0
        var sumB = 0
        for (i in -r..r) {
          val p = pixels[rowOff + i.coerceIn(0, w - 1)]
          sumR += (p shr 16) and 0xFF
          sumG += (p shr 8) and 0xFF
          sumB += p and 0xFF
        }
        for (x in 0 until w) {
          tmp[rowOff + x] = (0xFF shl 24) or
            ((sumR / div) shl 16) or
            ((sumG / div) shl 8) or
            (sumB / div)
          val prev = pixels[rowOff + (x - r).coerceIn(0, w - 1)]
          val next = pixels[rowOff + (x + r + 1).coerceIn(0, w - 1)]
          sumR += ((next shr 16) and 0xFF) - ((prev shr 16) and 0xFF)
          sumG += ((next shr 8) and 0xFF) - ((prev shr 8) and 0xFF)
          sumB += (next and 0xFF) - (prev and 0xFF)
        }
      }
      for (x in 0 until w) {
        var sumR = 0
        var sumG = 0
        var sumB = 0
        for (i in -r..r) {
          val p = tmp[i.coerceIn(0, h - 1) * w + x]
          sumR += (p shr 16) and 0xFF
          sumG += (p shr 8) and 0xFF
          sumB += p and 0xFF
        }
        for (y in 0 until h) {
          pixels[y * w + x] = (0xFF shl 24) or
            ((sumR / div) shl 16) or
            ((sumG / div) shl 8) or
            (sumB / div)
          val prev = tmp[(y - r).coerceIn(0, h - 1) * w + x]
          val next = tmp[(y + r + 1).coerceIn(0, h - 1) * w + x]
          sumR += ((next shr 16) and 0xFF) - ((prev shr 16) and 0xFF)
          sumG += ((next shr 8) and 0xFF) - ((prev shr 8) and 0xFF)
          sumB += (next and 0xFF) - (prev and 0xFF)
        }
      }
    }
    bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
  }

  private fun kotlinCompositeBokeh(
    sharpBitmap: Bitmap,
    blurBitmap: Bitmap,
    mask: FloatArray,
    maskW: Int,
    maskH: Int,
  ) {
    val w = sharpBitmap.width
    val h = sharpBitmap.height
    val rowSharp = IntArray(w)
    val rowBlur = IntArray(w)
    val invW = 1f / max(1, w - 1).toFloat()
    val invH = 1f / max(1, h - 1).toFloat()

    for (y in 0 until h) {
      sharpBitmap.getPixels(rowSharp, 0, w, 0, y, w, 1)
      blurBitmap.getPixels(rowBlur, 0, w, 0, y, w, 1)
      val fy = (y * invH * (maskH - 1)).coerceIn(0f, (maskH - 1).toFloat())
      val y0 = fy.toInt()
      val y1 = min(y0 + 1, maskH - 1)
      val ty = fy - y0

      for (x in 0 until w) {
        val fx = (x * invW * (maskW - 1)).coerceIn(0f, (maskW - 1).toFloat())
        val x0 = fx.toInt()
        val x1 = min(x0 + 1, maskW - 1)
        val tx = fx - x0

        val m00 = mask[y0 * maskW + x0]
        val m10 = mask[y0 * maskW + x1]
        val m01 = mask[y1 * maskW + x0]
        val m11 = mask[y1 * maskW + x1]
        val conf = (m00 + (m10 - m00) * tx) + ((m01 + (m11 - m01) * tx) - (m00 + (m10 - m00) * tx)) * ty
        val t = ((conf - 0.24f) / 0.52f).coerceIn(0f, 1f)
        val fg = t * t * (3f - 2f * t)
        if (fg >= 0.996f) continue

        val s = rowSharp[x]
        val b = rowBlur[x]
        val sr = (s shr 16) and 0xFF
        val sg = (s shr 8) and 0xFF
        val sb = s and 0xFF
        val br = (b shr 16) and 0xFF
        val bg = (b shr 8) and 0xFF
        val bb = b and 0xFF

        val outR = (br + (sr - br) * fg).roundToInt().coerceIn(0, 255)
        val outG = (bg + (sg - bg) * fg).roundToInt().coerceIn(0, 255)
        val outB = (bb + (sb - bb) * fg).roundToInt().coerceIn(0, 255)
        rowSharp[x] = (0xFF shl 24) or (outR shl 16) or (outG shl 8) or outB
      }
      sharpBitmap.setPixels(rowSharp, 0, w, 0, y, w, 1)
    }
  }

  fun saveDng(
    characteristics: CameraCharacteristics,
    captureResult: TotalCaptureResult,
    rawImage: Image,
    orientationDegrees: Int,
    baseName: String = createTimestampName("RAW"),
  ): Uri? {
    val resolver = context.contentResolver
    val values = ContentValues().apply {
      put(MediaStore.Images.Media.DISPLAY_NAME, "$baseName.dng")
      put(MediaStore.Images.Media.MIME_TYPE, "image/x-adobe-dng")
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_DCIM}/Camera")
        put(MediaStore.Images.Media.IS_PENDING, 1)
      }
    }

    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
    return try {
      resolver.openOutputStream(uri)?.use { stream ->
        DngCreator(characteristics, captureResult).use { dngCreator ->
          dngCreator.setOrientation(toExifOrientation(orientationDegrees))
          dngCreator.writeImage(stream, rawImage)
        }
      } ?: run {
        resolver.delete(uri, null, null)
        return null
      }
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
      }
      uri
    } catch (_: Throwable) {
      resolver.delete(uri, null, null)
      null
    }
  }

  fun prepareVideoTarget(baseName: String = createTimestampName("VID")): Pair<Uri?, File?> {
    val resolver = context.contentResolver
    val values = ContentValues().apply {
      put(MediaStore.Video.Media.DISPLAY_NAME, "$baseName.mp4")
      put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_DCIM}/Camera")
        put(MediaStore.Video.Media.IS_PENDING, 1)
      }
    }
    val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
    val fallbackFile = if (uri == null) {
      File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES), "$baseName.mp4")
    } else null
    return uri to fallbackFile
  }

  fun finalizeVideo(uri: Uri?) {
    if (uri == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
    val values = ContentValues().apply {
      put(MediaStore.Video.Media.IS_PENDING, 0)
    }
    runCatching { context.contentResolver.update(uri, values, null, null) }
  }

  fun discardVideo(uri: Uri?, file: File?) {
    if (uri != null) {
      runCatching { context.contentResolver.delete(uri, null, null) }
    }
    if (file != null && file.exists()) {
      runCatching { file.delete() }
    }
  }

  fun queryLatestOwnMedia(): Pair<Uri, Boolean>? {
    val resolver = context.contentResolver
    var latestImg: Pair<Uri, Long>? = null
    var latestVid: Pair<Uri, Long>? = null

    runCatching {
      resolver.query(
        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
        arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DATE_ADDED),
        null,
        null,
        "${MediaStore.Images.Media.DATE_ADDED} DESC",
      )?.use { c ->
        if (c.moveToFirst()) {
          val id = c.getLong(0)
          val date = c.getLong(1)
          latestImg = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id) to date
        }
      }
    }

    runCatching {
      resolver.query(
        MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
        arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DATE_ADDED),
        null,
        null,
        "${MediaStore.Video.Media.DATE_ADDED} DESC",
      )?.use { c ->
        if (c.moveToFirst()) {
          val id = c.getLong(0)
          val date = c.getLong(1)
          latestVid = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id) to date
        }
      }
    }

    val img = latestImg
    val vid = latestVid
    return when {
      img != null && vid != null -> if (vid.second > img.second) vid.first to true else img.first to false
      img != null -> img.first to false
      vid != null -> vid.first to true
      else -> null
    }
  }

  private fun toExifOrientation(degrees: Int): Int {
    return when ((degrees % 360 + 360) % 360) {
      90 -> ExifInterface.ORIENTATION_ROTATE_90
      180 -> ExifInterface.ORIENTATION_ROTATE_180
      270 -> ExifInterface.ORIENTATION_ROTATE_270
      else -> ExifInterface.ORIENTATION_NORMAL
    }
  }
}
