package com.example.camera.turbo

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.example.camera.model.TucanaLens
import com.example.camera.model.TurboFrameMetrics
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap

/**
 * Modular Native C++ arm64-v8a Suite for Xiaomi Mi Note 10 (tucana).
 *
 * Loads 10 dedicated shared libraries (.so):
 * 1. libtucana_core.so      — SIMD/NEON capabilities & registry
 * 2. libtucana_yuv.so       — NEON YUV_420_888 -> NV21 conversion & cropping
 * 3. libtucana_align.so     — Coarse-to-fine pyramid SAD burst aligner
 * 4. libtucana_remosaic.so  — Strip-based multi-frame 27MP -> 108MP reconstruction
 * 5. libtucana_bokeh.so     — 4-pass float32 linear Gaussian & dithered compositing
 * 6. libtucana_tele.so      — 2x/5x/50x tele edge enhancement & chroma anti-fringe
 * 7. libtucana_night.so     — Low-light bilateral denoise & shadow lift
 * 8. libtucana_hdr.so       — Local illumination tone mapping
 * 9. libtucana_luma.so      — Real-time 64-bin histogram & PRO focus peaking
 * 10. libtucana_sat.so      — Physical lens zoom hysteresis state machine
 *
 * Every module gracefully falls back to pure Kotlin in JVM/Robolectric tests.
 */
object TucanaNativeSuite {
  private const val TAG = "TucanaNativeSuite"

  const val ENGINE_CORE = "tucana_core"
  const val ENGINE_YUV = "tucana_yuv"
  const val ENGINE_ALIGN = "tucana_align"
  const val ENGINE_REMOSAIC = "tucana_remosaic"
  const val ENGINE_BOKEH = "tucana_bokeh"
  const val ENGINE_TELE = "tucana_tele"
  const val ENGINE_NIGHT = "tucana_night"
  const val ENGINE_HDR = "tucana_hdr"
  const val ENGINE_LUMA = "tucana_luma"
  const val ENGINE_SAT = "tucana_sat"

  val ALL_ENGINE_NAMES = listOf(
    ENGINE_CORE,
    ENGINE_YUV,
    ENGINE_ALIGN,
    ENGINE_REMOSAIC,
    ENGINE_BOKEH,
    ENGINE_TELE,
    ENGINE_NIGHT,
    ENGINE_HDR,
    ENGINE_LUMA,
    ENGINE_SAT,
  )

  private val loadedMap = ConcurrentHashMap<String, Boolean>()
  private val sourceMap = ConcurrentHashMap<String, String>()

  @Volatile
  private var attemptedLoad: Boolean = false

  val loadedCount: Int
    get() = ALL_ENGINE_NAMES.count { loadedMap[it] == true }

  val totalCount: Int
    get() = ALL_ENGINE_NAMES.size

  val isNativeAvailable: Boolean
    get() = loadedCount > 0

  val loadedSourcePath: String?
    get() = sourceMap[ENGINE_CORE] ?: sourceMap.values.firstOrNull()

  fun isEngineLoaded(name: String): Boolean = loadedMap[name] == true

  fun ensureInitialized(context: Context): Boolean {
    if (attemptedLoad) return isNativeAvailable
    synchronized(this) {
      if (attemptedLoad) return isNativeAvailable
      attemptedLoad = true

      val appNativeDir = context.applicationInfo.nativeLibraryDir
      val apkParentDir = runCatching { File(context.applicationInfo.sourceDir).parent }.getOrNull()

      for (libName in ALL_ENGINE_NAMES) {
        val loadedFrom = tryLoadSingleLibrary(libName, appNativeDir, apkParentDir)
        if (loadedFrom != null) {
          loadedMap[libName] = true
          sourceMap[libName] = loadedFrom
        } else {
          loadedMap[libName] = false
        }
      }

      Log.i(TAG, "Initialized $loadedCount/$totalCount native tucana C++ engines")
      return isNativeAvailable
    }
  }

