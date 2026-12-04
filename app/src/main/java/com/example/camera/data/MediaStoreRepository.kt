package com.example.camera.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.DngCreator
import android.hardware.camera2.TotalCaptureResult
import android.media.Image
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MediaStoreRepository(private val context: Context) {
  private val fileFormat = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US)

  fun createTimestampName(prefix: String = "IMG"): String =
    "${prefix}_${fileFormat.format(Date())}"

  fun saveJpeg(bytes: ByteArray, baseName: String = createTimestampName("IMG")): Uri? {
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
      resolver.openOutputStream(uri)?.use { it.write(bytes) }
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
