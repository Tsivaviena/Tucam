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

object CameraCharacteristicsHelper {

  private val probedIdsCache = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

  fun discoverReachableIds(cameraManager: CameraManager): List<String> {
    val listed = runCatching { cameraManager.cameraIdList.toList() }.getOrElse { emptyList() }
    val extras = listOf("2", "3", "4", "5", "10").filter { id ->
      id !in listed && probedIdsCache.getOrPut(id) {
        runCatching { cameraManager.getCameraCharacteristics(id) }.isSuccess
      }
    }
    return (listed + extras).distinct()
  }

  fun resolveTargetCameraId(
    cameraManager: CameraManager,
    mode: CameraMode,
    lens: TucanaLens,
    useLogicalSat: Boolean = false,
  ): String? {
    val available = discoverReachableIds(cameraManager)
    if (available.isEmpty()) return null

    if (lens == TucanaLens.SELFIE) {
      if ("1" in available) return "1"
      return findByFacing(cameraManager, available, CameraCharacteristics.LENS_FACING_FRONT)
        ?: available.first()
    }

    if (lens == TucanaLens.MACRO) {
      if ("4" in available) return "4"
      return findMainBackFallback(cameraManager, available)
    }

    if (lens == TucanaLens.ULTRA_WIDE) {
      if ("3" in available) return "3"
      if (useLogicalSat && "10" in available && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val zoomRange = runCatching {
          cameraManager.getCameraCharacteristics("10").get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
        }.getOrNull()
        if (zoomRange != null && zoomRange.lower <= 0.7f) return "10"
      }
      return findMainBackFallback(cameraManager, available)
    }

    if (mode == CameraMode.PRO || !useLogicalSat) {
      // GCam-style deterministic direct physical lens routing
      if (lens.physicalId in available) return lens.physicalId
      if (useLogicalSat && "10" in available) return "10"
      return findMainBackFallback(cameraManager, available)
    }

    // MIUI SAT logical camera (ID 10) for smooth zoom across 1x/2x/5x
    if ("10" in available) return "10"
    if (lens.physicalId in available) return lens.physicalId
    return findMainBackFallback(cameraManager, available)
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

  fun readCapabilities(
    cameraManager: CameraManager,
    activeCameraId: String,
    characteristics: CameraCharacteristics,
    lens: TucanaLens,
    aspectRatio: AspectRatioOption = AspectRatioOption.RATIO_4_3,
  ): SensorCapabilities {
    val availableIds = discoverReachableIds(cameraManager)
    val isoRange = characteristics.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
      ?: Range(100, 3200)
    val expRange = characteristics.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
      ?: Range(100_000L, 1_000_000_000L)
    val minFocus = characteristics.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 10f

    val rawCapable = characteristics.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
      ?.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW) == true

    val zoomRange = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      val r = characteristics.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
      if (r != null) r.lower..r.upper else 1f..10f
    } else {
      val maxDigital = characteristics.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 10f
      1f..maxDigital.coerceAtLeast(1f)
    }

    val aeRange = characteristics.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
      ?: Range(-12, 12)
    val aeStep = characteristics.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)
      ?.toFloat() ?: (1f / 6f)

    val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
    val jpegSizes = map?.getOutputSizes(ImageFormat.JPEG)?.toList().orEmpty()
    val supports108Mp = jpegSizes.any { it.width >= 12000 && it.height >= 9000 } ||
      (activeCameraId == "0" || activeCameraId == "10")
    val previewSize = choosePreviewSize(characteristics, aspectRatio)
    val auxVisible = availableIds.any { it in listOf("2", "3", "4", "5", "10") }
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
    )
  }

  fun choosePreviewSize(
    characteristics: CameraCharacteristics,
    aspectRatio: AspectRatioOption,
  ): Size {
    val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
    val sizes = map?.getOutputSizes(SurfaceTexture::class.java)?.toList()
      ?: return Size(1440, 1080)
    val targetRatio = when (aspectRatio) {
      AspectRatioOption.RATIO_4_3 -> 4f / 3f
      AspectRatioOption.RATIO_16_9 -> 16f / 9f
      AspectRatioOption.FULL_SCREEN -> 19.5f / 9f
    }
    return sizes
      .filter { it.width in 640..2400 && it.height in 480..1440 }
      .minByOrNull { size ->
        val r = size.width.toFloat() / size.height.toFloat()
        abs(r - targetRatio) * 12f - (size.width / 4000f)
      }
      ?: sizes.firstOrNull { it.width <= 1920 }
      ?: Size(1440, 1080)
  }

  fun chooseJpegSize(
    characteristics: CameraCharacteristics,
    aspectRatio: AspectRatioOption,
    is108Mp: Boolean,
    allow108MpStream: Boolean = true,
  ): Size {
    val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
    val sizes = map?.getOutputSizes(ImageFormat.JPEG)?.toList().orEmpty()
    if (sizes.isEmpty()) return Size(4000, 3000)

    if (is108Mp && allow108MpStream) {
      sizes.firstOrNull { it.width == 12032 && it.height == 9024 }?.let { return it }
      // Fall back to highest standard resolution in StreamConfigurationMap if 12032x9024 isn't exposed
      return sizes.maxByOrNull { it.width.toLong() * it.height.toLong() } ?: sizes.first()
    }

    val targetRatio = when (aspectRatio) {
      AspectRatioOption.RATIO_4_3 -> 4f / 3f
      AspectRatioOption.RATIO_16_9 -> 16f / 9f
      AspectRatioOption.FULL_SCREEN -> 19.5f / 9f
    }
    val nonQcfa = sizes.filterNot { it.width >= 12000 }
    val pool = nonQcfa.ifEmpty { sizes }
    return pool
      .filter { abs(it.width.toFloat() / it.height.toFloat() - targetRatio) < 0.25f }
      .maxByOrNull { it.width.toLong() * it.height.toLong() }
      ?: pool.maxByOrNull { it.width.toLong() * it.height.toLong() }
      ?: Size(4000, 3000)
  }

  fun chooseRawSize(characteristics: CameraCharacteristics): Size? {
    val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return null
    val sizes = map.getOutputSizes(ImageFormat.RAW_SENSOR)?.toList().orEmpty()
    return sizes.maxByOrNull { it.width.toLong() * it.height.toLong() }
  }

  fun chooseVideoConfig(
    characteristics: CameraCharacteristics,
    requested: VideoQualityOption,
  ): Pair<Size, Range<Int>> {
    val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
    val videoSizes = map?.getOutputSizes(MediaRecorder::class.java)?.toList().orEmpty()
    val size = videoSizes
      .filter { it.width <= requested.width && it.height <= requested.height }
      .maxByOrNull { it.width.toLong() * it.height.toLong() }
      ?: videoSizes.firstOrNull { it.width <= 1920 }
      ?: Size(1920, 1080)

    val fpsRanges = characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
      ?.toList().orEmpty()
    val chosenFps = fpsRanges.firstOrNull { it.lower == requested.targetFps && it.upper == requested.targetFps }
      ?: fpsRanges.filter { it.upper >= requested.targetFps }.minByOrNull { it.upper - it.lower }
      ?: fpsRanges.firstOrNull { it.upper == 30 && it.lower == 30 }
      ?: fpsRanges.maxByOrNull { it.upper }
      ?: Range(30, 30)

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