  private fun tryLoadSingleLibrary(
    libName: String,
    appNativeDir: String?,
    apkParentDir: String?,
  ): String? {
    try {
      System.loadLibrary(libName)
      return "System.loadLibrary($libName)"
    } catch (_: Throwable) {
    }

    val libFile = "lib$libName.so"
    val candidatePaths = buildList {
      if (!appNativeDir.isNullOrBlank()) add("$appNativeDir/$libFile")
      if (!apkParentDir.isNullOrBlank()) {
        add("$apkParentDir/lib/arm64/$libFile")
        add("$apkParentDir/lib/arm64-v8a/$libFile")
        add("$apkParentDir/$libFile")
      }
      add("/system/priv-app/Tucam/lib/arm64/$libFile")
      add("/system/system_ext/priv-app/Tucam/lib/arm64/$libFile")
      add("/vendor/lib64/$libFile")
    }.distinct()

    for (path in candidatePaths) {
      try {
        val file = File(path)
        if (file.exists() && file.canRead()) {
          System.load(file.absolutePath)
          return file.absolutePath
        }
      } catch (t: Throwable) {
        Log.d(TAG, "Skipping candidate $path: ${t.message}")
      }
    }
    return null
  }

  fun getCoreInfo(): Int {
    if (!isEngineLoaded(ENGINE_CORE)) return 0
    return runCatching { nativeCoreEngineInfo() }.getOrDefault(0)
  }

