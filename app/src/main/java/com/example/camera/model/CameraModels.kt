package com.example.camera.model

import android.net.Uri
import android.util.Range
import android.util.Size

enum class CameraMode(val label: String) {
  PRO("PRO"),
  VIDEO("VIDÉO"),
  PHOTO("PHOTO"),
  PORTRAIT("PORTRAIT"),
  NIGHT("NUIT"),
  MP_108("108MP"),
  MACRO("MACRO"),
}

enum class TucanaLens(
  val shortLabel: String,
  val physicalId: String,
  val defaultZoomRatio: Float,
  val supportsRaw: Boolean,
  val isFront: Boolean = false,
) {
  ULTRA_WIDE("0.6", "3", 0.6f, supportsRaw = true),
  MAIN("1x", "0", 1.0f, supportsRaw = true),
  TELE_2X("2", "2", 2.0f, supportsRaw = false),
  TELE_5X("5", "5", 5.0f, supportsRaw = false),
  MACRO("Macro", "4", 1.0f, supportsRaw = true),
  SELFIE("Selfie", "1", 1.0f, supportsRaw = true, isFront = true),
}

enum class FlashMode {
  OFF,
  AUTO,
  ON,
  TORCH,
}

enum class HdrMode {
  AUTO,
  ON,
  OFF,
}

enum class TimerOption(val seconds: Int) {
  OFF(0),
  THREE(3),
  TEN(10),
}

enum class AspectRatioOption(val ratioValue: Float?) {
  RATIO_4_3(3f / 4f),
  RATIO_16_9(9f / 16f),
  FULL_SCREEN(null),
}

enum class AppThemeMode(val label: String) {
  LIGHT("Clair"),
  DARK("Sombre"),
  SYSTEM("Système"),
}

enum class ProOutputFormat(val label: String, val description: String) {
  JPEG("JPEG", "Capture rapide et légère, compatible avec tous les objectifs."),
  RAW_DNG("RAW", "Négatif numérique brut sur 0.6x, 1x, Macro et Selfie."),
  RAW_AND_JPEG("RAW + JPEG", "Double sauvegarde DNG + JPEG sur les capteurs compatibles."),
}

enum class VideoQualityOption(
  val label: String,
  val detailLabel: String,
  val width: Int,
  val height: Int,
  val targetFps: Int,
) {
  FHD_1080P_30("1080p 30", "Full HD fluide", 1920, 1080, 30),
  FHD_1080P_60("1080p 60", "HFR natif CamX", 1920, 1080, 60),
  UHD_4K_30("4K 30", "Ultra HD 2160p", 3840, 2160, 30),
}

enum class ProParamType {
  ISO,
  SHUTTER,
  FOCUS,
  WB,
}

data class ProParameters(
  val iso: Int? = null,
  val shutterSpeedNs: Long? = null,
  val focusDistance: Float? = null,
  val wbKelvin: Int? = null,
) {
  val isAnyManual: Boolean
    get() = iso != null || shutterSpeedNs != null || focusDistance != null || wbKelvin != null
}

data class PortraitBokehConfig(
  val fNumber: Float = 2.0f,
  val subjectCenterX: Float = 0.5f,
  val subjectCenterY: Float = 0.44f,
  val subjectRadiusX: Float = 0.25f,
  val subjectRadiusY: Float = 0.32f,
)

data class SensorCapabilities(
  val activeCameraId: String = "0",
  val isoRange: Range<Int> = Range(100, 3200),
  val exposureRangeNs: Range<Long> = Range(100_000L, 1_000_000_000L),
  val minFocusDistance: Float = 10f,
  val zoomRange: ClosedFloatingPointRange<Float> = 1.0f..10f,
  val hardwareSupportsRaw: Boolean = false,
  val supports108Mp: Boolean = false,
  val previewSize: Size = Size(1440, 1080),
  val availableIds: List<String> = emptyList(),
  val auxCamerasVisible: Boolean = false,
  val isTucanaHardware: Boolean = false,
  val aeCompRange: Range<Int> = Range(-24, 24),
  val aeCompStep: Float = 1f / 6f,
  val activeHighResLabel: String? = null,
)

data class TurboFrameMetrics(
  val libraryLoaded: Boolean = false,
  val librarySource: String? = null,
  val histogramBins: List<Float> = emptyList(),
  val peakingPoints: List<Pair<Float, Float>> = emptyList(),
)

data class AppSettings(
  val themeMode: AppThemeMode = AppThemeMode.SYSTEM,
  val proOutputFormat: ProOutputFormat = ProOutputFormat.RAW_AND_JPEG,
  val videoQuality: VideoQualityOption = VideoQualityOption.UHD_4K_30,
)

data class CameraUiState(
  val mode: CameraMode = CameraMode.PHOTO,
  val selectedLens: TucanaLens = TucanaLens.MAIN,
  val zoomRatio: Float = 1.0f,
  val isZoomWheelOpen: Boolean = false,
  val flashMode: FlashMode = FlashMode.AUTO,
  val hdrMode: HdrMode = HdrMode.AUTO,
  val timerOption: TimerOption = TimerOption.OFF,
  val aspectRatio: AspectRatioOption = AspectRatioOption.RATIO_4_3,
  val is108MpEnabled: Boolean = false,
  val portraitFNumber: Float = 2.0f,
  val detectedFaceCenter: Pair<Float, Float>? = null,
  val detectedFaceRadius: Pair<Float, Float>? = null,
  val hasSemanticPortraitSubject: Boolean = false,
  val exposureCompensationSteps: Int = 0,
  val proParams: ProParameters = ProParameters(),
  val activeProParam: ProParamType? = null,
  val settings: AppSettings = AppSettings(),
  val capabilities: SensorCapabilities = SensorCapabilities(),
  val isRecording: Boolean = false,
  val recordingElapsedSec: Long = 0L,
  val countdownRemaining: Int = 0,
  val isCapturing: Boolean = false,
  val statusBanner: String? = null,
  val lastMediaUri: Uri? = null,
  val lastMediaIsVideo: Boolean = false,
  val focusPointNormalized: Pair<Float, Float>? = null,
  val isEvAdjusting: Boolean = false,
  val isLensSwitching: Boolean = false,
  val nativeLoadedCount: Int = 0,
  val nativeTotalCount: Int = 10,
  val isPrivApp: Boolean = false,
  val isSettingsOpen: Boolean = false,
  val cameraError: String? = null,
) {
  val is108MpActive: Boolean
    get() = mode == CameraMode.MP_108 || is108MpEnabled

  val isRawActiveForCurrentShot: Boolean
    get() =
      mode == CameraMode.PRO &&
        !is108MpActive &&
        settings.proOutputFormat != ProOutputFormat.JPEG &&
        selectedLens.supportsRaw &&
        capabilities.hardwareSupportsRaw
}
