package com.example.camera.turbo

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.example.camera.model.TurboFrameMetrics
import java.io.File
import java.nio.ByteBuffer

/**
 * Native arm64-v8a C++ bridge (libtucana_turbo.so).
 *
 * Accelerates live luma peaking, fast O(1) optical bokeh blur, and bilinear
 * foreground/background compositing for Portrait mode. Falls back safely if
 * the .so is unavailable (e.g. JVM unit test environments).
 */
object TurboNativeBridge {
  private const val TAG = "TurboNativeBridge"
  private const val LIB_NAME = "tucana_turbo"
  private const val LIB_FILE = "libtucana_turbo.so"

  @Volatile
  var isNativeAvailable: Boolean = false
    private set

  @Volatile
  var loadedSourcePath: String? = null
    private set

  @Volatile
  private var attemptedLoad: Boolean = false

  fun ensureInitialized(context: Context): Boolean {
    if (attemptedLoad) return isNativeAvailable
    synchronized(this) {
      if (attemptedLoad) return isNativeAvailable
      attemptedLoad = true

      try {
        System.loadLibrary(LIB_NAME)
        isNativeAvailable = true
        loadedSourcePath = "System.loadLibrary($LIB_NAME)"
        Log.i(TAG, "Native arm64 library loaded via System.loadLibrary")
        return true
      } catch (_: Throwable) {
      }

      val appNativeDir = context.applicationInfo.nativeLibraryDir
      val apkParentDir = runCatching { File(context.applicationInfo.sourceDir).parent }.getOrNull()
      val candidatePaths = buildList {
        if (!appNativeDir.isNullOrBlank()) add("$appNativeDir/$LIB_FILE")
        if (!apkParentDir.isNullOrBlank()) {
          add("$apkParentDir/lib/arm64/$LIB_FILE")
          add("$apkParentDir/lib/arm64-v8a/$LIB_FILE")
          add("$apkParentDir/$LIB_FILE")
        }
        add("/system/system_ext/priv-app/Tucam/lib/arm64/$LIB_FILE")
        add("/system/priv-app/Tucam/lib/arm64/$LIB_FILE")
        add("/vendor/lib64/$LIB_FILE")
      }.distinct()

      for (path in candidatePaths) {
        try {
          val file = File(path)
          if (file.exists() && file.canRead()) {
            System.load(file.absolutePath)
            isNativeAvailable = true
            loadedSourcePath = file.absolutePath
            Log.i(TAG, "Native arm64 library loaded from $path")
            return true
          }
        } catch (t: Throwable) {
          Log.d(TAG, "Skipping candidate $path: ${t.message}")
        }
      }

      isNativeAvailable = false
      loadedSourcePath = null
      Log.i(TAG, "Native arm64 library absent — running with safe Kotlin fallback")
      return false
    }
  }

  fun analyzeLumaFrame(
    yPlane: ByteBuffer,
    width: Int,
    height: Int,
    rowStride: Int,
  ): TurboFrameMetrics {
    if (!isNativeAvailable) {
      return TurboFrameMetrics(libraryLoaded = false, librarySource = null)
    }

    return try {
      val histBuffer = IntArray(64)
      val peakBuffer = FloatArray(600)
      val pairCount = nativeAnalyzeLuma(yPlane, width, height, rowStride, histBuffer, peakBuffer)
        .coerceIn(0, 300)

      val maxBin = histBuffer.maxOrNull()?.coerceAtLeast(1) ?: 1
      val normalizedHist = histBuffer.map { (it.toFloat() / maxBin.toFloat()).coerceIn(0f, 1f) }
      val points = ArrayList<Pair<Float, Float>>(pairCount)
      for (i in 0 until pairCount) {
        val x = peakBuffer[i * 2].coerceIn(0f, 1f)
        val y = peakBuffer[i * 2 + 1].coerceIn(0f, 1f)
        points.add(x to y)
      }
      TurboFrameMetrics(
        libraryLoaded = true,
        librarySource = loadedSourcePath,
        histogramBins = normalizedHist,
        peakingPoints = points,
      )
    } catch (t: Throwable) {
      Log.w(TAG, "Turbo luma analysis failed safely: ${t.message}")
      TurboFrameMetrics(libraryLoaded = false, librarySource = null)
    }
  }

  fun blurBitmapRgba(bitmap: Bitmap, radius: Int, passes: Int = 3): Boolean {
    if (!isNativeAvailable) return false
    return runCatching {
      nativeBlurBitmapRgba(bitmap, radius.coerceIn(1, 72), passes.coerceIn(1, 4))
    }.getOrDefault(false)
  }

  fun compositeBokeh(
    sharpBitmap: Bitmap,
    blurBitmap: Bitmap,
    maskArray: FloatArray,
    maskWidth: Int,
    maskHeight: Int,
  ): Boolean {
    if (!isNativeAvailable) return false
    return runCatching {
      nativeCompositeBokeh(sharpBitmap, blurBitmap, maskArray, maskWidth, maskHeight)
    }.getOrDefault(false)
  }

  fun yuv420ToNv21(
    yPlane: ByteBuffer,
    uPlane: ByteBuffer,
    vPlane: ByteBuffer,
    width: Int,
    height: Int,
    yRowStride: Int,
    yPixelStride: Int,
    uRowStride: Int,
    uPixelStride: Int,
    vRowStride: Int,
    vPixelStride: Int,
    outNv21: ByteArray,
  ): Boolean {
    if (!isNativeAvailable) return false
    return runCatching {
      nativeYuv420ToNv21(
        yPlane, uPlane, vPlane,
        width, height,
        yRowStride, yPixelStride,
        uRowStride, uPixelStride,
        vRowStride, vPixelStride,
        outNv21,
      )
    }.getOrDefault(false)
  }

  @JvmStatic
  private external fun nativeAnalyzeLuma(
    yPlane: ByteBuffer,
    width: Int,
    height: Int,
    rowStride: Int,
    outHistogram: IntArray,
    outPeakingPoints: FloatArray,
  ): Int

  @JvmStatic
  private external fun nativeBlurBitmapRgba(
    bitmap: Bitmap,
    radius: Int,
    passes: Int,
  ): Boolean

  @JvmStatic
  private external fun nativeCompositeBokeh(
    sharpBitmap: Bitmap,
    blurBitmap: Bitmap,
    maskArray: FloatArray,
    maskWidth: Int,
    maskHeight: Int,
  ): Boolean

  @JvmStatic
  private external fun nativeYuv420ToNv21(
    yPlane: ByteBuffer,
    uPlane: ByteBuffer,
    vPlane: ByteBuffer,
    width: Int,
    height: Int,
    yRowStride: Int,
    yPixelStride: Int,
    uRowStride: Int,
    uPixelStride: Int,
    vRowStride: Int,
    vPixelStride: Int,
    outNv21: ByteArray,
  ): Boolean
}