  fun analyzeLumaFrame(
    yPlane: ByteBuffer,
    width: Int,
    height: Int,
    rowStride: Int,
  ): TurboFrameMetrics {
    if (!isEngineLoaded(ENGINE_LUMA)) {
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
        points.add(peakBuffer[i * 2].coerceIn(0f, 1f) to peakBuffer[i * 2 + 1].coerceIn(0f, 1f))
      }
      TurboFrameMetrics(
        libraryLoaded = true,
        librarySource = sourceMap[ENGINE_LUMA],
        histogramBins = normalizedHist,
        peakingPoints = points,
      )
    } catch (t: Throwable) {
      Log.w(TAG, "Native luma analysis failed safely: ${t.message}")
      TurboFrameMetrics(libraryLoaded = false, librarySource = null)
    }
  }

  fun blurBitmapRgba(bitmap: Bitmap, radius: Int, passes: Int = 4): Boolean {
    if (!isEngineLoaded(ENGINE_BOKEH)) return false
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
    if (!isEngineLoaded(ENGINE_BOKEH)) return false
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
    if (!isEngineLoaded(ENGINE_YUV)) return false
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

  fun estimateGlobalShift(
    refNv21: ByteArray,
    movNv21: ByteArray,
    width: Int,
    height: Int,
    maxShift: Int = 24,
    outShiftDxDy: IntArray,
  ): Int {
    if (!isEngineLoaded(ENGINE_ALIGN)) {
      if (outShiftDxDy.size >= 2) {
        outShiftDxDy[0] = 0
        outShiftDxDy[1] = 0
      }
      return 0
    }
    return runCatching {
      nativeEstimateGlobalShift(refNv21, movNv21, width, height, maxShift, outShiftDxDy)
    }.getOrDefault(0)
  }

  fun superRes108MpNv21(
    frames: Array<ByteArray>,
    shiftsDxDy: IntArray,
    frameCount: Int,
    srcW: Int,
    srcH: Int,
    dstW: Int,
    dstH: Int,
    sharpenStrength: Float,
    outNv21: ByteArray,
  ): Boolean {
    if (!isEngineLoaded(ENGINE_REMOSAIC)) return false
    return runCatching {
      nativeSuperRes108MpNv21(
        frames,
        shiftsDxDy,
        frameCount,
        srcW,
        srcH,
        dstW,
        dstH,
        sharpenStrength,
        outNv21,
      )
    }.getOrDefault(false)
  }

  fun drizzle108MpToFd(
    frames: Array<ByteArray>,
    shiftsQuarterPx: IntArray,
    frameCount: Int,
    srcW: Int,
    srcH: Int,
    dstW: Int,
    dstH: Int,
    sharpenStrength: Float = 0.42f,
    vibrantStrength: Float = 0.65f,
    jpegQuality: Int = 95,
    fd: Int,
  ): Boolean {
    if (!isEngineLoaded(ENGINE_REMOSAIC) || fd < 0) return false
    return runCatching {
      nativeDrizzle108MpToFd(
        frames,
        shiftsQuarterPx,
        frameCount,
        srcW,
        srcH,
        dstW,
        dstH,
        sharpenStrength,
        vibrantStrength,
        jpegQuality,
        fd,
      )
    }.getOrDefault(false)
  }

  fun enhanceTeleNv21(
    nv21: ByteArray,
    width: Int,
    height: Int,
    zoomFactor: Float,
  ): Boolean {
    if (!isEngineLoaded(ENGINE_TELE)) return false
    return runCatching {
      nativeEnhanceTeleNv21(nv21, width, height, zoomFactor)
    }.getOrDefault(false)
  }

  fun processNightNv21(
    nv21: ByteArray,
    width: Int,
    height: Int,
    strength: Float = 0.85f,
  ): Boolean {
    if (!isEngineLoaded(ENGINE_NIGHT)) return false
    return runCatching {
      nativeProcessNightNv21(nv21, width, height, strength)
    }.getOrDefault(false)
  }

  fun toneMapHdrNv21(
    nv21: ByteArray,
    width: Int,
    height: Int,
    strength: Float = 0.72f,
  ): Boolean {
    if (!isEngineLoaded(ENGINE_HDR)) return false
    return runCatching {
      nativeToneMapHdrNv21(nv21, width, height, strength)
    }.getOrDefault(false)
  }

  fun enhanceBitmapLeicaVibrant(
    bitmap: Bitmap,
    toneStrength: Float = 0.68f,
    detailBoost: Float = 0.24f,
  ): Boolean {
    if (!isEngineLoaded(ENGINE_HDR)) return false
    return runCatching {
      nativeEnhanceBitmapLeicaVibrant(bitmap, toneStrength, detailBoost)
    }.getOrDefault(false)
  }

  fun selectPhysicalLensForZoom(
    zoomRatio: Float,
    currentLens: TucanaLens,
    hasUw: Boolean,
    has2x: Boolean,
    has5x: Boolean,
  ): TucanaLens {
    val curOrd = when (currentLens) {
      TucanaLens.ULTRA_WIDE -> 0
      TucanaLens.MAIN -> 1
      TucanaLens.TELE_2X -> 2
      TucanaLens.TELE_5X -> 3
      else -> 1
    }
    val chosenOrd = if (isEngineLoaded(ENGINE_SAT)) {
      runCatching {
        nativeSelectPhysicalLensForZoom(zoomRatio, curOrd, hasUw, has2x, has5x)
      }.getOrElse {
        kotlinSelectPhysicalLensForZoom(zoomRatio, curOrd, hasUw, has2x, has5x)
      }
    } else {
      kotlinSelectPhysicalLensForZoom(zoomRatio, curOrd, hasUw, has2x, has5x)
    }
    return when (chosenOrd) {
      0 -> if (hasUw) TucanaLens.ULTRA_WIDE else TucanaLens.MAIN
      2 -> if (has2x) TucanaLens.TELE_2X else TucanaLens.MAIN
      3 -> if (has5x) TucanaLens.TELE_5X else if (has2x) TucanaLens.TELE_2X else TucanaLens.MAIN
      else -> TucanaLens.MAIN
    }
  }

  private fun kotlinSelectPhysicalLensForZoom(
    zoomRatio: Float,
    cur: Int,
    hasUw: Boolean,
    has2x: Boolean,
    has5x: Boolean,
  ): Int {
    if (hasUw) {
      if (cur == 0) {
        if (zoomRatio < 1.04f) return 0
      } else if (zoomRatio < 0.96f) {
        return 0
      }
    }
    if (has5x) {
      if (cur == 3) {
        if (zoomRatio >= 4.72f) return 3
      } else if (zoomRatio >= 4.92f) {
        return 3
      }
    }
    if (has2x) {
      if (cur == 2) {
        if (zoomRatio >= 1.90f && (!has5x || zoomRatio < 4.92f)) return 2
      } else if (zoomRatio >= 1.96f && (!has5x || zoomRatio < 4.92f)) {
        return 2
      }
    }
    return 1
  }

  @JvmStatic private external fun nativeCoreEngineInfo(): Int
  @JvmStatic private external fun nativeCoreBenchNeon(data: ByteArray, length: Int): Long
  @JvmStatic private external fun nativeYuv420ToNv21(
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
  @JvmStatic private external fun nativeCopyCropNv21(
    srcNv21: ByteArray,
    srcW: Int,
    srcH: Int,
    cropX: Int,
    cropY: Int,
    cropW: Int,
    cropH: Int,
    outNv21: ByteArray,
  ): Boolean
  @JvmStatic private external fun nativeEstimateGlobalShift(
    refNv21: ByteArray,
    movNv21: ByteArray,
    width: Int,
    height: Int,
    maxShift: Int,
    outShiftDxDy: IntArray,
  ): Int
  @JvmStatic private external fun nativeSuperRes108MpNv21(
    frames: Array<ByteArray>,
    shiftsDxDy: IntArray,
    frameCount: Int,
    srcW: Int,
    srcH: Int,
    dstW: Int,
    dstH: Int,
    sharpenStrength: Float,
    outNv21: ByteArray,
  ): Boolean
  @JvmStatic private external fun nativeDrizzle108MpToFd(
    frames: Array<ByteArray>,
    shiftsQuarterPx: IntArray,
    frameCount: Int,
    srcW: Int,
    srcH: Int,
    dstW: Int,
    dstH: Int,
    sharpenStrength: Float,
    vibrantStrength: Float,
    jpegQuality: Int,
    fd: Int,
  ): Boolean
  @JvmStatic private external fun nativeBlurBitmapRgba(
    bitmap: Bitmap,
    radius: Int,
    passes: Int,
  ): Boolean
  @JvmStatic private external fun nativeCompositeBokeh(
    sharpBitmap: Bitmap,
    blurBitmap: Bitmap,
    maskArray: FloatArray,
    maskWidth: Int,
    maskHeight: Int,
  ): Boolean
  @JvmStatic private external fun nativeEnhanceTeleNv21(
    nv21: ByteArray,
    width: Int,
    height: Int,
    zoomFactor: Float,
  ): Boolean
  @JvmStatic private external fun nativeProcessNightNv21(
    nv21: ByteArray,
    width: Int,
    height: Int,
    strength: Float,
  ): Boolean
  @JvmStatic private external fun nativeToneMapHdrNv21(
    nv21: ByteArray,
    width: Int,
    height: Int,
    strength: Float,
  ): Boolean
  @JvmStatic private external fun nativeEnhanceBitmapLeicaVibrant(
    bitmap: Bitmap,
    toneStrength: Float,
    detailBoost: Float,
  ): Boolean
  @JvmStatic private external fun nativeAnalyzeLuma(
    yPlane: ByteBuffer,
    width: Int,
    height: Int,
    rowStride: Int,
    outHistogram: IntArray,
    outPeakingPoints: FloatArray,
  ): Int
  @JvmStatic private external fun nativeSelectPhysicalLensForZoom(
    zoomRatio: Float,
    currentLensOrdinal: Int,
    hasUw: Boolean,
    has2x: Boolean,
    has5x: Boolean,
  ): Int
}
