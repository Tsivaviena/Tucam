package com.example.camera.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.DngCreator
import android.hardware.camera2.TotalCaptureResult
import android.media.ExifInterface
import android.media.Image
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.renderscript.Allocation
import android.renderscript.Element
import android.renderscript.RenderScript
import android.renderscript.ScriptIntrinsicBlur
import com.example.camera.model.AspectRatioOption
import com.example.camera.model.PortraitBokehConfig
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

class MediaStoreRepository(private val context: Context) {
  private val fileFormat = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US)

  fun createTimestampName(prefix: String = "IMG"): String =
    "${prefix}_${fileFormat.format(Date())}"

  fun saveJpeg(
    bytes: ByteArray,
    baseName: String = createTimestampName("IMG"),
    targetAspectRatio: AspectRatioOption = AspectRatioOption.RATIO_4_3,
    fullScreenAspect: Float? = null,
    portraitBokeh: PortraitBokehConfig? = null,
  ): Uri? {
    val shouldProcess = targetAspectRatio != AspectRatioOption.RATIO_4_3 || portraitBokeh != null
    val needsExifCopy = shouldProcess
    val capturedExif = if (needsExifCopy) readExifSnapshot(bytes) else null
    val finalBytes = if (shouldProcess) {
      processJpegBytes(
        bytes = bytes,
        targetAspectRatio = targetAspectRatio,
        fullScreenAspect = fullScreenAspect,
        portraitBokeh = portraitBokeh,
        orientation = capturedExif?.orientation ?: ExifInterface.ORIENTATION_NORMAL,
      )
    } else {
      bytes
    }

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
      resolver.openOutputStream(uri)?.use { it.write(finalBytes) }
      if (capturedExif != null && finalBytes !== bytes) {
        resolver.openFileDescriptor(uri, "rw")?.use { pfd ->
          writeExifSnapshot(pfd.fileDescriptor, capturedExif)
        }
      }
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
      }
      uri
    } catch (t: Throwable) {
      resolver.delete(uri, null, null)
      null
    }
  }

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
  ): ByteArray {
    return runCatching {
      val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
      BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
      val rawW = boundsOpts.outWidth
      val rawH = boundsOpts.outHeight
      if (rawW <= 0 || rawH <= 0) return bytes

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
        // Compute crop rect in raw buffer coordinates so EXIF orientation remains valid.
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

      val decoded: Bitmap = if (cropRect.width() < rawW || cropRect.height() < rawH) {
        @Suppress("DEPRECATION")
        val decoder = BitmapRegionDecoder.newInstance(bytes, 0, bytes.size, false)
        try {
          decoder.decodeRegion(cropRect, BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
          })
        } finally {
          decoder.recycle()
        }
      } else {
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
      } ?: return bytes

      val outputBitmap = if (portraitBokeh != null) {
        applyPortraitDepthBokeh(decoded, portraitBokeh, orientation)
      } else {
        decoded
      }

      val out = ByteArrayOutputStream(bytes.size.coerceAtLeast(256_000))
      outputBitmap.compress(Bitmap.CompressFormat.JPEG, 96, out)
      if (outputBitmap !== decoded) outputBitmap.recycle()
      decoded.recycle()
      out.toByteArray()
    }.getOrElse { bytes }
  }

  private fun applyPortraitDepthBokeh(
    source: Bitmap,
    config: PortraitBokehConfig,
    orientation: Int,
  ): Bitmap {
    // Map normalized upright center to raw buffer coordinates.
    val (rawCx, rawCy, rawRx, rawRy) = when (orientation) {
      ExifInterface.ORIENTATION_ROTATE_90 -> Quad(
        config.subjectCenterY,
        1f - config.subjectCenterX,
        config.subjectRadiusY,
        config.subjectRadiusX,
      )
      ExifInterface.ORIENTATION_ROTATE_270 -> Quad(
        1f - config.subjectCenterY,
        config.subjectCenterX,
        config.subjectRadiusY,
        config.subjectRadiusX,
      )
      ExifInterface.ORIENTATION_ROTATE_180 -> Quad(
        1f - config.subjectCenterX,
        1f - config.subjectCenterY,
        config.subjectRadiusX,
        config.subjectRadiusY,
      )
      else -> Quad(
        config.subjectCenterX,
        config.subjectCenterY,
        config.subjectRadiusX,
        config.subjectRadiusY,
      )
    }

    val blurStrength = ((4.5f / config.fNumber.coerceIn(1.4f, 16f)) * 18f).coerceIn(0f, 24f)
    if (blurStrength < 1.5f) return source

    return runCatching {
      val maxDim = max(source.width, source.height)
      val dsFactor = max(2, maxDim / 960)
      val smallW = (source.width / dsFactor).coerceAtLeast(64)
      val smallH = (source.height / dsFactor).coerceAtLeast(64)
      val small = Bitmap.createScaledBitmap(source, smallW, smallH, true)

      @Suppress("DEPRECATION")
      val rs = RenderScript.create(context)
      try {
        val allocIn = Allocation.createFromBitmap(rs, small)
        val allocOut = Allocation.createTyped(rs, allocIn.type)
        val script = ScriptIntrinsicBlur.create(rs, Element.U8_4(rs))
        script.setRadius(blurStrength.coerceIn(1f, 25f))
        script.setInput(allocIn)
        script.forEach(allocOut)
        allocOut.copyTo(small)
        allocIn.destroy()
        allocOut.destroy()
        script.destroy()
      } finally {
        rs.destroy()
      }

      val fullBlur = Bitmap.createScaledBitmap(small, source.width, source.height, true)
      small.recycle()

      val result = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
      val canvas = Canvas(result)
      canvas.drawBitmap(fullBlur, 0f, 0f, null)
      fullBlur.recycle()

      // Keep sharp foreground inside subject ellipse and blend smoothly to background blur.
      val sharpLayer = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
      val sharpCanvas = Canvas(sharpLayer)
      sharpCanvas.drawBitmap(source, 0f, 0f, null)

      val cx = rawCx * source.width
      val cy = rawCy * source.height
      val radius = max(
        rawRx * source.width * 1.45f,
        rawRy * source.height * 1.45f,
      ).coerceAtLeast(min(source.width, source.height) * 0.25f)

      val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        shader = RadialGradient(
          cx,
          cy,
          radius,
          intArrayOf(0xFFFFFFFF.toInt(), 0xEEFFFFFF.toInt(), 0x00FFFFFF),
          floatArrayOf(0f, 0.55f, 1f),
          Shader.TileMode.CLAMP,
        )
      }
      sharpCanvas.drawRect(0f, 0f, source.width.toFloat(), source.height.toFloat(), maskPaint)
      canvas.drawBitmap(sharpLayer, 0f, 0f, null)
      sharpLayer.recycle()
      result
    }.getOrElse { source }
  }

  private data class Quad(val cx: Float, val cy: Float, val rx: Float, val ry: Float)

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
          val exifOrientation = when ((orientationDegrees % 360 + 360) % 360) {
            90 -> android.media.ExifInterface.ORIENTATION_ROTATE_90
            180 -> android.media.ExifInterface.ORIENTATION_ROTATE_180
            270 -> android.media.ExifInterface.ORIENTATION_ROTATE_270
            else -> android.media.ExifInterface.ORIENTATION_NORMAL
          }
          dngCreator.setOrientation(exifOrientation)
          dngCreator.writeImage(stream, rawImage)
        }
      }
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
      }
      uri
    } catch (t: Throwable) {
      resolver.delete(uri, null, null)
      null
    }
  }

  fun prepareVideoTarget(): Pair<Uri?, File?> {
    val name = "${createTimestampName("VID")}.mp4"
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val values = ContentValues().apply {
        put(MediaStore.Video.Media.DISPLAY_NAME, name)
        put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
        put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_DCIM}/Camera")
        put(MediaStore.Video.Media.IS_PENDING, 1)
      }
      val uri = context.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
      if (uri != null) return uri to null
    }
    val fallbackFile = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES), name)
    return null to fallbackFile
  }

  fun finalizeVideo(uri: Uri?) {
    if (uri != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val values = ContentValues().apply {
        put(MediaStore.Video.Media.IS_PENDING, 0)
      }
      runCatching { context.contentResolver.update(uri, values, null, null) }
    }
  }

  fun discardVideo(uri: Uri?, file: File?) {
    if (uri != null) {
      runCatching { context.contentResolver.delete(uri, null, null) }
    }
    file?.let { runCatching { it.delete() } }
  }

  fun queryLatestOwnMedia(): Pair<Uri, Boolean>? {
    return runCatching {
      val projection = arrayOf(MediaStore.Files.FileColumns._ID, MediaStore.Files.FileColumns.MEDIA_TYPE)
      val selection =
        "${MediaStore.Files.FileColumns.MEDIA_TYPE}=? OR ${MediaStore.Files.FileColumns.MEDIA_TYPE}=?"
      val args = arrayOf(
        MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
        MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString(),
      )
      val sortOrder = "${MediaStore.Files.FileColumns.DATE_ADDED} DESC"
      context.contentResolver.query(
        MediaStore.Files.getContentUri("external"),
        projection,
        selection,
        args,
        sortOrder,
      )?.use { cursor ->
        if (cursor.moveToFirst()) {
          val id = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID))
          val type = cursor.getInt(cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE))
          val isVideo = type == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
          val baseUri = if (isVideo) {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
          } else {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
          }
          ContentUris.withAppendedId(baseUri, id) to isVideo
        } else {
          null
        }
      }
    }.getOrNull()
  }
}
