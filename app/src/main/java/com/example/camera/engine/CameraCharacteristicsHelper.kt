package com.example.camera.engine

import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.params.RggbChannelVector
import android.media.MediaRecorder
import android.os.Build
import android.util.Range
import android.util.Size
import com.example.camera.model.AspectRatioOption
import com.example.camera.model.CameraMode
import com.example.camera.model.SensorCapabilities
import com.example.camera.model.TucanaLens
import com.example.camera.model.VideoQualityOption
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow

data class HighRes108Plan(
  val size: Size,
  val imageFormat: Int,
  val useQcfaSession: Boolean,
  val tier: Int,
)

object CameraCharacteristicsHelper {

  private val probedIdsCache = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
  private val blockedIdsCache = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

  fun markCameraBlocked(id: String) {
    if (id != "0" && id != "1") {
      blockedIdsCache.add(id)
    }
  }

  fun isCameraBlocked(id: String): Boolean = blockedIdsCache.contains(id)

  fun clearBlockedCache() {
    blockedIdsCache.clear()
  }

  fun discoverReachableIds(cameraManager: CameraManager): List<String> {
    val listed = runCatching { cameraManager.cameraIdList.toList() }.getOrElse { emptyList() }
    val extras = listOf("2", "3", "4", "5", "6", "10").filter { id ->
      id !in listed && !isCameraBlocked(id) && probedIdsCache.getOrPut(id) {
        runCatching { cameraManager.getCameraCharacteristics(id) }.isSuccess
      }
    }
    return (listed + extras)
      .filterNot { isCameraBlocked(it) }
      .distinct()
  }

  /**
   * Calibrated directly against tucana HAL dumpsys:
   * - ID 10 (SAT) handles continuous 1.0x..50.0x zoom smoothly in PHOTO and VIDEO without sensor reopens.
   * - ID 3 (IMX350) handles ultra-wide 0.6x..0.99x.
   * - ID 4 (OV02A10) handles Macro.
   * - ID 0 (S5KHMX) handles 108 MP QCFA, NIGHT, PRO 1x, and safe fallback.
   * - ID 6 (Bokeh role 60) handles rear Portrait when available, else physical lens.
   * - ID 1 (S5KGD1) handles 32 MP Selfie.
   */
  fun resolveTargetCameraId(
    cameraManager: CameraManager,
    mode: CameraMode,
    lens: TucanaLens,
    useLogicalSat: Boolean = false,
    enable108Mp: Boolean = false,
  ): String? {
    val available = discoverReachableIds(cameraManager)
    if (available.isEmpty()) return null

    if (lens == TucanaLens.SELFIE) {
      if ("1" in available) return "1"
      return findByFacing(cameraManager, available, CameraCharacteristics.LENS_FACING_FRONT)
        ?: available.first()
    }

    if (mode == CameraMode.MACRO || lens == TucanaLens.MACRO) {
      if ("4" in available) return "4"
      return findMainBackFallback(cameraManager, available)
    }

    if (mode == CameraMode.MP_108 || enable108Mp) {
      return findMainBackFallback(cameraManager, available)
    }

    if (lens == TucanaLens.ULTRA_WIDE) {
      if ("3" in available) return "3"
      return findMainBackFallback(cameraManager, available)
    }

    if (mode == CameraMode.PORTRAIT) {
      if ("6" in available && (lens == TucanaLens.MAIN || lens == TucanaLens.TELE_2X)) {
        return "6"
      }
      if (lens.physicalId in available) return lens.physicalId
      return findMainBackFallback(cameraManager, available)
    }

    if (useLogicalSat && (mode == CameraMode.PHOTO || mode == CameraMode.VIDEO) && "10" in available) {
      return "10"
    }

    if (lens.physicalId in available) return lens.physicalId
    if ((mode == CameraMode.PHOTO || mode == CameraMode.VIDEO) && "10" in available) return "10"
    return findMainBackFallback(cameraManager, available)
  }

