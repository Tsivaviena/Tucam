package com.example.camera.viewmodel

import android.app.Application
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.camera.data.MediaStoreRepository
import com.example.camera.data.SettingsRepository
import com.example.camera.engine.CameraCharacteristicsHelper
import com.example.camera.engine.TucanaCameraEngine
import com.example.camera.model.AppThemeMode
import com.example.camera.model.AspectRatioOption
import com.example.camera.model.CameraMode
import com.example.camera.model.CameraUiState
import com.example.camera.model.FlashMode
import com.example.camera.model.HdrMode
import com.example.camera.model.ProOutputFormat
import com.example.camera.model.ProParamType
import com.example.camera.model.ProParameters
import com.example.camera.model.TimerOption
import com.example.camera.model.TucanaLens
import com.example.camera.model.VideoQualityOption
import com.example.camera.turbo.TurboNativeBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class CameraViewModel(application: Application) : AndroidViewModel(application) {
  private val settingsRepo = SettingsRepository(application)
  private val mediaRepo = MediaStoreRepository(application)

  private val _uiState = MutableStateFlow(
    CameraUiState(
      isPrivApp = isRunningAsPrivilegedSystemApp(application),
    )
  )
  val uiState: StateFlow<CameraUiState> = _uiState.asStateFlow()

  private val _portraitMaskFlow = MutableStateFlow<Bitmap?>(null)
  val portraitMaskFlow: StateFlow<Bitmap?> = _portraitMaskFlow.asStateFlow()

  private var timerJob: Job? = null
  private var recordingTimerJob: Job? = null
  private var focusDismissJob: Job? = null
  private var lastRearLens: TucanaLens = TucanaLens.MAIN
  private var measuredScreenAspect: Float? = null
  private var preferLogicalSat: Boolean = true

  private val engine = TucanaCameraEngine(
    context = application,
    mediaRepo = mediaRepo,
    onCapabilitiesUpdated = { caps ->
      _uiState.update { it.copy(capabilities = caps) }
    },
    onMediaSaved = { uri, isVideo ->
      _uiState.update {
        it.copy(
          lastMediaUri = uri,
          lastMediaIsVideo = isVideo,
          isCapturing = false,
          statusBanner = null,
        )
      }
    },
    onStatusMessage = { msg ->
      _uiState.update { it.copy(statusBanner = msg) }
    },
    onPortraitMaskUpdated = { liveMask ->
      _portraitMaskFlow.value = liveMask?.maskBitmap
      _uiState.update { state ->
        val nextCenter = liveMask?.subjectCenter ?: state.detectedFaceCenter
        val nextRadius = liveMask?.subjectRadius ?: state.detectedFaceRadius
        val nextSemantic = liveMask?.hasSemanticSubject ?: false
        if (state.detectedFaceCenter == nextCenter &&
          state.detectedFaceRadius == nextRadius &&
          state.hasSemanticPortraitSubject == nextSemantic
        ) {
          state
        } else {
          state.copy(
            detectedFaceCenter = nextCenter,
            detectedFaceRadius = nextRadius,
            hasSemanticPortraitSubject = nextSemantic,
          )
        }
      }
    },
    onFaceSubjectUpdated = { center, radius ->
      _uiState.update {
        if (it.hasSemanticPortraitSubject) it
        else if (it.detectedFaceCenter == center && it.detectedFaceRadius == radius) it
        else it.copy(detectedFaceCenter = center, detectedFaceRadius = radius)
      }
    },
    onError = { err ->
      _uiState.update { it.copy(cameraError = err, isCapturing = false) }
    },
  )

  init {
    TurboNativeBridge.ensureInitialized(application)

    viewModelScope.launch(Dispatchers.IO) {
      val latest = mediaRepo.queryLatestOwnMedia()
      if (latest != null) {
        _uiState.update { it.copy(lastMediaUri = latest.first, lastMediaIsVideo = latest.second) }
      }
    }

    viewModelScope.launch {
      settingsRepo.settingsFlow.collect { settings ->
        _uiState.update { it.copy(settings = settings) }
        syncEngineConfig()
      }
    }
  }

  fun attachSurface(surfaceTexture: SurfaceTexture) {
    engine.attachPreviewSurface(surfaceTexture)
    syncEngineConfig()
  }

  fun detachSurface() {
    engine.detachPreviewSurface()
  }

  fun onAppPaused() {
    engine.onAppPaused()
  }

  fun onAppResumed() {
    engine.onAppResumed()
    syncEngineConfig()
  }

  fun recoverStreamIfStalled() {
    engine.recoverStreamIfStalled()
  }

  fun selectMode(mode: CameraMode) {
    if (_uiState.value.isRecording) return
    if (mode != CameraMode.PORTRAIT) {
      _portraitMaskFlow.value = null
    }
    _uiState.update { state ->
      val next108 = mode == CameraMode.MP_108
      val nextLens = when {
        mode == CameraMode.MP_108 -> TucanaLens.MAIN
        mode == CameraMode.MACRO -> TucanaLens.MACRO
        state.selectedLens == TucanaLens.MACRO -> TucanaLens.MAIN
        else -> state.selectedLens
      }
      val nextZoom = when {
        mode == CameraMode.MP_108 || mode == CameraMode.MACRO || mode == CameraMode.PRO -> 1.0f
        else -> nextLens.defaultZoomRatio
      }
      preferLogicalSat = (mode == CameraMode.PHOTO || mode == CameraMode.VIDEO) &&
        nextLens != TucanaLens.ULTRA_WIDE &&
        nextLens != TucanaLens.MACRO &&
        nextLens != TucanaLens.SELFIE

      state.copy(
        mode = mode,
        selectedLens = nextLens,
        is108MpEnabled = next108,
        aspectRatio = if (next108) AspectRatioOption.RATIO_4_3 else state.aspectRatio,
        activeProParam = if (mode == CameraMode.PRO) state.activeProParam else null,
        zoomRatio = nextZoom,
        isZoomWheelOpen = false,
        hasSemanticPortraitSubject = if (mode == CameraMode.PORTRAIT) state.hasSemanticPortraitSubject else false,
      )
    }
    syncEngineConfig()
  }

  fun selectLens(lens: TucanaLens) {
    if (_uiState.value.isRecording) return
    if (!lens.isFront) {
      lastRearLens = lens
    }

    val stateSnapshot = _uiState.value
    val caps = stateSnapshot.capabilities
    val idsKnown = caps.availableIds.isNotEmpty()
    val satSupported = (stateSnapshot.mode == CameraMode.PHOTO || stateSnapshot.mode == CameraMode.VIDEO) &&
      (!idsKnown || ("10" in caps.availableIds && !CameraCharacteristicsHelper.isCameraBlocked("10")))

    // In MIUI Camera (PHOTO/VIDEO), tapping 1x/2x/5x uses continuous SAT (ID 10) for instant zero-freeze switching.
    val canStayOnSat = satSupported &&
      (lens == TucanaLens.MAIN || lens == TucanaLens.TELE_2X || lens == TucanaLens.TELE_5X)
    preferLogicalSat = canStayOnSat

    val physAvailable = !idsKnown || lens.physicalId in caps.availableIds || canStayOnSat
    val auxBlocked = !physAvailable && (lens == TucanaLens.ULTRA_WIDE || lens == TucanaLens.MACRO)

    _uiState.update { state ->
      val nextMode = when {
        lens == TucanaLens.MACRO -> CameraMode.MACRO
        state.mode == CameraMode.MACRO && lens != TucanaLens.SELFIE -> CameraMode.PHOTO
        state.mode == CameraMode.MP_108 && lens != TucanaLens.MAIN -> CameraMode.PHOTO
        else -> state.mode
      }
      val next108 = nextMode == CameraMode.MP_108
      val targetZoom = if (nextMode == CameraMode.PRO) 1.0f else lens.defaultZoomRatio
      val banner = when {
        auxBlocked -> "Capteur ${lens.shortLabel} bloqué (installez le module Magisk Tucam)"
        !physAvailable && (lens == TucanaLens.TELE_2X || lens == TucanaLens.TELE_5X) ->
          "Téléobjectif ${lens.shortLabel} → zoom hybride"
        else -> null
      }
      state.copy(
        mode = nextMode,
        selectedLens = lens,
        zoomRatio = if (auxBlocked) 1.0f else targetZoom,
        is108MpEnabled = next108,
        isZoomWheelOpen = false,
        exposureCompensationSteps = 0,
        statusBanner = banner,
      )
    }
    if (!physAvailable) {
      viewModelScope.launch {
        delay(2200L)
        _uiState.update { s ->
          if (s.statusBanner?.contains("bloqué") == true ||
            s.statusBanner?.contains("hybride") == true
          ) {
            s.copy(statusBanner = null)
          } else {
            s
          }
        }
      }
    }
    syncEngineConfig()
  }

  fun toggleFrontBack() {
    if (_uiState.value.isRecording) return
    val current = _uiState.value.selectedLens
    val next = if (current == TucanaLens.SELFIE) lastRearLens else TucanaLens.SELFIE
    selectLens(next)
  }

  fun setZoomWheelOpen(open: Boolean) {
    _uiState.update { it.copy(isZoomWheelOpen = open) }
    syncEngineConfig()
  }

  fun toggleZoomWheel() {
    val state = _uiState.value
    if (state.mode == CameraMode.PRO ||
      state.mode == CameraMode.MP_108 ||
      state.mode == CameraMode.MACRO ||
      state.selectedLens == TucanaLens.SELFIE ||
      state.selectedLens == TucanaLens.MACRO
    ) return
    _uiState.update { it.copy(isZoomWheelOpen = !it.isZoomWheelOpen) }
    syncEngineConfig()
  }

  fun updateZoomRatio(zoom: Float, dragging: Boolean, openWheel: Boolean = dragging) {
    val state = _uiState.value
    if (state.mode == CameraMode.PRO ||
      state.mode == CameraMode.MP_108 ||
      state.mode == CameraMode.MACRO ||
      state.selectedLens == TucanaLens.SELFIE
    ) return

    val bounds = CameraCharacteristicsHelper.computeUiZoomBounds(
      activeCameraId = state.capabilities.activeCameraId,
      capabilities = state.capabilities,
    )
    val clamped = zoom.coerceIn(bounds.start, bounds.endInclusive)
    val satSupported = (state.mode == CameraMode.PHOTO || state.mode == CameraMode.VIDEO) &&
      ("10" in state.capabilities.availableIds && !CameraCharacteristicsHelper.isCameraBlocked("10"))

    val ultraWideAvailable = "3" in state.capabilities.availableIds &&
      !CameraCharacteristicsHelper.isCameraBlocked("3")

    // Smooth MIUI continuous zoom with hysteresis across 1.0x boundary:
    // [0.6x..0.98x] -> ID 3 (IMX350)
    // [1.0x..50.0x] -> ID 10 (SAT)
    if (clamped < 0.98f && ultraWideAvailable) {
      preferLogicalSat = false
    } else if (clamped >= 1.02f && satSupported) {
      preferLogicalSat = true
    } else if (clamped >= 0.98f && state.capabilities.activeCameraId == "10") {
      preferLogicalSat = true
    }

    val nextLens = when {
      clamped < 0.98f && ultraWideAvailable -> TucanaLens.ULTRA_WIDE
      clamped < 1.8f -> TucanaLens.MAIN
      clamped < 4.5f -> TucanaLens.TELE_2X
      else -> TucanaLens.TELE_5X
    }

    _uiState.update {
      it.copy(
        zoomRatio = clamped,
        selectedLens = nextLens,
        isZoomWheelOpen = openWheel,
        is108MpEnabled = false,
      )
    }
    syncEngineConfig()
  }

  fun updatePortraitFNumber(fNumber: Float) {
    _uiState.update { it.copy(portraitFNumber = fNumber.coerceIn(1.4f, 16.0f)) }
    syncEngineConfig()
  }

  fun updateScreenAspect(aspect: Float) {
    if (aspect in 0.35f..0.75f && kotlin.math.abs((measuredScreenAspect ?: 0f) - aspect) > 0.005f) {
      measuredScreenAspect = aspect
      syncEngineConfig()
    }
  }

  fun cycleFlash() {
    _uiState.update { state ->
      val next = when (state.flashMode) {
        FlashMode.AUTO -> FlashMode.ON
        FlashMode.ON -> FlashMode.TORCH
        FlashMode.TORCH -> FlashMode.OFF
        FlashMode.OFF -> FlashMode.AUTO
      }
      state.copy(flashMode = next)
    }
    syncEngineConfig()
  }

  fun cycleHdr() {
    _uiState.update { state ->
      val next = when (state.hdrMode) {
        HdrMode.AUTO -> HdrMode.ON
        HdrMode.ON -> HdrMode.OFF
        HdrMode.OFF -> HdrMode.AUTO
      }
      state.copy(hdrMode = next)
    }
    syncEngineConfig()
  }

  fun cycleTimer() {
    _uiState.update { state ->
      val next = when (state.timerOption) {
        TimerOption.OFF -> TimerOption.THREE
        TimerOption.THREE -> TimerOption.TEN
        TimerOption.TEN -> TimerOption.OFF
      }
      state.copy(timerOption = next)
    }
  }

  fun cycleAspectRatio() {
    _uiState.update { state ->
      val next = when (state.aspectRatio) {
        AspectRatioOption.RATIO_4_3 -> AspectRatioOption.RATIO_16_9
        AspectRatioOption.RATIO_16_9 -> AspectRatioOption.FULL_SCREEN
        AspectRatioOption.FULL_SCREEN -> AspectRatioOption.RATIO_4_3
      }
      state.copy(aspectRatio = next)
    }
    syncEngineConfig()
  }

  fun toggle108Mp() {
    val currently108 = _uiState.value.is108MpActive
    if (currently108) {
      selectMode(CameraMode.PHOTO)
    } else {
      selectMode(CameraMode.MP_108)
    }
  }

  fun selectProParam(param: ProParamType?) {
    _uiState.update { state ->
      state.copy(activeProParam = if (state.activeProParam == param) null else param)
    }
  }

  fun updateProIso(iso: Int?) {
    _uiState.update { it.copy(proParams = it.proParams.copy(iso = iso)) }
    syncEngineConfig()
  }

  fun updateProShutter(ns: Long?) {
    _uiState.update { it.copy(proParams = it.proParams.copy(shutterSpeedNs = ns)) }
    syncEngineConfig()
  }

  fun updateProFocus(distance: Float?) {
    _uiState.update { it.copy(proParams = it.proParams.copy(focusDistance = distance)) }
    syncEngineConfig()
  }

  fun updateProWb(kelvin: Int?) {
    _uiState.update { it.copy(proParams = it.proParams.copy(wbKelvin = kelvin)) }
    syncEngineConfig()
  }

  fun resetAllProParams() {
    _uiState.update {
      it.copy(
        proParams = ProParameters(),
        activeProParam = null,
      )
    }
    syncEngineConfig()
  }

  fun tapToFocus(normX: Float, normY: Float) {
    _uiState.update { it.copy(focusPointNormalized = normX to normY) }
    engine.triggerTapToFocus(normX, normY)
    scheduleFocusDismiss()
  }

  fun updateExposureCompensation(steps: Int, isAdjusting: Boolean) {
    val range = _uiState.value.capabilities.aeCompRange
    val clamped = steps.coerceIn(range.lower, range.upper)
    _uiState.update {
      it.copy(
        exposureCompensationSteps = clamped,
        isEvAdjusting = isAdjusting,
      )
    }
    syncEngineConfig()
    if (isAdjusting) {
      focusDismissJob?.cancel()
    } else {
      scheduleFocusDismiss()
    }
  }

  private fun scheduleFocusDismiss() {
    focusDismissJob?.cancel()
    focusDismissJob = viewModelScope.launch {
      delay(2200L)
      _uiState.update {
        if (!it.isEvAdjusting) it.copy(focusPointNormalized = null) else it
      }
    }
  }

  fun onShutterPressed(hasAudioPermission: Boolean) {
    val state = _uiState.value
    if (state.mode == CameraMode.VIDEO) {
      if (state.isRecording) {
        stopRecording()
      } else {
        startRecording(hasAudioPermission)
      }
      return
    }

    if (state.isCapturing) return
    if (state.countdownRemaining > 0) {
      timerJob?.cancel()
      _uiState.update { it.copy(countdownRemaining = 0) }
      return
    }

    val seconds = state.timerOption.seconds
    if (seconds <= 0) {
      _uiState.update { it.copy(isCapturing = true) }
      engine.capturePhoto()
    } else {
      timerJob?.cancel()
      timerJob = viewModelScope.launch {
        for (rem in seconds downTo 1) {
          _uiState.update { it.copy(countdownRemaining = rem) }
          delay(1000L)
        }
        _uiState.update { it.copy(countdownRemaining = 0, isCapturing = true) }
        engine.capturePhoto()
      }
    }
  }

  private fun startRecording(hasAudioPermission: Boolean) {
    engine.startVideoRecording(hasAudioPermission) { started ->
      if (started) {
        _uiState.update { it.copy(isRecording = true, recordingElapsedSec = 0L) }
        recordingTimerJob?.cancel()
        recordingTimerJob = viewModelScope.launch {
          while (true) {
            delay(1000L)
            _uiState.update { it.copy(recordingElapsedSec = it.recordingElapsedSec + 1L) }
          }
        }
      } else {
        _uiState.update { it.copy(cameraError = "Impossible de démarrer l'enregistrement vidéo") }
      }
    }
  }

  private fun stopRecording() {
    recordingTimerJob?.cancel()
    recordingTimerJob = null
    _uiState.update { it.copy(isRecording = false, recordingElapsedSec = 0L) }
    engine.stopVideoRecording()
  }

  fun setSettingsOpen(open: Boolean) {
    _uiState.update { it.copy(isSettingsOpen = open) }
  }

  fun setThemeMode(mode: AppThemeMode) {
    viewModelScope.launch { settingsRepo.setThemeMode(mode) }
  }

  fun setProOutputFormat(format: ProOutputFormat) {
    viewModelScope.launch { settingsRepo.setProOutputFormat(format) }
  }

  fun setVideoQuality(quality: VideoQualityOption) {
    viewModelScope.launch { settingsRepo.setVideoQuality(quality) }
  }

  fun updateDeviceOrientation(deg: Int) {
    engine.updateOrientation(deg)
  }

  fun dismissError() {
    _uiState.update { it.copy(cameraError = null) }
  }

  private fun syncEngineConfig() {
    val s = _uiState.value
    engine.configure(
      mode = s.mode,
      lens = s.selectedLens,
      zoomRatio = s.zoomRatio,
      isZoomDragging = s.isZoomWheelOpen,
      preferLogicalSat = preferLogicalSat,
      flashMode = s.flashMode,
      hdrMode = s.hdrMode,
      aspectRatio = s.aspectRatio,
      screenAspect = measuredScreenAspect,
      fNumber = s.portraitFNumber,
      enable108Mp = s.is108MpActive,
      exposureSteps = s.exposureCompensationSteps,
      proParams = s.proParams,
      proFormat = s.settings.proOutputFormat,
      videoOption = s.settings.videoQuality,
    )
  }

  private fun isRunningAsPrivilegedSystemApp(app: Application): Boolean {
    val info = app.applicationInfo
    val isSystem = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0 ||
      (info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
    val inPrivAppDir = info.sourceDir?.contains("/priv-app/") == true
    return isSystem && inPrivAppDir
  }

  override fun onCleared() {
    super.onCleared()
    timerJob?.cancel()
    recordingTimerJob?.cancel()
    focusDismissJob?.cancel()
    engine.release()
  }
}
