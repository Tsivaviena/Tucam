package com.example.camera.turbo

import android.content.Context
import android.util.Log
import com.example.camera.model.TurboFrameMetrics
import java.io.File
import java.nio.ByteBuffer

/**
 * Optional "Turbo Mode" native C++ bridge.
 *
 * Designed to run with ZERO crash when libtucana_turbo.so is absent (user-mode testing or
 * standard builds) and automatically activate live histogram + focus peaking when the .so is
 * placed alongside the APK in /system/priv-app/Tucam/lib/arm64/ or APK jniLibs.
 *
 * Expected C++ JNI signature for future libtucana_turbo.so:
 *   extern "C" JNIEXPORT jint JNICALL
 *   Java_com_example_camera_turbo_TurboNativeBridge_nativeAnalyzeLuma(
 *       JNIEnv* env, jclass clazz,
 *       jobject yPlaneBuffer, jint width, jint height, jint rowStride,
 *       jintArray outHistogram64, jfloatArray outPeakingPointsXY);
 * Return value: number of valid (x, y) normalized point pairs written into outPeakingPointsXY.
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

      // 1. Standard linker resolution (APK jniLibs or system priv-app lib64 folder)
      try {
        System.loadLibrary(LIB_NAME)
        isNativeAvailable = true
        loadedSourcePath = "System.loadLibrary($LIB_NAME)"
        Log.i(TAG, "Turbo C++ library loaded via System.loadLibrary")
        return true
      } catch (_: Throwable) {
        // Expected when .so is not bundled yet
      }

      // 2. Probe side-by-side system directories safely
      val appNativeDir = context.applicationInfo.nativeLibraryDir
      val apkParentDir = runCatching { File(context.applicationInfo.sourceDir).parent }.getOrNull()
      val candidatePaths = buildList {
        if (!appNativeDir.isNullOrBlank()) add("$appNativeDir/$LIB_FILE")
        if (!apkParentDir.isNullOrBlank()) {
          add("$apkParentDir/lib/arm64/$LIB_FILE")
          add("$apkParentDir/lib/arm64-v8a/$LIB_FILE")
          add("$apkParentDir/$LIB_FILE")
        }
        add("/system/priv-app/Tucam/lib/arm64/$LIB_FILE")
        add("/system/system_ext/priv-app/Tucam/lib/arm64/$LIB_FILE")
        add("/vendor/lib64/$LIB_FILE")
      }.distinct()

      for (path in candidatePaths) {
        try {
          val file = File(path)
          if (file.exists() && file.canRead()) {
            System.load(file.absolutePath)
            isNativeAvailable = true
            loadedSourcePath = file.absolutePath
            Log.i(TAG, "Turbo C++ library loaded from $path")
            return true
          }
        } catch (t: Throwable) {
          Log.d(TAG, "Skipping candidate $path: ${t.message}")
        }
      }

      isNativeAvailable = false
      loadedSourcePath = null
      Log.i(TAG, "Turbo C++ library absent — running in safe standalone mode")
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
      val peakBuffer = FloatArray(600) // Up to 300 (x, y) normalized edge points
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
      Log.w(TAG, "Turbo native call failed safely: ${t.message}")
      isNativeAvailable = false
      TurboFrameMetrics(libraryLoaded = false, librarySource = null)
    }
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
}