  fun computeUiZoomBounds(
    activeCameraId: String,
    capabilities: SensorCapabilities,
  ): ClosedFloatingPointRange<Float> {
    val hasUltraWide = "3" in capabilities.availableIds
    return when (activeCameraId) {
      "10", "6" -> {
        val minZ = if (hasUltraWide) 0.6f else capabilities.zoomRange.start.coerceAtLeast(1.0f)
        val maxZ = capabilities.zoomRange.endInclusive.coerceAtLeast(50f)
        minZ..maxZ
      }
      "5" -> {
        val maxZ = (capabilities.zoomRange.endInclusive * 5.0f).coerceAtLeast(50f)
        5.0f..maxZ
      }
      "2" -> {
        val maxZ = (capabilities.zoomRange.endInclusive * 2.0f).coerceAtLeast(20f)
        2.0f..maxZ
      }
      "3" -> {
        val hasSatOrTele = "10" in capabilities.availableIds || "5" in capabilities.availableIds
        val maxZ = if (hasSatOrTele) 50.0f else (capabilities.zoomRange.endInclusive * 0.6f).coerceAtLeast(6.0f)
        0.6f..maxZ
      }
      else -> {
        val hasSatOrTele = "10" in capabilities.availableIds || "5" in capabilities.availableIds
        val minZ = if (hasUltraWide && activeCameraId == "0") 0.6f else 1.0f
        val maxZ = if (activeCameraId == "0" && hasSatOrTele) 50f else capabilities.zoomRange.endInclusive.coerceAtLeast(10f)
        minZ..maxZ
      }
    }
  }

  private fun findMainBackFallback(cameraManager: CameraManager, available: List<String>): String {
    if ("0" in available) return "0"
    return findByFacing(cameraManager, available, CameraCharacteristics.LENS_FACING_BACK)
      ?: available.first()
  }

  private fun findByFacing(
    cameraManager: CameraManager,
    available: List<String>,
    facing: Int,
  ): String? {
    return available.firstOrNull { id ->
      runCatching {
        cameraManager.getCameraCharacteristics(id)
          .get(CameraCharacteristics.LENS_FACING) == facing
      }.getOrDefault(false)
    }
  }

  @Suppress("UNCHECKED_CAST")
  fun hasQcfa108Mp(characteristics: CameraCharacteristics): Boolean {
    return runCatching {
      val keys = characteristics.keys
      val qcfaDimKey = keys.firstOrNull { it.name == "org.codeaurora.qcamera3.quadra_cfa.qcfa_dimension" }
        as? CameraCharacteristics.Key<IntArray>
      val dims = qcfaDimKey?.let { characteristics.get(it) }
      if (dims != null && dims.size >= 2 && dims[0] >= 12000 && dims[1] >= 9000) {
        return@runCatching true
      }
      val xiaomiConfigsKey = keys.firstOrNull { it.name == "xiaomi.scaler.availableStreamConfigurations" }
        as? CameraCharacteristics.Key<IntArray>
      val configs = xiaomiConfigsKey?.let { characteristics.get(it) }
      if (configs != null && configs.size >= 4) {
        var i = 0
        while (i + 3 < configs.size) {
          val w = configs[i + 1]
          val h = configs[i + 2]
          val dir = configs[i + 3]
          if (dir == 0 && w >= 12000 && h >= 9000) return@runCatching true
          i += 4
        }
      }
      val qcfaConfigsKey = keys.firstOrNull { it.name == "org.codeaurora.qcamera3.quadra_cfa.availableStreamConfigurations" }
        as? CameraCharacteristics.Key<IntArray>
      val qcfaConfigs = qcfaConfigsKey?.let { characteristics.get(it) }
      if (qcfaConfigs != null && qcfaConfigs.size >= 4) {
        var i = 0
        while (i + 3 < qcfaConfigs.size) {
          val w = qcfaConfigs[i + 1]
          val h = qcfaConfigs[i + 2]
          val dir = qcfaConfigs[i + 3]
          if (dir == 0 && w >= 12000 && h >= 9000) return@runCatching true
          i += 4
        }
      }
      false
    }.getOrDefault(false)
  }

  fun isStandardMap108MpSupported(characteristics: CameraCharacteristics): Boolean {
    val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return false
    val std = map.getOutputSizes(ImageFormat.JPEG)?.toList().orEmpty()
    val hi = map.getHighResolutionOutputSizes(ImageFormat.JPEG)?.toList().orEmpty()
    return (std + hi).any { it.width >= 12000 && it.height >= 9000 }
  }

  fun choose108MpPlan(
    characteristics: CameraCharacteristics,
    tier: Int,
  ): HighRes108Plan {
    val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
    val stdJpeg = map?.getOutputSizes(ImageFormat.JPEG)?.toList().orEmpty()
    val hiJpeg = map?.getHighResolutionOutputSizes(ImageFormat.JPEG)?.toList().orEmpty()
    val stdYuv = map?.getOutputSizes(ImageFormat.YUV_420_888)?.toList().orEmpty()
    val hiYuv = map?.getHighResolutionOutputSizes(ImageFormat.YUV_420_888)?.toList().orEmpty()
    val qcfaAvailable = hasQcfa108Mp(characteristics)
    return select108MpPlanFromPools(
      stdJpeg = stdJpeg,
      hiJpeg = hiJpeg,
      stdYuv = stdYuv,
      hiYuv = hiYuv,
      hasQcfa108 = qcfaAvailable,
      tier = tier,
    )
  }

