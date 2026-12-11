package com.example.camera.engine

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.media.ImageReader
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.util.Log
import android.util.Rational
import android.util.Size
import android.view.Surface
import com.example.camera.data.MediaStoreRepository
import com.example.camera.diagnostics.HalLogInspector
import com.example.camera.model.AspectRatioOption
import com.example.camera.model.CameraMode
import com.example.camera.model.FlashMode
import com.example.camera.model.HdrMode
import com.example.camera.model.PortraitBokehConfig
import com.example.camera.model.ProOutputFormat
import com.example.camera.model.ProParameters
import com.example.camera.model.SensorCapabilities
import com.example.camera.model.TucanaLens
import com.example.camera.model.VideoQualityOption
import com.example.camera.portrait.LivePortraitMask
import com.example.camera.portrait.PortraitSegmentationProcessor
import com.example.camera.vendor.XiaomiVendorTags
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class TucanaCameraEngine(
  private val context: Context,
  private val mediaRepo: MediaStoreRepository,
  private val isPrivApp: Boolean,
  private val onCapabilitiesUpdated: (SensorCapabilities) -> Unit,
  private val onMediaSaved: (Uri, Boolean) -> Unit,
  private val onStatusMessage: (String?) -> Unit,
  private val onLensSwitching: (Boolean) -> Unit,
  private val onPortraitMaskUpdated: (LivePortraitMask?) -> Unit,
  private val onFaceSubjectUpdated: (Pair<Float, Float>?, Pair<Float, Float>?) -> Unit,
  private val onSensorFallback: (String, TucanaLens, Float) -> Unit = { _, _, _ -> },
  private val onError: (String?) -> Unit,
) {
  companion object {
    private const val TAG = "TucanaCameraEngine"
    private const val CLOSE_WATCHDOG_MS = 1600L
    private const val FIRST_FRAME_WATCHDOG_MS = 1800L
    private const val STILL_CAPTURE_WATCHDOG_MS = 6500L
    private const val BURST_TIMEOUT_MS = 2200L
    private const val MAX_RECOVERY_ATTEMPTS = 6
    private const val OPMODE_QCFA = 0x8009
    private const val SUPER_RES_BURST_FRAMES = 3
    private val IDENTITY_COLOR_MATRIX = ColorSpaceTransform(
      arrayOf(
        Rational(1, 1), Rational(0, 1), Rational(0, 1),
        Rational(0, 1), Rational(1, 1), Rational(0, 1),
        Rational(0, 1), Rational(0, 1), Rational(1, 1),
      )
    )
  }

  private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
  private val cameraThread = HandlerThread("TucamCameraThread").apply { start() }
  private val cameraHandler = Handler(cameraThread.looper)
  private val analysisThread = HandlerThread("TucamPortraitThread").apply { start() }
  private val analysisHandler = Handler(analysisThread.looper)
  private val sessionExecutor = Executors.newSingleThreadExecutor()
  private val ioExecutor = Executors.newSingleThreadExecutor()
  private val closeExecutor = Executors.newCachedThreadPool { r ->
    Thread(r, "TucamCloseWorker").apply { isDaemon = true }
  }
  private val portraitProcessor = PortraitSegmentationProcessor()

  private val openGeneration = AtomicLong(0L)
  private val sessionGeneration = AtomicLong(0L)
  private val awaitingFirstFrame = AtomicBoolean(false)
  private val isClosing = AtomicBoolean(false)
  private val repeatingUpdateQueued = AtomicBoolean(false)

  private var isAppPaused: Boolean = false
  private var previewSurfaceTexture: SurfaceTexture? = null
  private var previewSurface: Surface? = null
  private var previewSurfaceOwnerId: String? = null
  private var configuredPreviewSize: Size? = null

  private var cameraDevice: CameraDevice? = null
  private var closingCameraDevice: CameraDevice? = null
  private var openingCameraId: String? = null
  private var pendingOpenCameraId: String? = null
  private var pendingOpenGen: Long = 0L
  private var closeWatchdogRunnable: Runnable? = null
  private var firstFrameWatchdogRunnable: Runnable? = null
  private var captureWatchdogRunnable: Runnable? = null
  private var recoveryRunnable: Runnable? = null

  private var captureSession: CameraCaptureSession? = null
  private var currentCharacteristics: CameraCharacteristics? = null
  private var currentCameraId: String? = null

  private var stillReader: ImageReader? = null
  private var stillFormat: Int = ImageFormat.JPEG
  private var stillWidth: Int = 4000
  private var stillHeight: Int = 3000
  private var isSuperResBurstSession: Boolean = false
  private var rawReader: ImageReader? = null
  private var portraitAnalysisReader: ImageReader? = null
  private var mediaRecorder: MediaRecorder? = null
  private var pendingVideoUri: Uri? = null
  private var pendingVideoFile: File? = null
  private var pendingVideoPfd: ParcelFileDescriptor? = null

  private val burstFrames = mutableListOf<ByteArray>()
  private var burstInProgress: Boolean = false
  private var burstOrientationDeg: Int = 0
  private var burstBaseName: String = "IMG_108MP"
  private var burstTimeoutRunnable: Runnable? = null

  private var currentMode: CameraMode = CameraMode.PHOTO
  private var currentLens: TucanaLens = TucanaLens.MAIN
  private var currentZoomRatio: Float = 1.0f
  private var isZoomWheelDragging: Boolean = false
  private var currentFlash: FlashMode = FlashMode.AUTO
  private var currentHdr: HdrMode = HdrMode.AUTO
  private var currentRatio: AspectRatioOption = AspectRatioOption.RATIO_4_3
  private var fullScreenAspect: Float? = null
  private var portraitFNumber: Float = 2.0f
  private var is108Mp: Boolean = false
  private var exposureCompSteps: Int = 0
  private var currentProParams: ProParameters = ProParameters()
  private var proOutputFormat: ProOutputFormat = ProOutputFormat.RAW_AND_JPEG
  private var videoQuality: VideoQualityOption = VideoQualityOption.UHD_4K_30
  private var deviceOrientationDeg: Int = 0

  private var rawFallbackDisabled: Boolean = false
  private var highRes108Tier: Int = 0
  private var mainRecoveryAttempts: Int = 0

  private var pendingCaptureResult: TotalCaptureResult? = null
  private var pendingRawImage: Image? = null
  private var pendingRawName: String = "RAW"
  private var lastPortraitFrameMs: Long = 0L
  private var lastFaceDispatchMs: Long = 0L
  private var portraitSubjectCenter: Pair<Float, Float> = 0.5f to 0.44f
  private var portraitSubjectRadius: Pair<Float, Float> = 0.25f to 0.32f
  private var lastTapFocus: Pair<Float, Float>? = null
  private val startupAuditDone = AtomicBoolean(false)
  private var sessionCreateStartMs: Long = 0L

  fun triggerHalAudit(reason: String = "MANUAL") {
    HalLogInspector.dumpFullHalAndLenses(cameraManager, isPrivApp, reason)
  }

  fun attachPreviewSurface(surfaceTexture: SurfaceTexture) {
    if (startupAuditDone.compareAndSet(false, true)) {
      HalLogInspector.dumpFullHalAndLenses(cameraManager, isPrivApp, "STARTUP")
    }
    cameraHandler.post {
      if (isClosing.get()) return@post
      if (previewSurfaceTexture !== surfaceTexture) {
        runCatching { previewSurface?.release() }
        previewSurface = null
        configuredPreviewSize = null
        previewSurfaceTexture = surfaceTexture
      }
      mainRecoveryAttempts = 0
      if (!isAppPaused) {
        reopenCameraLocked()
      }
    }
  }

  fun detachPreviewSurface() {
    cameraHandler.post {
      openGeneration.incrementAndGet()
      sessionGeneration.incrementAndGet()
      pendingOpenCameraId = null
      cancelTimersLocked()
      closeSessionAndDeviceLocked(waitForOnClosed = true)
      runCatching { previewSurface?.release() }
      previewSurface = null
      configuredPreviewSize = null
      previewSurfaceTexture = null
    }
  }

  fun onAppPaused() {
    cameraHandler.post {
      isAppPaused = true
      openGeneration.incrementAndGet()
      sessionGeneration.incrementAndGet()
      pendingOpenCameraId = null
      cancelTimersLocked()
      onLensSwitching(false)
      closeSessionAndDeviceLocked(waitForOnClosed = true)
    }
  }

  fun onAppResumed() {
    cameraHandler.post {
      if (isClosing.get()) return@post
      isAppPaused = false
      mainRecoveryAttempts = 0
      if (previewSurfaceTexture != null && cameraDevice == null && pendingOpenCameraId == null) {
        reopenCameraLocked()
      }
    }
  }

  fun resetRecoveryState() {
    cameraHandler.post {
      mainRecoveryAttempts = 0
    }
  }

  fun recoverStreamIfStalled() {
    cameraHandler.post {
      if (isClosing.get() || isAppPaused || mediaRecorder != null) return@post
      if (previewSurfaceTexture == null) return@post
      if (closingCameraDevice != null || pendingOpenCameraId != null || openingCameraId != null) return@post
      val activeId = currentCameraId ?: "0"
      if (cameraDevice == null || captureSession == null || previewSurface?.isValid != true) {
        Log.w(TAG, "Stream watchdog detected inactive pipeline; cleanly reopening sensor")
        runCatching { previewSurface?.release() }
        previewSurface = null
        previewSurfaceOwnerId = null
        reopenCameraLocked()
      } else if (activeId != "0" && activeId != "1") {
        // Active auxiliary sensor has open session yet stopped producing frames -> fall back cleanly
        Log.w(TAG, "Auxiliary sensor $activeId stalled in live stream; failing over cleanly")
        performAuxFallbackLocked(activeId, "live stream stalled (no frame)")
      } else {
        Log.w(TAG, "Main sensor stream stalled; resetting surface and session")
        HalLogInspector.logEvent("WATCHDOG", "Main sensor $activeId stream stalled -> recreating session")
        runCatching { previewSurface?.release() }
        previewSurface = null
        previewSurfaceOwnerId = null
        createCaptureSessionLocked()
      }
    }
  }

  fun notifyPreviewFrameRendered() {
    if (!awaitingFirstFrame.getAndSet(false)) return
    val elapsed = (System.currentTimeMillis() - sessionCreateStartMs).coerceAtLeast(0L)
    val camId = currentCameraId ?: "?"
    HalLogInspector.logFirstFrame(camId, elapsed, timedOut = false)
    cameraHandler.post {
      cancelFirstFrameWatchdogLocked()
      onLensSwitching(false)
    }
  }

  fun updateOrientation(degrees: Int) {
    deviceOrientationDeg = degrees
  }

  fun configure(
    mode: CameraMode,
    lens: TucanaLens,
    zoomRatio: Float,
    isZoomDragging: Boolean,
    flashMode: FlashMode,
    hdrMode: HdrMode,
    aspectRatio: AspectRatioOption,
    screenAspect: Float?,
    fNumber: Float,
    enable108Mp: Boolean,
    exposureSteps: Int,
    proParams: ProParameters,
    proFormat: ProOutputFormat,
    videoOption: VideoQualityOption,
  ) {
    cameraHandler.post {
      if (isClosing.get()) return@post

      val effective108Mp = mode == CameraMode.MP_108 || enable108Mp
      val resolvedId = CameraCharacteristicsHelper.resolveTargetCameraId(
        cameraManager = cameraManager,
        mode = mode,
        lens = lens,
        enable108Mp = effective108Mp,
      )
      val activeOrPendingId = pendingOpenCameraId ?: openingCameraId ?: currentCameraId
      val cameraIdChanged = resolvedId != null && resolvedId != activeOrPendingId

      val needsSessionRebuild =
        currentMode != mode ||
          is108Mp != effective108Mp ||
          proOutputFormat != proFormat ||
          videoQuality != videoOption

      val needsRepeatingUpdate =
        currentLens != lens ||
          currentZoomRatio != zoomRatio ||
          isZoomWheelDragging != isZoomDragging ||
          currentFlash != flashMode ||
          currentHdr != hdrMode ||
          portraitFNumber != fNumber ||
          exposureCompSteps != exposureSteps ||
          currentProParams != proParams

      if (is108Mp != effective108Mp || cameraIdChanged) highRes108Tier = 0
      if (currentMode != mode || currentLens != lens || proOutputFormat != proFormat) {
        rawFallbackDisabled = false
      }
      if (currentMode != mode && mode != CameraMode.PORTRAIT) {
        onFaceSubjectUpdated(null, null)
        onPortraitMaskUpdated(null)
      }
      if (cameraIdChanged || currentLens != lens) {
        lastTapFocus = null
      }

      currentMode = mode
      currentLens = lens
      currentZoomRatio = zoomRatio
      isZoomWheelDragging = isZoomDragging
      currentFlash = flashMode
      currentHdr = hdrMode
      currentRatio = aspectRatio
      fullScreenAspect = screenAspect
      portraitFNumber = fNumber
      is108Mp = effective108Mp
      exposureCompSteps = exposureSteps
      currentProParams = proParams
      proOutputFormat = proFormat
      videoQuality = videoOption

      HalLogInspector.updateSnapshot {
        it.copy(
          mode = mode.name,
          lens = "${lens.shortLabel}(id=${lens.physicalId})",
          zoomRatio = zoomRatio,
          is108Mp = effective108Mp,
          isPrivApp = isPrivApp,
        )
      }
      if (cameraIdChanged) {
        HalLogInspector.logLensOrModeSwitch(
          mode = mode.name,
          lens = "${lens.shortLabel}(id=${lens.physicalId})",
          zoomRatio = zoomRatio,
          resolvedCameraId = resolvedId,
          reason = "configure(prev=$activeOrPendingId)",
        )
      }

      if (previewSurfaceTexture == null || isAppPaused) return@post

      if (cameraIdChanged || (cameraDevice == null && closingCameraDevice == null && pendingOpenCameraId == null && openingCameraId == null)) {
        if (cameraIdChanged && activeOrPendingId != null) {
          onLensSwitching(true)
        }
        reopenCameraLocked(resolvedId)
      } else if (pendingOpenCameraId != null || openingCameraId != null || closingCameraDevice != null) {
        // Transition in progress; onClosed/onOpened will apply latest state cleanly.
      } else if (needsSessionRebuild) {
        createCaptureSessionLocked()
      } else if (needsRepeatingUpdate) {
        scheduleRepeatingPreviewLocked()
      }
    }
  }

  fun triggerTapToFocus(normX: Float, normY: Float) {
    cameraHandler.post {
      val clampedTap = normX.coerceIn(0.08f, 0.92f) to normY.coerceIn(0.08f, 0.92f)
      lastTapFocus = clampedTap
      if (currentMode == CameraMode.PORTRAIT) {
        portraitSubjectCenter = clampedTap
      }
      val device = cameraDevice ?: return@post
      val session = captureSession ?: return@post
      val chars = currentCharacteristics ?: return@post
      val activeArray = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return@post
      val surface = previewSurface?.takeIf { it.isValid } ?: return@post

      val regionHalf = (activeArray.width() * 0.08f).toInt().coerceAtLeast(40)
      val fx = (normX.coerceIn(0f, 1f) * activeArray.width()).toInt()
      val fy = (normY.coerceIn(0f, 1f) * activeArray.height()).toInt()
      val rect = android.graphics.Rect(
        (fx - regionHalf).coerceAtLeast(0),
        (fy - regionHalf).coerceAtLeast(0),
        (fx + regionHalf).coerceAtMost(activeArray.width()),
        (fy + regionHalf).coerceAtMost(activeArray.height()),
      )
      val meteringRect = MeteringRectangle(rect, MeteringRectangle.METERING_WEIGHT_MAX - 1)

      runCatching {
        val triggerBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
        triggerBuilder.addTarget(surface)
        applyCommonParams(triggerBuilder, chars, isStillCapture = false)
        triggerBuilder.set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(meteringRect))
        triggerBuilder.set(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(meteringRect))
        triggerBuilder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO)
        triggerBuilder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START)
        session.capture(triggerBuilder.build(), null, cameraHandler)
      }
    }
  }

  fun capturePhoto() {
    cameraHandler.post {
      val device = cameraDevice ?: run {
        onError("Caméra non prête")
        return@post
      }
      val session = captureSession ?: run {
        onError("Session caméra en initialisation")
        return@post
      }
      val chars = currentCharacteristics ?: return@post
      val targetStillSurface = stillReader?.surface?.takeIf { it.isValid } ?: run {
        onError("Surface de capture indisponible")
        return@post
      }

      if (isSuperResBurstSession) {
        startSuperResBurstCaptureLocked(device, session, chars, targetStillSurface)
        return@post
      }

      onStatusMessage(
        when {
          is108Mp && stillWidth >= 12000 -> "Capture 108 MP HAL…"
          is108Mp -> "Capture haute résolution…"
          currentMode == CameraMode.NIGHT -> "Traitement SuperNight…"
          currentMode == CameraMode.PORTRAIT -> "Traitement Portrait Bokeh…"
          else -> null
        }
      )

      val shouldSaveRaw = shouldUseRawOnCurrentSession(chars)
      val saveStill = !shouldSaveRaw || proOutputFormat != ProOutputFormat.RAW_DNG
      val rawSurface = if (shouldSaveRaw) rawReader?.surface?.takeIf { it.isValid } else null
      pendingCaptureResult = null
      runCatching { pendingRawImage?.close() }
      pendingRawImage = null
      val prefix = when {
        is108Mp && stillWidth >= 12000 -> "IMG_108MP"
        else -> "IMG"
      }
      pendingRawName = mediaRepo.createTimestampName(prefix)

      runCatching {
        val builder = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
        if (saveStill) builder.addTarget(targetStillSurface)
        previewSurface?.takeIf { it.isValid }?.let { builder.addTarget(it) }
        if (rawSurface != null) builder.addTarget(rawSurface)

        applyCommonParams(builder, chars, isStillCapture = true)
        val sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        val jpegRotation = computeJpegRotation(sensorOrientation, chars)
        if (stillFormat == ImageFormat.JPEG) {
          builder.set(CaptureRequest.JPEG_ORIENTATION, jpegRotation)
          builder.set(CaptureRequest.JPEG_QUALITY, 98.toByte())
        }

        if (is108Mp && stillWidth >= 12000) {
          XiaomiVendorTags.setByte(builder, chars, XiaomiVendorTags.QUADCFA_ENABLED, 1)
          XiaomiVendorTags.setByte(builder, chars, XiaomiVendorTags.REMOSAIC_ENABLED, 1)
          XiaomiVendorTags.setByte(builder, chars, XiaomiVendorTags.MFNR_ENABLED, 0)
          XiaomiVendorTags.setByte(builder, chars, XiaomiVendorTags.HDR_ENABLED, 0)
        } else {
          XiaomiVendorTags.setByte(builder, chars, XiaomiVendorTags.QUADCFA_ENABLED, 0)
          XiaomiVendorTags.setByte(builder, chars, XiaomiVendorTags.REMOSAIC_ENABLED, 0)
          val mfnr: Byte = if (currentMode != CameraMode.PRO) 1 else 0
          XiaomiVendorTags.setByte(builder, chars, XiaomiVendorTags.MFNR_ENABLED, mfnr)
        }

        applyCaptureFlashMode(builder)
        scheduleStillCaptureWatchdogLocked()

        session.capture(
          builder.build(),
          object : CameraCaptureSession.CaptureCallback() {
            override fun onCaptureCompleted(
              session: CameraCaptureSession,
              request: CaptureRequest,
              result: TotalCaptureResult,
            ) {
              if (shouldSaveRaw) {
                pendingCaptureResult = result
                tryFlushPendingRaw(chars)
              }
            }

            override fun onCaptureFailed(
              session: CameraCaptureSession,
              request: CaptureRequest,
              failure: android.hardware.camera2.CaptureFailure,
            ) {
              cancelStillCaptureWatchdogLocked()
              HalLogInspector.logError(
                TAG,
                "onCaptureFailed id=${currentCameraId ?: "?"} mode=$currentMode reason=${failure.reason}",
              )
              if (is108Mp && highRes108Tier < 2) {
                highRes108Tier = 2
                onError(null)
                onStatusMessage("108 MP HAL refusé → Streaming Kotlin")
                createCaptureSessionLocked()
              } else {
                onStatusMessage(null)
                onError("Échec de capture (HAL ${failure.reason})")
              }
            }
          },
          cameraHandler,
        )
      }.onFailure { err ->
        cancelStillCaptureWatchdogLocked()
        Log.e(TAG, "Capture failed", err)
        HalLogInspector.logError(TAG, "capturePhoto failed on id=${currentCameraId ?: "?"} mode=$currentMode", err)
        onStatusMessage(null)
        onError("Échec de capture : ${err.localizedMessage ?: "erreur HAL"}")
      }
    }
  }

  private fun startSuperResBurstCaptureLocked(
    device: CameraDevice,
    session: CameraCaptureSession,
    chars: CameraCharacteristics,
    targetStillSurface: Surface,
  ) {
    cancelBurstTimerLocked()
    burstFrames.clear()
    burstInProgress = true
    val sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
    burstOrientationDeg = computeJpegRotation(sensorOrientation, chars)
    burstBaseName = mediaRepo.createTimestampName("IMG_108MP")

    onStatusMessage("Capture 108 MP (rafale ${SUPER_RES_BURST_FRAMES}×27 MP)…")

    val timeout = Runnable {
      if (!burstInProgress) return@Runnable
      flushSuperResBurstLocked()
    }
    burstTimeoutRunnable = timeout
    cameraHandler.postDelayed(timeout, BURST_TIMEOUT_MS)

    runCatching {
      val requests = (0 until SUPER_RES_BURST_FRAMES).map {
        device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
          addTarget(targetStillSurface)
          previewSurface?.takeIf { it.isValid }?.let { addTarget(it) }
          applyCommonParams(this, chars, isStillCapture = true)
          XiaomiVendorTags.setByte(this, chars, XiaomiVendorTags.QUADCFA_ENABLED, 0)
          XiaomiVendorTags.setByte(this, chars, XiaomiVendorTags.REMOSAIC_ENABLED, 0)
          XiaomiVendorTags.setByte(this, chars, XiaomiVendorTags.MFNR_ENABLED, 0)
          applyCaptureFlashMode(this)
        }.build()
      }
      session.captureBurst(requests, null, cameraHandler)
    }.onFailure { err ->
      Log.w(TAG, "Burst capture failed (${err.message}); falling back to single Super-Res shot")
      runCatching {
        val single = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
          addTarget(targetStillSurface)
          previewSurface?.takeIf { it.isValid }?.let { addTarget(it) }
          applyCommonParams(this, chars, isStillCapture = true)
          applyCaptureFlashMode(this)
        }.build()
        session.capture(single, null, cameraHandler)
      }.onFailure {
        cancelBurstTimerLocked()
        burstInProgress = false
        burstFrames.clear()
        onStatusMessage(null)
        onError("Échec rafale 108 MP : ${it.localizedMessage ?: "erreur HAL"}")
      }
    }
  }

  private fun flushSuperResBurstLocked() {
    if (!burstInProgress) return
    cancelBurstTimerLocked()
    burstInProgress = false

    val framesSnapshot = burstFrames.toList()
    burstFrames.clear()
    if (framesSnapshot.isEmpty()) {
      onStatusMessage(null)
      onError("Aucune image reçue pour le 108 MP")
      return
    }

    val srcW = stillWidth
    val srcH = stillHeight
    val orient = burstOrientationDeg
    val baseName = burstBaseName
    val camIdSnap = currentCameraId ?: "0"
    onStatusMessage("Assemblage Kotlin 108 MP (12032×9024)…")

    ioExecutor.execute {
      runCatching {
        val uri = mediaRepo.saveSuperRes108MpBurst(
          framesNv21 = framesSnapshot,
          srcWidth = srcW,
          srcHeight = srcH,
          orientationDegrees = orient,
          baseName = baseName,
        )
        onStatusMessage(null)
        if (uri != null) {
          HalLogInspector.logCaptureOutcome(
            mode = "MP_108_STREAM",
            cameraId = camIdSnap,
            requestedDesc = "${srcW}x${srcH} frames=${framesSnapshot.size}",
            savedDesc = "12032x9024 uri=$uri",
            success = true,
          )
          onMediaSaved(uri, false)
        } else {
          HalLogInspector.logCaptureOutcome(
            mode = "MP_108_STREAM",
            cameraId = camIdSnap,
            requestedDesc = "${srcW}x${srcH}",
            savedDesc = "null",
            success = false,
          )
          onError("Impossible d'enregistrer l'image 108 MP")
        }
      }.onFailure { err ->
        Log.w(TAG, "108MP Kotlin streaming save failed: ${err.message}")
        HalLogInspector.logError(TAG, "108MP streaming save failed on id=$camIdSnap", err)
        onStatusMessage(null)
        onError("Erreur encodage 108 MP")
      }
    }
  }

  private fun applyCaptureFlashMode(builder: CaptureRequest.Builder) {
    when (currentFlash) {
      FlashMode.ON -> {
        builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON_ALWAYS_FLASH)
        builder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_SINGLE)
      }
      FlashMode.AUTO -> {
        if (currentMode != CameraMode.PRO || !currentProParams.isAnyManual) {
          builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH)
        }
      }
      FlashMode.TORCH -> {
        builder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_TORCH)
      }
      FlashMode.OFF -> {
        builder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
      }
    }
  }

  fun startVideoRecording(hasAudioPermission: Boolean, onStarted: (Boolean) -> Unit) {
    cameraHandler.post {
      val device = cameraDevice ?: run {
        onStarted(false)
        return@post
      }
      val chars = currentCharacteristics ?: run {
        onStarted(false)
        return@post
      }
      val surface = previewSurface?.takeIf { it.isValid } ?: run {
        onStarted(false)
        return@post
      }

      val (videoSize, safeAeFpsRange) = CameraCharacteristicsHelper.chooseVideoConfig(chars, videoQuality)
      val hfr60Capable = videoQuality.targetFps >= 60 &&
        CameraCharacteristicsHelper.supportsHfr60ForSize(chars, videoSize)
      val encoderFps = if (hfr60Capable) 60 else safeAeFpsRange.upper.coerceAtLeast(30)

      val (targetUri, targetFile) = mediaRepo.prepareVideoTarget()
      pendingVideoUri = targetUri
      pendingVideoFile = targetFile

      val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        MediaRecorder(context)
      } else {
        @Suppress("DEPRECATION")
        MediaRecorder()
      }

      try {
        if (hasAudioPermission) {
          recorder.setAudioSource(MediaRecorder.AudioSource.CAMCORDER)
        }
        recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE)
        recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)

        val pfd = targetUri?.let { context.contentResolver.openFileDescriptor(it, "w") }
        pendingVideoPfd = pfd
        if (pfd != null) {
          recorder.setOutputFile(pfd.fileDescriptor)
        } else if (targetFile != null) {
          recorder.setOutputFile(targetFile.absolutePath)
        }

        val bitrate = when {
          videoSize.width >= 3840 -> 45_000_000
          encoderFps >= 60 -> 28_000_000
          else -> 18_000_000
        }
        recorder.setVideoEncodingBitRate(bitrate)
        recorder.setVideoFrameRate(encoderFps)
        recorder.setVideoSize(videoSize.width, videoSize.height)
        recorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
        if (hasAudioPermission) {
          recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
          recorder.setAudioEncodingBitRate(192_000)
          recorder.setAudioSamplingRate(48_000)
        }

        val sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        recorder.setOrientationHint(computeJpegRotation(sensorOrientation, chars))
        recorder.prepare()
        mediaRecorder = recorder

        val recordSurface = recorder.surface
        val targets = listOf(surface, recordSurface)
        closeSessionOnlyLocked()

        val sGen = sessionGeneration.incrementAndGet()
        val callback = object : CameraCaptureSession.StateCallback() {
          override fun onConfigured(session: CameraCaptureSession) {
            if (sGen != sessionGeneration.get() || isClosing.get() || device != cameraDevice) {
              runCatching { session.close() }
              onStarted(false)
              return
            }
            captureSession = session
            runCatching {
              val req = device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD)
              req.addTarget(surface)
              req.addTarget(recordSurface)
              req.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, safeAeFpsRange)
              if (hfr60Capable) {
                XiaomiVendorTags.setByte(req, chars, XiaomiVendorTags.HFR_PREVIEW, 1)
              }
              applyCommonParams(req, chars, isStillCapture = false)
              session.setRepeatingRequest(req.build(), null, cameraHandler)
              recorder.start()
              onStarted(true)
            }.onFailure {
              cleanupRecorderOnFailure(recorder)
              mediaRepo.discardVideo(pendingVideoUri, pendingVideoFile)
              pendingVideoUri = null
              pendingVideoFile = null
              onStarted(false)
              createCaptureSessionLocked()
            }
          }

          override fun onConfigureFailed(session: CameraCaptureSession) {
            cleanupRecorderOnFailure(recorder)
            mediaRepo.discardVideo(pendingVideoUri, pendingVideoFile)
            pendingVideoUri = null
            pendingVideoFile = null
            onStarted(false)
            createCaptureSessionLocked()
          }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
          val configs = targets.map { OutputConfiguration(it) }
          val sessionConfig = SessionConfiguration(
            SessionConfiguration.SESSION_REGULAR,
            configs,
            sessionExecutor,
            callback,
          )
          device.createCaptureSession(sessionConfig)
        } else {
          @Suppress("DEPRECATION")
          device.createCaptureSession(targets, callback, cameraHandler)
        }
      } catch (t: Throwable) {
        Log.e(TAG, "Failed to start MediaRecorder", t)
        cleanupRecorderOnFailure(recorder)
        mediaRepo.discardVideo(targetUri, targetFile)
        pendingVideoUri = null
        pendingVideoFile = null
        onStarted(false)
      }
    }
  }

  fun stopVideoRecording() {
    cameraHandler.post {
      val recorder = mediaRecorder
      mediaRecorder = null
      if (recorder != null) {
        runCatching { recorder.stop() }
        runCatching { recorder.reset() }
        runCatching { recorder.release() }
      }
      runCatching { pendingVideoPfd?.close() }
      pendingVideoPfd = null
      val uri = pendingVideoUri
      pendingVideoUri = null
      pendingVideoFile = null
      if (uri != null) {
        mediaRepo.finalizeVideo(uri)
        onMediaSaved(uri, true)
      }
      createCaptureSessionLocked()
    }
  }

  fun release() {
    isClosing.set(true)
    openGeneration.incrementAndGet()
    sessionGeneration.incrementAndGet()
    cameraHandler.post {
      pendingOpenCameraId = null
      cancelTimersLocked()
      closeSessionAndDeviceLocked(waitForOnClosed = false)
      runCatching { previewSurface?.release() }
      previewSurface = null
      configuredPreviewSize = null
      portraitProcessor.close()
      cameraThread.quitSafely()
      analysisThread.quitSafely()
      sessionExecutor.shutdown()
      ioExecutor.shutdown()
      closeExecutor.shutdown()
    }
  }

  private fun reopenCameraLocked(overrideCameraId: String? = null) {
    if (isClosing.get() || isAppPaused) return
    val targetId = overrideCameraId
      ?: CameraCharacteristicsHelper.resolveTargetCameraId(
        cameraManager = cameraManager,
        mode = currentMode,
        lens = currentLens,
        enable108Mp = is108Mp,
      )
      ?: run {
        onLensSwitching(false)
        onError("Aucune caméra détectée sur cet appareil.")
        return
      }

    val openGen = openGeneration.incrementAndGet()
    sessionGeneration.incrementAndGet()
    cancelTimersLocked()
    pendingOpenCameraId = targetId
    pendingOpenGen = openGen

    if (cameraDevice != null || closingCameraDevice != null || openingCameraId != null) {
      closeSessionAndDeviceLocked(waitForOnClosed = true)
      scheduleCloseWatchdogLocked(openGen)
      return
    }

    openPendingCameraLocked()
  }

  @SuppressLint("MissingPermission")
  private fun openPendingCameraLocked() {
    if (isClosing.get() || isAppPaused || closingCameraDevice != null || openingCameraId != null) return
    val targetId = pendingOpenCameraId ?: return
    val openGen = pendingOpenGen
    if (openGen != openGeneration.get()) return
    pendingOpenCameraId = null
    cancelCloseWatchdogLocked()
    currentCameraId = targetId

    val chars = runCatching { cameraManager.getCameraCharacteristics(targetId) }
      .onFailure { HalLogInspector.logError(TAG, "getCameraCharacteristics($targetId) threw", it) }
      .getOrNull()
    if (chars == null) {
      if (targetId != "0") {
        reopenCameraLocked("0")
      } else {
        onLensSwitching(false)
        onError("Impossible de lire les caractéristiques du capteur $targetId")
      }
      return
    }
    currentCharacteristics = chars
    val caps = CameraCharacteristicsHelper.readCapabilities(
      cameraManager, targetId, chars, currentLens, currentRatio
    )
    onCapabilitiesUpdated(caps)

    openingCameraId = targetId
    HalLogInspector.logCameraOpenAttempt(targetId, isPrivApp, openGen)
    runCatching {
      cameraManager.openCamera(
        targetId,
        object : CameraDevice.StateCallback() {
          override fun onOpened(camera: CameraDevice) {
            if (openingCameraId == targetId) openingCameraId = null
            HalLogInspector.logCameraState(targetId, "OPENED", "openGen=$openGen currentGen=${openGeneration.get()}")
            if (openGen != openGeneration.get() || isClosing.get() || isAppPaused) {
              closingCameraDevice = camera
              closeExecutor.execute { runCatching { camera.close() } }
              return
            }
            cameraDevice = camera
            onError(null)
            createCaptureSessionLocked()
          }

          override fun onClosed(camera: CameraDevice) {
            if (openingCameraId == targetId) openingCameraId = null
            HalLogInspector.logCameraState(targetId, "CLOSED")
            if (closingCameraDevice === camera) {
              closingCameraDevice = null
            }
            if (cameraDevice === camera) {
              cameraDevice = null
            }
            cancelCloseWatchdogLocked()
            if (!isClosing.get() && !isAppPaused) {
              openPendingCameraLocked()
            }
          }

          override fun onDisconnected(camera: CameraDevice) {
            if (openingCameraId == targetId) openingCameraId = null
            HalLogInspector.logCameraState(targetId, "DISCONNECTED")
            if (cameraDevice === camera) cameraDevice = null
            previewSurfaceOwnerId = null
            closingCameraDevice = camera
            closeExecutor.execute { runCatching { camera.close() } }
            onLensSwitching(false)
            if (!isClosing.get() && !isAppPaused && previewSurfaceTexture != null &&
              openGen == openGeneration.get() && mainRecoveryAttempts < MAX_RECOVERY_ATTEMPTS
            ) {
              mainRecoveryAttempts += 1
              Log.w(TAG, "Camera $targetId disconnected; scheduling clean recovery #$mainRecoveryAttempts")
              scheduleDelayedRecoveryLocked(targetId, 450L)
            }
          }

          override fun onError(camera: CameraDevice, error: Int) {
            if (openingCameraId == targetId) openingCameraId = null
            HalLogInspector.logCameraState(targetId, "ERROR_$error", "isClosing=${isClosing.get()} openGenMatch=${openGen == openGeneration.get()}")
            if (cameraDevice === camera) cameraDevice = null
            previewSurfaceOwnerId = null
            closingCameraDevice = camera
            closeExecutor.execute { runCatching { camera.close() } }
            if (openGen != openGeneration.get() || isClosing.get() || isAppPaused) return

            val isTransientResourceError = error == CameraDevice.StateCallback.ERROR_CAMERA_IN_USE ||
              error == CameraDevice.StateCallback.ERROR_MAX_CAMERAS_IN_USE ||
              error == CameraDevice.StateCallback.ERROR_CAMERA_DEVICE

            if (targetId != "0" && targetId != "1" && !isTransientResourceError) {
              performAuxFallbackLocked(targetId, "CameraDevice.onError($error)")
            } else if (mainRecoveryAttempts < MAX_RECOVERY_ATTEMPTS) {
              mainRecoveryAttempts += 1
              val delayMs = (450L * mainRecoveryAttempts).coerceAtMost(1800L)
              Log.w(TAG, "Recovering camera $targetId from error=$error (attempt $mainRecoveryAttempts)")
              scheduleDelayedRecoveryLocked(targetId, delayMs)
            } else if (targetId != "0" && targetId != "1") {
              performAuxFallbackLocked(targetId, "CameraDevice.onError($error) after $mainRecoveryAttempts retries")
            } else {
              onLensSwitching(false)
              onError("Erreur Camera2 ($error) sur le capteur $targetId")
            }
          }
        },
        cameraHandler,
      )
    }.onFailure { err ->
      if (openingCameraId == targetId) openingCameraId = null
      val reasonCode = (err as? android.hardware.camera2.CameraAccessException)?.reason
      HalLogInspector.logError(TAG, "openCamera($targetId) failed synchronously reason=$reasonCode", err)
      val isBusyException = reasonCode in listOf(
        android.hardware.camera2.CameraAccessException.CAMERA_IN_USE,
        android.hardware.camera2.CameraAccessException.MAX_CAMERAS_IN_USE,
      )
      if (isBusyException && mainRecoveryAttempts < MAX_RECOVERY_ATTEMPTS) {
        mainRecoveryAttempts += 1
        scheduleDelayedRecoveryLocked(targetId, 500L)
      } else if (targetId != "0" && targetId != "1") {
        performAuxFallbackLocked(targetId, "openCamera exception reason=$reasonCode")
      } else {
        onLensSwitching(false)
        onError("Impossible d'ouvrir la caméra $targetId : ${err.localizedMessage ?: "Permission refusée"}")
      }
    }
  }

  private fun performAuxFallbackLocked(failedId: String, reason: String) {
    CameraCharacteristicsHelper.markCameraBlocked(failedId)
    val available = CameraCharacteristicsHelper.discoverReachableIds(cameraManager)
    if (failedId == "11" && CameraCharacteristicsHelper.shouldGuardStandalone5x(cameraManager, available)) {
      CameraCharacteristicsHelper.markCameraBlocked("5")
      HalLogInspector.recordSensorStatus("5", "GUARDED_NO_XIAOMI_SAT")
      HalLogInspector.logEvent(
        "HAL_GUARD",
        "Guarding standalone ID 5 (OV08A10) after SAT ID 11 failure — routing 5x safely via ID 2 (S5K2L7 2.5x hybrid) to protect camerahalserver",
      )
    }
    mainRecoveryAttempts = 0
    val is5xId = failedId == "5" || failedId == "11"
    val fallbackId = when {
      is5xId && !CameraCharacteristicsHelper.isCameraBlocked("2") -> "2"
      else -> "0"
    }
    val fallbackLens = when {
      is5xId && fallbackId == "2" -> TucanaLens.TELE_5X
      fallbackId == "2" -> TucanaLens.TELE_2X
      else -> TucanaLens.MAIN
    }
    val adjustedZoom = when {
      is5xId -> currentZoomRatio.coerceAtLeast(5.0f)
      failedId == "2" -> currentZoomRatio.coerceAtLeast(2.0f)
      else -> 1.0f
    }
    HalLogInspector.logError(
      TAG,
      "FAILOVER id=$failedId ($reason) -> fallbackId=$fallbackId lens=${fallbackLens.shortLabel} zoom=${adjustedZoom}x",
    )
    onLensSwitching(false)
    onStatusMessage(
      when {
        is5xId -> "5x hybride actif (ID $fallbackId sans gel HAL)"
        failedId == "2" -> "2x numérique (capteur 2 indisponible)"
        else -> "Capteur $failedId indisponible → ID $fallbackId"
      }
    )
    onSensorFallback(failedId, fallbackLens, adjustedZoom)
    reopenCameraLocked(fallbackId)
  }

  private fun scheduleDelayedRecoveryLocked(targetId: String, delayMs: Long) {
    recoveryRunnable?.let { cameraHandler.removeCallbacks(it) }
    val expectedGen = openGeneration.get()
    val r = Runnable {
      if (isClosing.get() || isAppPaused || expectedGen != openGeneration.get()) return@Runnable
      reopenCameraLocked(targetId)
    }
    recoveryRunnable = r
    cameraHandler.postDelayed(r, delayMs)
  }

  private fun scheduleCloseWatchdogLocked(expectedGen: Long) {
    cancelCloseWatchdogLocked()
    val r = Runnable {
      if (isClosing.get() || isAppPaused || expectedGen != openGeneration.get()) return@Runnable
      if (closingCameraDevice != null || openingCameraId != null) {
        Log.w(TAG, "Emergency close watchdog expired; clearing stale close/open handle")
        closingCameraDevice = null
        openingCameraId = null
      }
      openPendingCameraLocked()
    }
    closeWatchdogRunnable = r
    cameraHandler.postDelayed(r, CLOSE_WATCHDOG_MS)
  }

  private fun scheduleFirstFrameWatchdogLocked(expectedSessionGen: Long, activeId: String) {
    cancelFirstFrameWatchdogLocked()
    awaitingFirstFrame.set(true)
    val r = Runnable {
      if (isClosing.get() || isAppPaused || expectedSessionGen != sessionGeneration.get()) return@Runnable
      if (!awaitingFirstFrame.getAndSet(false)) return@Runnable
      HalLogInspector.logFirstFrame(activeId, FIRST_FRAME_WATCHDOG_MS, timedOut = true)

      if (activeId != "0" && activeId != "1") {
        Log.w(TAG, "Sensor $activeId timed out before delivering first frame; seamless failover")
        performAuxFallbackLocked(activeId, "first-frame timeout after ${FIRST_FRAME_WATCHDOG_MS}ms")
      } else {
        onLensSwitching(false)
      }
    }
    firstFrameWatchdogRunnable = r
    cameraHandler.postDelayed(r, FIRST_FRAME_WATCHDOG_MS)
  }

  private fun scheduleStillCaptureWatchdogLocked() {
    cancelStillCaptureWatchdogLocked()
    val sGen = sessionGeneration.get()
    val r = Runnable {
      if (isClosing.get() || isAppPaused || sGen != sessionGeneration.get()) return@Runnable
      HalLogInspector.logError(TAG, "Still capture watchdog timeout on id=${currentCameraId ?: "?"} mode=$currentMode tier108=$highRes108Tier")
      if (is108Mp && highRes108Tier < 2) {
        highRes108Tier = 2
        onError(null)
        onStatusMessage("108 MP HAL bloqué → Streaming Kotlin")
        createCaptureSessionLocked()
      } else {
        onStatusMessage(null)
        onError("Capture expirée — réessayez")
      }
    }
    captureWatchdogRunnable = r
    cameraHandler.postDelayed(r, STILL_CAPTURE_WATCHDOG_MS)
  }

  private fun cancelStillCaptureWatchdogLocked() {
    captureWatchdogRunnable?.let { cameraHandler.removeCallbacks(it) }
    captureWatchdogRunnable = null
  }

  private fun cancelFirstFrameWatchdogLocked() {
    firstFrameWatchdogRunnable?.let { cameraHandler.removeCallbacks(it) }
    firstFrameWatchdogRunnable = null
  }

  private fun cancelCloseWatchdogLocked() {
    closeWatchdogRunnable?.let { cameraHandler.removeCallbacks(it) }
    closeWatchdogRunnable = null
  }

  private fun cancelBurstTimerLocked() {
    burstTimeoutRunnable?.let { cameraHandler.removeCallbacks(it) }
    burstTimeoutRunnable = null
  }

  private fun cancelTimersLocked() {
    cancelCloseWatchdogLocked()
    cancelFirstFrameWatchdogLocked()
    cancelStillCaptureWatchdogLocked()
    cancelBurstTimerLocked()
    recoveryRunnable?.let { cameraHandler.removeCallbacks(it) }
    recoveryRunnable = null
  }

  private fun ensurePreviewSurfaceLocked(previewSize: Size, activeCameraId: String): Surface? {
    val st = previewSurfaceTexture ?: return null
    val existing = previewSurface
    // Always allocate a fresh Surface when switching physical CameraDevice IDs to avoid CamX BufferQueue deadlocks
    if (existing != null && existing.isValid && previewSurfaceOwnerId == activeCameraId) {
      if (configuredPreviewSize != previewSize) {
        runCatching { st.setDefaultBufferSize(previewSize.width, previewSize.height) }
        configuredPreviewSize = previewSize
      }
      return existing
    }
    runCatching { existing?.release() }
    previewSurface = null
    runCatching { st.setDefaultBufferSize(previewSize.width, previewSize.height) }
    val newSurface = Surface(st)
    previewSurface = newSurface
    previewSurfaceOwnerId = activeCameraId
    configuredPreviewSize = previewSize
    return newSurface
  }

  private fun createCaptureSessionLocked() {
    val device = cameraDevice ?: return
    val chars = currentCharacteristics ?: return
    val activeId = currentCameraId ?: "0"

    if (is108Mp && highRes108Tier == 0 &&
      !CameraCharacteristicsHelper.isStandardMap108MpSupported(chars) &&
      !CameraCharacteristicsHelper.hasQcfa108Mp(chars)
    ) {
      highRes108Tier = 2
    }

    val sGen = sessionGeneration.incrementAndGet()
    closeSessionOnlyLocked()
    releaseReadersLocked()

    val previewSize = CameraCharacteristicsHelper.choosePreviewSize(chars)
    val pSurface = ensurePreviewSurfaceLocked(previewSize, activeId) ?: return

    val highResPlan = if (is108Mp) {
      CameraCharacteristicsHelper.choose108MpPlan(chars, highRes108Tier)
    } else {
      val sz = CameraCharacteristicsHelper.chooseJpegSize(
        chars, AspectRatioOption.RATIO_4_3, is108Mp = false, highResTier = 0
      )
      HighRes108Plan(sz, ImageFormat.JPEG, useQcfaSession = false, useSuperResBurst = false, tier = 0)
    }

    val captureSize = highResPlan.size
    val captureFormat = highResPlan.imageFormat
    stillFormat = captureFormat
    stillWidth = captureSize.width
    stillHeight = captureSize.height
    isSuperResBurstSession = is108Mp && highResPlan.useSuperResBurst

    val resLabel = if (is108Mp) {
      CameraCharacteristicsHelper.format108MpPlanLabel(highResPlan)
    } else {
      CameraCharacteristicsHelper.formatResolutionLabel(captureSize)
    }
    onCapabilitiesUpdated(
      CameraCharacteristicsHelper.readCapabilities(
        cameraManager = cameraManager,
        activeCameraId = activeId,
        characteristics = chars,
        lens = currentLens,
        aspectRatio = currentRatio,
        activeHighResLabel = resLabel,
      )
    )

    val readerCapacity = when {
      isSuperResBurstSession -> 4
      is108Mp -> 1
      else -> 2
    }
    val sReader = ImageReader.newInstance(
      captureSize.width,
      captureSize.height,
      captureFormat,
      readerCapacity,
    )
    val activeW = captureSize.width
    val sensorOrientSnap = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
    val yuvOrientation = computeJpegRotation(sensorOrientSnap, chars)
    val superResSnap = isSuperResBurstSession

    sReader.setOnImageAvailableListener({ reader ->
      cancelStillCaptureWatchdogLocked()
      val ratioSnap = currentRatio
      val screenAspectSnap = fullScreenAspect
      val modeSnap = currentMode
      val zoomSnap = currentZoomRatio
      val prefix = if (is108Mp) "IMG_108MP" else "IMG"
      val baseNameSnap = mediaRepo.createTimestampName(prefix)
      val bokehCfg = if (modeSnap == CameraMode.PORTRAIT) {
        PortraitBokehConfig(
          fNumber = portraitFNumber,
          subjectCenterX = portraitSubjectCenter.first,
          subjectCenterY = portraitSubjectCenter.second,
          subjectRadiusX = portraitSubjectRadius.first,
          subjectRadiusY = portraitSubjectRadius.second,
        )
      } else {
        null
      }

      if (superResSnap && captureFormat == ImageFormat.YUV_420_888) {
        val img = runCatching { reader.acquireNextImage() ?: reader.acquireLatestImage() }.getOrNull()
          ?: return@setOnImageAvailableListener
        val nv21 = img.use { yuv -> mediaRepo.imageToNv21(yuv) }
        if (nv21 != null) {
          if (!burstInProgress) {
            burstFrames.clear()
            burstFrames.add(nv21)
            burstOrientationDeg = yuvOrientation
            burstBaseName = baseNameSnap
            burstInProgress = true
            flushSuperResBurstLocked()
          } else {
            burstFrames.add(nv21)
            if (burstFrames.size >= SUPER_RES_BURST_FRAMES) {
              flushSuperResBurstLocked()
            }
          }
        }
      } else if (captureFormat == ImageFormat.YUV_420_888) {
        val img = runCatching { reader.acquireLatestImage() }.getOrNull()
          ?: return@setOnImageAvailableListener
        ioExecutor.execute {
          runCatching {
            img.use { yuv ->
              val uri = mediaRepo.saveYuvAsJpeg(
                yuvImage = yuv,
                orientationDegrees = yuvOrientation,
                baseName = baseNameSnap,
                mode = modeSnap,
                zoomRatio = zoomSnap,
              )
              onStatusMessage(null)
              HalLogInspector.logCaptureOutcome(
                mode = modeSnap.name,
                cameraId = activeId,
                requestedDesc = "${captureSize.width}x${captureSize.height} YUV",
                savedDesc = "uri=$uri",
                success = uri != null,
              )
              if (uri != null) {
                onMediaSaved(uri, false)
              } else {
                onError("Impossible d'enregistrer l'image 108 MP")
              }
            }
          }.onFailure { err ->
            Log.w(TAG, "108MP YUV encode failed: ${err.message}")
            HalLogInspector.logError(TAG, "YUV save failed on id=$activeId", err)
            onStatusMessage(null)
            onError("Erreur encodage 108 MP")
          }
        }
      } else {
        val jpegBytes: ByteArray = runCatching {
          val img = reader.acquireLatestImage() ?: return@runCatching null
          img.use {
            val buf = it.planes[0].buffer
            ByteArray(buf.remaining()).also { arr -> buf.get(arr) }
          }
        }.getOrNull() ?: return@setOnImageAvailableListener

        ioExecutor.execute {
          runCatching {
            val uri = mediaRepo.saveJpeg(
              bytes = jpegBytes,
              baseName = baseNameSnap,
              targetAspectRatio = ratioSnap,
              fullScreenAspect = screenAspectSnap,
              portraitBokeh = bokehCfg,
              segmentationProcessor = portraitProcessor,
              enableLeicaVibrant = modeSnap != CameraMode.PRO,
              zoomRatio = zoomSnap,
            )
            onStatusMessage(null)
            HalLogInspector.logCaptureOutcome(
              mode = modeSnap.name,
              cameraId = activeId,
              requestedDesc = "${captureSize.width}x${captureSize.height} JPEG",
              savedDesc = "bytes=${jpegBytes.size} uri=$uri",
              success = uri != null,
            )
            if (uri != null) {
              onMediaSaved(uri, false)
            } else {
              onError("Impossible d'enregistrer la photo")
            }
          }.onFailure { err ->
            Log.w(TAG, "Background JPEG save failed: ${err.message}")
            HalLogInspector.logError(TAG, "JPEG save failed on id=$activeId", err)
            onStatusMessage(null)
            onError("Erreur d'enregistrement JPEG")
          }
        }
      }
    }, cameraHandler)
    stillReader = sReader

    val targets = mutableListOf(pSurface, sReader.surface)

    val useRaw = !is108Mp && shouldUseRawOnCurrentSession(chars)
    if (useRaw) {
      val rawSize = CameraCharacteristicsHelper.chooseRawSize(chars)
      if (rawSize != null) {
        val rReader = ImageReader.newInstance(rawSize.width, rawSize.height, ImageFormat.RAW_SENSOR, 1)
        rReader.setOnImageAvailableListener({ reader ->
          runCatching {
            val img = reader.acquireLatestImage() ?: return@runCatching
            runCatching { pendingRawImage?.close() }
            pendingRawImage = img
            tryFlushPendingRaw(chars)
          }
        }, cameraHandler)
        rawReader = rReader
        targets.add(rReader.surface)
      }
    }

    if (!useRaw && !is108Mp && currentMode == CameraMode.PORTRAIT) {
      val sensorOrient = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
      val isFront = chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT
      val aReader = ImageReader.newInstance(320, 240, ImageFormat.YUV_420_888, 2)
      aReader.setOnImageAvailableListener({ reader ->
        runCatching {
          val img = reader.acquireLatestImage() ?: return@runCatching
          img.use {
            val now = System.currentTimeMillis()
            if (now - lastPortraitFrameMs < 48L) return@use
            lastPortraitFrameMs = now
            portraitProcessor.processLiveImage(
              image = it,
              rotationDegrees = sensorOrient,
              isFrontCamera = isFront,
              tapFocus = lastTapFocus,
            ) { maskResult ->
              if (currentMode == CameraMode.PORTRAIT) {
                maskResult.subjectCenter?.let { c -> portraitSubjectCenter = c }
                maskResult.subjectRadius?.let { r -> portraitSubjectRadius = r }
                onPortraitMaskUpdated(maskResult)
              }
            }
          }
        }
      }, analysisHandler)
      portraitAnalysisReader = aReader
      targets.add(aReader.surface)
    }

    val opModeLabel = if (highResPlan.useQcfaSession) "OPMODE_QCFA(0x8009)" else "REGULAR"
    val fmtName = if (captureFormat == ImageFormat.YUV_420_888) "YUV_420_888" else "JPEG"
    val surfacesSummary = buildString {
      append("Preview=${previewSize.width}x${previewSize.height}, ")
      append("Still=${captureSize.width}x${captureSize.height}:$fmtName")
      if (rawReader != null) append(", RAW")
      if (portraitAnalysisReader != null) append(", PortraitSeg=320x240")
    }

    fun handleSessionFailure() {
      if (useRaw && !rawFallbackDisabled) {
        rawFallbackDisabled = true
        onStatusMessage("Mode PRO : repli JPEG sur cette session")
        createCaptureSessionLocked()
      } else if (is108Mp && highRes108Tier < 3) {
        highRes108Tier += 1
        onStatusMessage(
          when (highRes108Tier) {
            1 -> "108 MP YUV HAL…"
            2 -> "108 MP · Streaming Kotlin"
            else -> "Repli 12 MP standard"
          }
        )
        createCaptureSessionLocked()
      } else if (activeId != "0" && activeId != "1") {
        performAuxFallbackLocked(activeId, "createCaptureSession failed")
      } else {
        onLensSwitching(false)
        onError("Configuration de session impossible (capteur $activeId)")
      }
    }

    sessionCreateStartMs = System.currentTimeMillis()
    val callback = object : CameraCaptureSession.StateCallback() {
      override fun onConfigured(session: CameraCaptureSession) {
        val elapsed = (System.currentTimeMillis() - sessionCreateStartMs).coerceAtLeast(0L)
        HalLogInspector.logSessionConfigure(activeId, opModeLabel, surfacesSummary, success = true, elapsedMs = elapsed)
        if (sGen != sessionGeneration.get() || isClosing.get() || isAppPaused || device != cameraDevice) {
          runCatching { session.close() }
          return
        }
        mainRecoveryAttempts = 0
        captureSession = session
        scheduleFirstFrameWatchdogLocked(sGen, activeId)
        updateRepeatingPreviewLocked()
      }

      override fun onConfigureFailed(session: CameraCaptureSession) {
        val elapsed = (System.currentTimeMillis() - sessionCreateStartMs).coerceAtLeast(0L)
        HalLogInspector.logSessionConfigure(
          activeId,
          opModeLabel,
          surfacesSummary,
          success = false,
          elapsedMs = elapsed,
          detail = "onConfigureFailed tier108=$highRes108Tier raw=$useRaw",
        )
        if (sGen != sessionGeneration.get() || isClosing.get() || device != cameraDevice) return
        handleSessionFailure()
      }
    }

    runCatching {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val configs = targets.map { OutputConfiguration(it) }
        val sessionType = if (highResPlan.useQcfaSession) OPMODE_QCFA else SessionConfiguration.SESSION_REGULAR
        val sessionConfig = SessionConfiguration(
          sessionType,
          configs,
          sessionExecutor,
          callback,
        )
        if (highResPlan.useQcfaSession) {
          runCatching {
            val spBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
            XiaomiVendorTags.setByte(spBuilder, chars, XiaomiVendorTags.QUADCFA_ENABLED, 1)
            XiaomiVendorTags.setByte(spBuilder, chars, XiaomiVendorTags.REMOSAIC_ENABLED, 1)
            XiaomiVendorTags.setByte(spBuilder, chars, XiaomiVendorTags.MFNR_ENABLED, 0)
            XiaomiVendorTags.setByte(spBuilder, chars, XiaomiVendorTags.HDR_ENABLED, 0)
            sessionConfig.sessionParameters = spBuilder.build()
          }
        }
        device.createCaptureSession(sessionConfig)
      } else {
        @Suppress("DEPRECATION")
        device.createCaptureSession(targets, callback, cameraHandler)
      }
    }.onFailure { err ->
      Log.w(TAG, "createCaptureSession synchronous failure: ${err.message}")
      HalLogInspector.logError(TAG, "createCaptureSession($activeId) sync threw surfaces=[$surfacesSummary]", err)
      handleSessionFailure()
    }
  }

  private fun scheduleRepeatingPreviewLocked() {
    if (repeatingUpdateQueued.compareAndSet(false, true)) {
      cameraHandler.post {
        repeatingUpdateQueued.set(false)
        updateRepeatingPreviewLocked()
      }
    }
  }

  private val previewCaptureCallback = object : CameraCaptureSession.CaptureCallback() {
    override fun onCaptureCompleted(
      session: CameraCaptureSession,
      request: CaptureRequest,
      result: TotalCaptureResult,
    ) {
      if (currentMode != CameraMode.PORTRAIT) return
      val now = System.currentTimeMillis()
      if (now - lastFaceDispatchMs < 95L) return
      lastFaceDispatchMs = now

      val chars = currentCharacteristics ?: return
      val active = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return
      val faces = result.get(CaptureResult.STATISTICS_FACES)
      if (faces.isNullOrEmpty()) {
        onFaceSubjectUpdated(null, null)
        return
      }
      val primary = faces.maxByOrNull { it.bounds.width().toLong() * it.bounds.height().toLong() } ?: return
      val aw = active.width().toFloat().coerceAtLeast(1f)
      val ah = active.height().toFloat().coerceAtLeast(1f)
      val rawCx = (primary.bounds.centerX() - active.left) / aw
      val rawCy = (primary.bounds.centerY() - active.top) / ah
      val rawRx = (primary.bounds.width() / aw).coerceIn(0.12f, 0.45f)
      val rawRy = (primary.bounds.height() / ah).coerceIn(0.12f, 0.45f)
      val isFront = chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT
      val sensorOrient = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
      val (ux, uy, rx, ry) = when (sensorOrient) {
        90 -> {
          val x = if (isFront) rawCy else (1f - rawCy)
          val y = rawCx
          arrayOf(x, y, rawRy, rawRx)
        }
        270 -> {
          val x = if (isFront) (1f - rawCy) else rawCy
          val y = 1f - rawCx
          arrayOf(x, y, rawRy, rawRx)
        }
        180 -> arrayOf(1f - rawCx, 1f - rawCy, rawRx, rawRy)
        else -> arrayOf(rawCx, rawCy, rawRx, rawRy)
      }
      val center = ux.coerceIn(0.12f, 0.88f) to uy.coerceIn(0.12f, 0.88f)
      val radius = (rx * 1.15f).coerceIn(0.18f, 0.44f) to (ry * 1.25f).coerceIn(0.22f, 0.52f)
      onFaceSubjectUpdated(center, radius)
    }
  }

  private fun updateRepeatingPreviewLocked() {
    val device = cameraDevice ?: return
    val session = captureSession ?: return
    val chars = currentCharacteristics ?: return
    val pSurface = previewSurface?.takeIf { it.isValid } ?: return

    runCatching {
      val template = if (currentMode == CameraMode.VIDEO) {
        CameraDevice.TEMPLATE_RECORD
      } else {
        CameraDevice.TEMPLATE_PREVIEW
      }
      val builder = device.createCaptureRequest(template)
      builder.addTarget(pSurface)
      portraitAnalysisReader?.surface?.takeIf { it.isValid }?.let { builder.addTarget(it) }
      if (currentMode != CameraMode.VIDEO) {
        CameraCharacteristicsHelper.chooseSafePreviewFpsRange(chars)?.let { fps ->
          builder.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fps)
        }
      }
      applyCommonParams(builder, chars, isStillCapture = false)
      session.setRepeatingRequest(
        builder.build(),
        if (currentMode == CameraMode.PORTRAIT) previewCaptureCallback else null,
        cameraHandler,
      )
    }.onFailure { err ->
      Log.w(TAG, "Repeating request update failed: ${err.message}")
    }
  }

  private fun applyCommonParams(
    builder: CaptureRequest.Builder,
    chars: CameraCharacteristics,
    isStillCapture: Boolean,
  ) {
    val isAuxSensor = currentCameraId in setOf("2", "3", "4", "5")
    // Activate OIS whenever supported (crucial for crisp 5x OV08A10 & 1x S5KHMX stability)
    val oisModes = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
    if (oisModes?.contains(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON) == true) {
      builder.set(
        CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
        CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON,
      )
    }

    val effectiveZoom = when {
      currentMode == CameraMode.PRO || currentMode == CameraMode.MP_108 || is108Mp -> 1.0f
      currentMode == CameraMode.MACRO || currentLens == TucanaLens.MACRO -> 1.0f
      currentCameraId == "5" -> (currentZoomRatio / 5.0f).coerceAtLeast(1.0f)
      currentCameraId == "2" -> (currentZoomRatio / 2.0f).coerceAtLeast(1.0f)
      currentCameraId == "3" -> (currentZoomRatio / 0.6f).coerceAtLeast(1.0f)
      else -> currentZoomRatio.coerceAtLeast(1.0f)
    }

    val zoomRange = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
    } else {
      null
    }

    // Physical auxiliary sensors (2/3/4/5) on CamX Android 16 ROMs are far more reliable with SCALER_CROP_REGION
    // than CONTROL_ZOOM_RATIO (especially on OV08A10 ID 5 where CONTROL_ZOOM_RATIO can stall preview).
    if (!isAuxSensor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && zoomRange != null) {
      builder.set(
        CaptureRequest.CONTROL_ZOOM_RATIO,
        effectiveZoom.coerceIn(zoomRange.lower, zoomRange.upper),
      )
    } else if (effectiveZoom > 1.01f) {
      applyCropRegionZoom(builder, chars, effectiveZoom)
    }

    if (isStillCapture) {
      XiaomiVendorTags.setByte(
        builder,
        chars,
        XiaomiVendorTags.SUPER_RESOLUTION_ENABLED,
        if (currentZoomRatio >= 5.0f && currentMode != CameraMode.PRO && !is108Mp) 1 else 0,
      )
      XiaomiVendorTags.setByte(
        builder,
        chars,
        XiaomiVendorTags.MFNR_ENABLED,
        if (currentMode != CameraMode.PRO && !is108Mp) 1 else 0,
      )

      if (currentMode != CameraMode.PRO) {
        val edgeModes = chars.get(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES)
        if (edgeModes?.contains(CaptureRequest.EDGE_MODE_HIGH_QUALITY) == true) {
          builder.set(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_HIGH_QUALITY)
        }
        val nrModes = chars.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES)
        if (nrModes?.contains(CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY) == true) {
          builder.set(CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY)
        }
        val tonemapModes = chars.get(CameraCharacteristics.TONEMAP_AVAILABLE_TONE_MAP_MODES)
        if (tonemapModes?.contains(CaptureRequest.TONEMAP_MODE_HIGH_QUALITY) == true) {
          builder.set(CaptureRequest.TONEMAP_MODE, CaptureRequest.TONEMAP_MODE_HIGH_QUALITY)
        }
        val abModes = chars.get(CameraCharacteristics.COLOR_CORRECTION_AVAILABLE_ABERRATION_MODES)
        if (abModes?.contains(CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE_HIGH_QUALITY) == true) {
          builder.set(
            CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE,
            CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE_HIGH_QUALITY,
          )
        }
      }
    }

    if (currentMode == CameraMode.PORTRAIT) {
      val fdModes = chars.get(CameraCharacteristics.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES)
      val bestFd = when {
        fdModes?.contains(CaptureRequest.STATISTICS_FACE_DETECT_MODE_SIMPLE) == true ->
          CaptureRequest.STATISTICS_FACE_DETECT_MODE_SIMPLE
        fdModes?.contains(CaptureRequest.STATISTICS_FACE_DETECT_MODE_FULL) == true ->
          CaptureRequest.STATISTICS_FACE_DETECT_MODE_FULL
        else -> null
      }
      if (bestFd != null) {
        builder.set(CaptureRequest.STATISTICS_FACE_DETECT_MODE, bestFd)
      }
    }

    // Keep auxiliary sensor preview requests pure standard Camera2 without Xiaomi private preview vendor tags
    if (!isAuxSensor || isStillCapture) {
      XiaomiVendorTags.setByte(
        builder,
        chars,
        XiaomiVendorTags.SUPERNIGHT_ENABLED,
        if (currentMode == CameraMode.NIGHT) 1 else 0,
      )
      XiaomiVendorTags.setByte(
        builder,
        chars,
        XiaomiVendorTags.BOKEH_ENABLED,
        if (currentMode == CameraMode.PORTRAIT) 1 else 0,
      )
      XiaomiVendorTags.setByte(
        builder,
        chars,
        XiaomiVendorTags.SUPERPORTRAIT_ENABLED,
        if (currentMode == CameraMode.PORTRAIT) 1 else 0,
      )
      XiaomiVendorTags.setByte(
        builder,
        chars,
        XiaomiVendorTags.MACRO_MODE_ENABLED,
        if (currentMode == CameraMode.MACRO || currentLens == TucanaLens.MACRO) 1 else 0,
      )
      val disableHdrForStability = currentMode == CameraMode.MACRO ||
        currentLens == TucanaLens.MACRO ||
        is108Mp ||
        (!isStillCapture && isAuxSensor) ||
        ((currentCameraId == "5" || currentCameraId == "11") && isZoomWheelDragging)
      val effectiveHdr = if (disableHdrForStability) HdrMode.OFF else currentHdr
      when (effectiveHdr) {
        HdrMode.AUTO -> {
          XiaomiVendorTags.setByte(builder, chars, XiaomiVendorTags.HDR_ENABLED, 1)
          XiaomiVendorTags.setByte(builder, chars, XiaomiVendorTags.HDR_CHECKER_ENABLED, 1)
        }
        HdrMode.ON -> {
          XiaomiVendorTags.setByte(builder, chars, XiaomiVendorTags.HDR_ENABLED, 1)
          XiaomiVendorTags.setByte(builder, chars, XiaomiVendorTags.HDR_CHECKER_ENABLED, 0)
        }
        HdrMode.OFF -> {
          XiaomiVendorTags.setByte(builder, chars, XiaomiVendorTags.HDR_ENABLED, 0)
          XiaomiVendorTags.setByte(builder, chars, XiaomiVendorTags.HDR_CHECKER_ENABLED, 0)
        }
      }
    }

    builder.set(
      CaptureRequest.FLASH_MODE,
      if (currentFlash == FlashMode.TORCH) CaptureRequest.FLASH_MODE_TORCH else CaptureRequest.FLASH_MODE_OFF,
    )

    if (currentMode == CameraMode.PRO) {
      val iso = currentProParams.iso
      val exp = currentProParams.shutterSpeedNs
      if (iso != null || exp != null) {
        builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
        val isoRange = chars.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
        val clampedIso = (iso ?: 200).let { v ->
          if (isoRange != null) v.coerceIn(isoRange.lower, isoRange.upper) else v
        }
        val expRange = chars.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
        val clampedExp = (exp ?: 16_666_666L).let { v ->
          if (expRange != null) v.coerceIn(expRange.lower, expRange.upper) else v
        }
        builder.set(CaptureRequest.SENSOR_SENSITIVITY, clampedIso)
        builder.set(CaptureRequest.SENSOR_EXPOSURE_TIME, clampedExp)
      } else {
        builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
        applyAeCompensation(builder, chars)
      }

      val focus = currentProParams.focusDistance
      if (focus != null) {
        val minFocus = chars.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 10f
        builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
        builder.set(CaptureRequest.LENS_FOCUS_DISTANCE, focus.coerceIn(0f, minFocus))
      } else {
        builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
      }

      val wb = currentProParams.wbKelvin
      if (wb != null) {
        builder.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_OFF)
        builder.set(CaptureRequest.COLOR_CORRECTION_MODE, CaptureRequest.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX)
        builder.set(CaptureRequest.COLOR_CORRECTION_TRANSFORM, IDENTITY_COLOR_MATRIX)
        builder.set(CaptureRequest.COLOR_CORRECTION_GAINS, CameraCharacteristicsHelper.kelvinToRggb(wb))
      } else {
        builder.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
      }
    } else {
      builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
      applyAeCompensation(builder, chars)
      builder.set(
        CaptureRequest.CONTROL_AF_MODE,
        if (currentMode == CameraMode.VIDEO) {
          CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO
        } else {
          CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
        },
      )
      builder.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
    }
  }

  private fun applyAeCompensation(builder: CaptureRequest.Builder, chars: CameraCharacteristics) {
    val aeRange = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE) ?: return
    val clamped = exposureCompSteps.coerceIn(aeRange.lower, aeRange.upper)
    builder.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, clamped)
  }

  private fun applyCropRegionZoom(
    builder: CaptureRequest.Builder,
    chars: CameraCharacteristics,
    effectiveZoom: Float,
  ) {
    val active = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return
    val maxDig = chars.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 10f
    val safeZoom = effectiveZoom.coerceIn(1f, maxDig.coerceAtLeast(1f))
    builder.set(
      CaptureRequest.SCALER_CROP_REGION,
      CameraCharacteristicsHelper.computeCropRegion(active, safeZoom),
    )
  }

  private fun shouldUseRawOnCurrentSession(chars: CameraCharacteristics): Boolean {
    if (rawFallbackDisabled) return false
    if (currentMode != CameraMode.PRO || is108Mp) return false
    if (proOutputFormat == ProOutputFormat.JPEG) return false
    if (!currentLens.supportsRaw) return false
    val caps = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: return false
    return caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW)
  }

  private fun tryFlushPendingRaw(chars: CameraCharacteristics) {
    val img = pendingRawImage ?: return
    val result = pendingCaptureResult ?: return
    pendingRawImage = null
    pendingCaptureResult = null
    ioExecutor.execute {
      runCatching {
        img.use {
          val sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
          val dngUri = mediaRepo.saveDng(
            characteristics = chars,
            captureResult = result,
            rawImage = it,
            orientationDegrees = computeJpegRotation(sensorOrientation, chars),
            baseName = pendingRawName,
          )
          if (dngUri != null && proOutputFormat == ProOutputFormat.RAW_DNG) {
            onMediaSaved(dngUri, false)
          } else if (dngUri == null && proOutputFormat == ProOutputFormat.RAW_DNG) {
            onError("Impossible d'enregistrer le fichier DNG")
          }
        }
      }.onFailure {
        if (proOutputFormat == ProOutputFormat.RAW_DNG) {
          onError("Erreur d'enregistrement DNG")
        }
      }
    }
  }

  private fun computeJpegRotation(sensorOrientation: Int, chars: CameraCharacteristics): Int {
    val facing = chars.get(CameraCharacteristics.LENS_FACING) ?: CameraCharacteristics.LENS_FACING_BACK
    return if (facing == CameraCharacteristics.LENS_FACING_FRONT) {
      (sensorOrientation + deviceOrientationDeg) % 360
    } else {
      (sensorOrientation - deviceOrientationDeg + 360) % 360
    }
  }

  private fun cleanupRecorderOnFailure(recorder: MediaRecorder) {
    runCatching { recorder.reset() }
    runCatching { recorder.release() }
    if (mediaRecorder == recorder) mediaRecorder = null
    runCatching { pendingVideoPfd?.close() }
    pendingVideoPfd = null
  }

  private fun closeSessionOnlyLocked() {
    awaitingFirstFrame.set(false)
    cancelFirstFrameWatchdogLocked()
    // Replacing session on the same CameraDevice via createCaptureSession() automatically closes
    // the prior session without risking an async stopRepeating() race against the new session.
    captureSession = null
  }

  private fun closeSessionAndDeviceLocked(waitForOnClosed: Boolean) {
    runCatching {
      mediaRecorder?.let {
        runCatching { it.stop() }
        runCatching { it.reset() }
        runCatching { it.release() }
      }
    }
    mediaRecorder = null
    runCatching { pendingVideoPfd?.close() }
    pendingVideoPfd = null
    awaitingFirstFrame.set(false)
    cancelFirstFrameWatchdogLocked()
    val sess = captureSession
    captureSession = null
    previewSurfaceOwnerId = null
    val dev = cameraDevice
    cameraDevice = null
    if (dev != null) {
      if (waitForOnClosed) {
        closingCameraDevice = dev
      }
      closeExecutor.execute {
        val t0 = System.currentTimeMillis()
        if (sess != null) {
          runCatching { sess.stopRepeating() }
          runCatching { sess.close() }
        }
        runCatching { dev.close() }
        val elapsed = System.currentTimeMillis() - t0
        if (elapsed > 500L) {
          HalLogInspector.logEvent("CAM_CLOSE_ASYNC", "Async device close completed in ${elapsed}ms")
        }
      }
    } else if (sess != null) {
      closeExecutor.execute {
        runCatching { sess.stopRepeating() }
        runCatching { sess.close() }
      }
    }
    releaseReadersLocked()
  }

  private fun releaseReadersLocked() {
    cancelBurstTimerLocked()
    burstInProgress = false
    burstFrames.clear()
    runCatching { stillReader?.close() }
    stillReader = null
    runCatching { rawReader?.close() }
    rawReader = null
    runCatching { portraitAnalysisReader?.close() }
    portraitAnalysisReader = null
    runCatching { pendingRawImage?.close() }
    pendingRawImage = null
    pendingCaptureResult = null
  }
}