  fun select108MpPlanFromPools(
    stdJpeg: List<Size>,
    hiJpeg: List<Size>,
    stdYuv: List<Size>,
    hiYuv: List<Size>,
    hasQcfa108: Boolean,
    tier: Int,
  ): HighRes108Plan {
    val allJpeg = (hiJpeg + stdJpeg).distinctBy { it.width to it.height }
    val allYuv = (hiYuv + stdYuv).distinctBy { it.width to it.height }
    val qcfaJpeg = allJpeg.firstOrNull { it.width >= 12000 && it.height >= 9000 }
    val qcfaYuv = allYuv.firstOrNull { it.width >= 12000 && it.height >= 9000 }

    if (tier <= 0) {
      if (qcfaJpeg != null) {
        return HighRes108Plan(qcfaJpeg, ImageFormat.JPEG, useQcfaSession = true, tier = 0)
      }
      if (hasQcfa108) {
        return HighRes108Plan(Size(12032, 9024), ImageFormat.JPEG, useQcfaSession = true, tier = 0)
      }
    }

    if (tier <= 1) {
      if (qcfaYuv != null || hasQcfa108) {
        return HighRes108Plan(qcfaYuv ?: Size(12032, 9024), ImageFormat.YUV_420_888, useQcfaSession = true, tier = 1)
      }
    }

    if (tier <= 2) {
      val nonQcfaPool = allJpeg.filterNot { it.width >= 12000 }
      val fourThreeHi = nonQcfaPool.filter { abs(it.width.toFloat() / it.height.toFloat() - 4f / 3f) < 0.15f }
      val bestHi = fourThreeHi.maxByOrNull { it.width.toLong() * it.height.toLong() }
        ?: nonQcfaPool.maxByOrNull { it.width.toLong() * it.height.toLong() }
      if (bestHi != null) {
        return HighRes108Plan(bestHi, ImageFormat.JPEG, useQcfaSession = false, tier = 2)
      }
    }

    val stdFourThree = stdJpeg.filter { abs(it.width.toFloat() / it.height.toFloat() - 4f / 3f) < 0.15f }
    val fallback = stdFourThree.maxByOrNull { it.width.toLong() * it.height.toLong() }
      ?: stdJpeg.maxByOrNull { it.width.toLong() * it.height.toLong() }
      ?: Size(4032, 3024)
    return HighRes108Plan(fallback, ImageFormat.JPEG, useQcfaSession = false, tier = 3)
  }

  fun readCapabilities(
    cameraManager: CameraManager,
    activeCameraId: String,
    characteristics: CameraCharacteristics,
    lens: TucanaLens,
    aspectRatio: AspectRatioOption = AspectRatioOption.RATIO_4_3,
    activeHighResLabel: String? = null,
  ): SensorCapabilities {
    val availableIds = discoverReachableIds(cameraManager)
    val isoRange = characteristics.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
      ?: Range(100, 3200)
    val expRange = characteristics.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
      ?: Range(100_000L, 1_000_000_000L)
    val minFocus = characteristics.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 10f

    val rawCapable = characteristics.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
      ?.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW) == true

    val maxDigital = characteristics.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 10f
    val zoomRange = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      val r = characteristics.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
      if (r != null) r.lower..maxOf(r.upper, maxDigital) else 1f..maxDigital.coerceAtLeast(1f)
    } else {
      1f..maxDigital.coerceAtLeast(1f)
    }

    val aeRange = characteristics.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
      ?: Range(-24, 24)
    val aeStep = characteristics.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)
      ?.toFloat() ?: (1f / 6f)

    val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
    val stdSizes = map?.getOutputSizes(ImageFormat.JPEG)?.toList().orEmpty()
    val hiSizes = map?.getHighResolutionOutputSizes(ImageFormat.JPEG)?.toList().orEmpty()
    val allSizes = (hiSizes + stdSizes)
    val supports108Mp = hasQcfa108Mp(characteristics) ||
      allSizes.any { it.width >= 6000 && it.height >= 4500 } ||
      (activeCameraId == "0" || activeCameraId == "10")
    val previewSize = choosePreviewSize(characteristics, aspectRatio)
    val auxVisible = availableIds.any { it in listOf("2", "3", "4", "5", "6", "10") }
    val isTucana = Build.DEVICE.equals("tucana", ignoreCase = true) || auxVisible

    return SensorCapabilities(
      activeCameraId = activeCameraId,
      isoRange = isoRange,
      exposureRangeNs = expRange,
      minFocusDistance = minFocus.coerceAtLeast(0.5f),
      zoomRange = zoomRange,
      hardwareSupportsRaw = rawCapable && lens.supportsRaw,
      supports108Mp = supports108Mp,
      previewSize = previewSize,
      availableIds = availableIds,
      auxCamerasVisible = auxVisible,
      isTucanaHardware = isTucana,
      aeCompRange = aeRange,
      aeCompStep = aeStep,
      activeHighResLabel = activeHighResLabel,
    )
  }

  fun choosePreviewSize(
    characteristics: CameraCharacteristics,
    @Suppress("UNUSED_PARAMETER") aspectRatio: AspectRatioOption = AspectRatioOption.RATIO_4_3,
  ): Size {
    val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
    val sizes = map?.getOutputSizes(SurfaceTexture::class.java)?.toList()
      ?: return Size(1440, 1080)
    val targetRatio = 4f / 3f
    return sizes
      .filter { it.width in 640..1920 && it.height in 480..1440 }
      .minByOrNull { size ->
        val r = size.width.toFloat() / size.height.toFloat()
        val resPenalty = abs(size.width - 1440) / 4000f
        abs(r - targetRatio) * 15f + resPenalty
      }
      ?: sizes.firstOrNull { it.width <= 1920 }
      ?: Size(1440, 1080)
  }

  fun chooseJpegSize(
    characteristics: CameraCharacteristics,
    aspectRatio: AspectRatioOption,
    is108Mp: Boolean,
    highResTier: Int = 0,
  ): Size {
    val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
    val standardSizes = map?.getOutputSizes(ImageFormat.JPEG)?.toList().orEmpty()
    val highResSizes = map?.getHighResolutionOutputSizes(ImageFormat.JPEG)?.toList().orEmpty()
    val qcfaAvailable = hasQcfa108Mp(characteristics)
    return selectJpegSizeFromPools(
      standardSizes = standardSizes,
      highResSizes = highResSizes,
      hasQcfa108 = qcfaAvailable,
      aspectRatio = aspectRatio,
      is108Mp = is108Mp,
      highResTier = highResTier,
    )
  }

  fun selectJpegSizeFromPools(
    standardSizes: List<Size>,
    highResSizes: List<Size>,
    hasQcfa108: Boolean,
    aspectRatio: AspectRatioOption,
    is108Mp: Boolean,
    highResTier: Int,
  ): Size {
    val combined = (highResSizes + standardSizes).distinctBy { it.width to it.height }
    if (is108Mp) {
      if (highResTier <= 0) {
        combined.firstOrNull { it.width >= 12000 && it.height >= 9000 }?.let { return it }
        if (hasQcfa108) return Size(12032, 9024)
      }
      if (highResTier <= 1) {
        val nonQcfaPool = combined.filterNot { it.width >= 12000 }
        val fourThreeHi = nonQcfaPool.filter { abs(it.width.toFloat() / it.height.toFloat() - 4f / 3f) < 0.15f }
        (fourThreeHi.maxByOrNull { it.width.toLong() * it.height.toLong() }
          ?: nonQcfaPool.maxByOrNull { it.width.toLong() * it.height.toLong() })?.let { return it }
      }
      val stdFourThree = standardSizes.filter { abs(it.width.toFloat() / it.height.toFloat() - 4f / 3f) < 0.15f }
      return stdFourThree.maxByOrNull { it.width.toLong() * it.height.toLong() }
        ?: standardSizes.maxByOrNull { it.width.toLong() * it.height.toLong() }
        ?: Size(6016, 4512)
    }

    if (standardSizes.isEmpty() && combined.isEmpty()) return Size(4000, 3000)
    val basePool = standardSizes.ifEmpty { combined }
    val targetRatio = when (aspectRatio) {
      AspectRatioOption.RATIO_4_3 -> 4f / 3f
      AspectRatioOption.RATIO_16_9 -> 16f / 9f
      AspectRatioOption.FULL_SCREEN -> 19.5f / 9f
    }
    val nonQcfa = basePool.filterNot { it.width >= 12000 }
    val pool = nonQcfa.ifEmpty { basePool }
    return pool
      .filter { abs(it.width.toFloat() / it.height.toFloat() - targetRatio) < 0.25f }
      .maxByOrNull { it.width.toLong() * it.height.toLong() }
      ?: pool.maxByOrNull { it.width.toLong() * it.height.toLong() }
      ?: Size(4000, 3000)
  }

  fun formatResolutionLabel(size: Size): String {
    val mp = (size.width.toLong() * size.height.toLong()) / 1_000_000.0
    return when {
      size.width >= 12000 -> "108 MP (${size.width}×${size.height})"
      size.width >= 6000 -> "27 MP HD (${size.width}×${size.height})"
      else -> String.format("%.1f MP (%d×%d)", mp, size.width, size.height)
    }
  }

  fun chooseRawSize(characteristics: CameraCharacteristics): Size? {
    val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return null
    val sizes = map.getOutputSizes(ImageFormat.RAW_SENSOR)?.toList().orEmpty()
    return sizes.maxByOrNull { it.width.toLong() * it.height.toLong() }
  }

  @Suppress("UNCHECKED_CAST")
  fun supportsHfr60ForSize(characteristics: CameraCharacteristics, size: Size): Boolean {
    val fpsRanges = characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
      ?.toList().orEmpty()
    if (fpsRanges.any { it.upper >= 60 }) return true

    return runCatching {
      val hfrKey = characteristics.keys.firstOrNull {
        it.name == "org.quic.camera2.customhfrfps.info.CustomHFRFpsTable"
      } as? CameraCharacteristics.Key<IntArray> ?: return@runCatching false
      val table = characteristics.get(hfrKey) ?: return@runCatching false
      var i = 0
      while (i + 2 < table.size) {
        val w = table[i]
        val h = table[i + 1]
        val fps = table[i + 2]
        if (w == size.width && h == size.height && fps >= 60) return@runCatching true
        i += 3
      }
      false
    }.getOrDefault(false)
  }

  fun chooseVideoConfig(
    characteristics: CameraCharacteristics,
    requested: VideoQualityOption,
  ): Pair<Size, Range<Int>> {
    val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
    val videoSizes = map?.getOutputSizes(MediaRecorder::class.java)?.toList().orEmpty()
    val size = videoSizes
      .firstOrNull { it.width == requested.width && it.height == requested.height }
      ?: videoSizes
        .filter { it.width <= requested.width && it.height <= requested.height }
        .maxByOrNull { it.width.toLong() * it.height.toLong() }
      ?: videoSizes.firstOrNull { it.width <= 1920 }
      ?: Size(1920, 1080)

    val fpsRanges = characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
      ?.toList().orEmpty()

    val chosenFps = if (requested.targetFps >= 60 && supportsHfr60ForSize(characteristics, size)) {
      fpsRanges.firstOrNull { it.lower == 60 && it.upper == 60 }
        ?: fpsRanges.filter { it.upper >= 60 }.minByOrNull { it.upper - it.lower }
        ?: Range(60, 60)
    } else {
      fpsRanges.firstOrNull { it.lower == 30 && it.upper == 30 }
        ?: fpsRanges.filter { it.upper >= 30 }.minByOrNull { it.upper - it.lower }
        ?: fpsRanges.maxByOrNull { it.upper }
        ?: Range(30, 30)
    }

    return size to chosenFps
  }

  fun computeCropRegion(activeArray: Rect, zoomRatio: Float): Rect {
    val safeZoom = zoomRatio.coerceAtLeast(1f)
    val cx = activeArray.centerX()
    val cy = activeArray.centerY()
    val halfW = (activeArray.width() / (2f * safeZoom)).toInt().coerceAtLeast(16)
    val halfH = (activeArray.height() / (2f * safeZoom)).toInt().coerceAtLeast(16)
    return Rect(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
  }

  fun kelvinToRggb(kelvin: Int): RggbChannelVector {
    val temp = (kelvin.coerceIn(2000, 8000)) / 100.0
    val red = if (temp <= 66.0) 255.0 else {
      (329.698727446 * (temp - 60.0).pow(-0.1332047592)).coerceIn(0.0, 255.0)
    }
    val green = if (temp <= 66.0) {
      (99.4708025861 * ln(temp) - 161.1195681661).coerceIn(0.0, 255.0)
    } else {
      (288.1221695283 * (temp - 60.0).pow(-0.0755148492)).coerceIn(0.0, 255.0)
    }
    val blue = when {
      temp >= 66.0 -> 255.0
      temp <= 19.0 -> 0.0
      else -> (138.5177312231 * ln(temp - 10.0) - 305.0447927307).coerceIn(0.0, 255.0)
    }
    val gNorm = green.coerceAtLeast(1.0)
    val rGain = (255.0 / red.coerceAtLeast(25.0)).toFloat()
    val gGain = (255.0 / gNorm).toFloat()
    val bGain = (255.0 / blue.coerceAtLeast(25.0)).toFloat()
    return RggbChannelVector(rGain, gGain, gGain, bGain)
  }
}
