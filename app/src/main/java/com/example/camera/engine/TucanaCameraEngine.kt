package com.example.camera.engine

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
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
import android.util.Log
import android.util.Rational
import android.util.Size
import android.view.Surface
import com.example.camera.data.MediaStoreRepository
import com.example.camera.model.AspectRatioOption
import com.example.camera.model.CameraMode
import com.example.camera.model.FlashMode
import com.example.camera.model.HdrMode
import com.example.camera.model.ProOutputFormat
import com.example.camera.model.ProParameters
import com.example.camera.model.SensorCapabilities
import com.example.camera.model.TucanaLens
import com.example.camera.model.TurboFrameMetrics
import com.example.camera.model.VideoQualityOption
import com.example.camera.turbo.TurboNativeBridge
import com.example.camera.vendor.XiaomiVendorTags
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class TucanaCameraEngine(
  private val context: Context,
  private val mediaRepo: MediaStoreRepository,
  private val onCapabilitiesUpdated: (SensorCapabilities) -> Unit,
  private val onMediaSaved: (Uri, Boolean) -> Unit,
  private val onStatusMessage: (String?) -> Unit,
  private val onTurboMetrics: (TurboFrameMetrics) -> Unit,
  private val onError: (String?) -> Unit,
) {
  companion object {
    private const val TAG = "TucanaCameraEngine"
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
  private val sessionExecutor = Executors.newSingleThreadExecutor()

  private var previewSurfaceTexture: SurfaceTexture? = null
  private var previewSurface: Surface? = null
  private var cameraDevice: CameraDevice? = null
  private var captureSession: CameraCaptureSession? = null
  private var currentCharacteristics: CameraCharacteristics? = null
  private var currentCameraId: String? = null

  private var jpegReader: ImageReader? = null
  private var rawReader: ImageReader? = null
  private var turboReader: ImageReader? = null
  private var mediaRecorder: MediaRecorder? = null
  private var pendingVideoUri: Uri? = null
  private var pendingVideoFile: File? = null

  private var currentMode: CameraMode = CameraMode.PHOTO
  private var currentLens: TucanaLens = TucanaLens.MAIN
  private var currentZoomRatio: Float = 1.0f
  private var isZoomWheelDragging: Boolean = false
  private var currentFlash: FlashMode = FlashMode.AUTO
  private var currentHdr: HdrMode = HdrMode.AUTO
  private var currentRatio: AspectRatioOption = AspectRatioOption.RATIO_4_3
  private var is108Mp: Boolean = false
  private var currentProParams: ProParameters = ProParameters()
  private var proOutputFormat: ProOutputFormat = ProOutputFormat.RAW_AND_JPEG
  private var videoQuality: VideoQualityOption = VideoQualityOption.UHD_4K_60
  private var turboEnabled: Boolean = true
  private var deviceOrientationDeg: Int = 0

  private var pendingCaptureResult: TotalCaptureResult? = null
  private var pendingRawImage: Image? = null
  private var pendingRawName: String = "RAW"
  private var lastTurboTsMs: Long = 0L
  private val isClosing = AtomicBoolean(false)

  fun attachPreviewSurface(surfaceTexture: SurfaceTexture) {
    cameraHandler.post {
      previewSurfaceTexture = surfaceTexture
      reopenCameraLocked()
    }
  }

  fun detachPreviewSurface() {
    cameraHandler.post {
      closeSessionAndDeviceLocked()
      previewSurface?.release()
      previewSurface = null
      previewSurfaceTexture = null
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
    enable108Mp: Boolean,
    proParams: ProParameters,
    proFormat: ProOutputFormat,
    videoOption: VideoQualityOption,
    enableTurbo: Boolean,
  ) {
    cameraHandler.post {
      val needsReopenOrSessionRebuild =
        currentMode != mode ||
          currentLens != lens ||
          currentRatio != aspectRatio ||
          is108Mp != enable108Mp ||
          proOutputFormat != proFormat ||
          videoQuality != videoOption ||
          turboEnabled != enableTurbo

      val resolvedId = CameraCharacteristicsHelper.resolveTargetCameraId(cameraManager, mode, lens)
      val cameraIdChanged = resolvedId != null && resolvedId != currentCameraId

      currentMode = mode
      currentLens = lens
      currentZoomRatio = zoomRatio
      isZoomWheelDragging = isZoomDragging
      currentFlash = flashMode
      currentHdr = hdrMode
      currentRatio = aspectRatio
      is108Mp = enable108Mp
      currentProParams = proParams
      proOutputFormat = proFormat
      videoQuality = videoOption
      turboEnabled = enableTurbo

      if (previewSurfaceTexture == null) return@post

      if (cameraIdChanged || cameraDevice == null) {
        reopenCameraLocked()
      } else if (needsReopenOrSessionRebuild) {
        createCaptureSessionLocked()
      } else {
        updateRepeatingPreviewLocked()
      }
    }
  }

  fun triggerTapToFocus(normX: Float, normY: Float) {
    cameraHandler.post {
      val device = cameraDevice ?: return@post
      val session = captureSession ?: return@post
      val chars = currentCharacteristics ?: return@post
      val activeArray = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return@post
      val surface = previewSurface ?: return@post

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
        applyCommonParams(triggerBuilder, chars)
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
      val device = cameraDevice ?: return@post
      val session = captureSession ?: return@post
      val chars = currentCharacteristics ?: return@post
      val jpegSurface = jpegReader?.surface ?: return@post

      onStatusMessage(
        when {
          is108Mp -> "Assemblage 108 MP…"
          currentMode == CameraMode.NIGHT -> "Traitement SuperNight…"
          else -> null
        }
      )

      val shouldSaveRaw = shouldUseRawOnCurrentSession(chars)
      val saveJpeg = !shouldSaveRaw || proOutputFormat != ProOutputFormat.RAW_DNG
      val rawSurface = if (shouldSaveRaw) rawReader?.surface else null
      pendingCaptureResult = null
      pendingRawImage?.close()
      pendingRawImage = null
      pendingRawName = mediaRepo.createTimestampName("RAW")

      runCatching {
        val builder = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
        if (saveJpeg) builder.addTarget(jpegSurface)
        previewSurface?.let { builder.addTarget(it) }
        if (rawSurface != null) builder.addTarget(rawSurface)

        applyCommonParams(builder, chars)
        val sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        val jpegRotation = computeJpegRotation(sensorOrientation, chars)
        builder.set(CaptureRequest.JPEG_ORIENTATION, jpegRotation)
        builder.set(CaptureRequest.JPEG_QUALITY, 98.toByte())

        if (is108Mp) {
          XiaomiVendorTags.setByte(builder, chars, XiaomiVendorTags.QUADCFA_ENABLED, 1)
          XiaomiVendorTags.setByte(builder, chars, XiaomiVendorTags.REMOSAIC_ENABLED, 1)
          XiaomiVendorTags.setByte(builder, chars, XiaomiVendorTags.MFNR_ENABLED, 0)
        } else {
          val mfnr: Byte = if (currentMode != CameraMode.PRO) 1 else 0
          XiaomiVendorTags.setByte(builder, chars, XiaomiVendorTags.MFNR_ENABLED, mfnr)
        }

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
          },
          cameraHandler,
        )
      }.onFailure { err ->
        Log.e(TAG, "Capture failed", err)
        onStatusMessage(null)
        onError("Échec de capture : ${err.localizedMessage ?: "erreur HAL"}")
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
      val surface = previewSurface ?: run {
        onStarted(false)
        return@post
      }

      val (videoSize, fpsRange) = CameraCharacteristicsHelper.chooseVideoConfig(chars, videoQuality)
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
        if (pfd != null) {
          recorder.setOutputFile(pfd.fileDescriptor)
        } else if (targetFile != null) {
          recorder.setOutputFile(targetFile.absolutePath)
        }

        recorder.setVideoEncodingBitRate(if (videoSize.width >= 3840) 48_000_000 else 20_000_000)
        recorder.setVideoFrameRate(fpsRange.upper.coerceAtLeast(30))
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
        captureSession?.close()
        captureSession = null

        val callback = object : CameraCaptureSession.StateCallback() {
          override fun onConfigured(session: CameraCaptureSession) {
            captureSession = session
            runCatching {
              val req = device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD)
              req.addTarget(surface)
              req.addTarget(recordSurface)
              req.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fpsRange)
              applyCommonParams(req, chars)
              session.setRepeatingRequest(req.build(), null, cameraHandler)
              recorder.start()
              onStarted(true)
            }.onFailure {
              mediaRepo.discardVideo(pendingVideoUri, pendingVideoFile)
              onStarted(false)
            }
          }

          override fun onConfigureFailed(session: CameraCaptureSession) {
            mediaRepo.discardVideo(pendingVideoUri, pendingVideoFile)
            onStarted(false)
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
        runCatching { recorder.release() }
        mediaRecorder = null
        mediaRepo.discardVideo(targetUri, targetFile)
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
    cameraHandler.post {
      closeSessionAndDeviceLocked()
      previewSurface?.release()
      previewSurface = null
      cameraThread.quitSafely()
      sessionExecutor.shutdown()
    }
  }

  @SuppressLint("MissingPermission")
  private fun reopenCameraLocked(overrideCameraId: String? = null) {
    if (isClosing.get()) return
    val targetId = overrideCameraId
      ?: CameraCharacteristicsHelper.resolveTargetCameraId(cameraManager, currentMode, currentLens)
      ?: run {
        onError("Aucune caméra détectée sur cet appareil.")
        return
      }

    closeSessionAndDeviceLocked()
    currentCameraId = targetId

    val chars = runCatching { cameraManager.getCameraCharacteristics(targetId) }.getOrNull()
    if (chars == null) {
      if (targetId != "0" && overrideCameraId == null) {
        reopenCameraLocked("0")
      } else {
        onError("Impossible de lire les caractéristiques du capteur $targetId")
      }
      return
    }
    currentCharacteristics = chars
    val caps = CameraCharacteristicsHelper.readCapabilities(cameraManager, targetId, chars, currentLens)
    onCapabilitiesUpdated(caps)

    runCatching {
      cameraManager.openCamera(
        targetId,
        object : CameraDevice.StateCallback() {
          override fun onOpened(camera: CameraDevice) {
            cameraDevice = camera
            onError(null)
            createCaptureSessionLocked()
          }

          override fun onDisconnected(camera: CameraDevice) {
            camera.close()
            if (cameraDevice == camera) cameraDevice = null
          }

          override fun onError(camera: CameraDevice, error: Int) {
            camera.close()
            if (cameraDevice == camera) cameraDevice = null
            if (targetId != "0" && targetId != "1" && overrideCameraId == null) {
              onStatusMessage("Repli capteur principal (ID 0)")
              reopenCameraLocked("0")
            } else {
              onError("Erreur Camera2 ($error) sur le capteur $targetId")
            }
          }
        },
        cameraHandler,
      )
    }.onFailure { err ->
      if (targetId != "0" && targetId != "1" && overrideCameraId == null) {
        onStatusMessage("Repli capteur principal (ID 0)")
        reopenCameraLocked("0")
      } else {
        onError("Impossible d'ouvrir la caméra $targetId : ${err.localizedMessage ?: "Permission refusée"}")
      }
    }
  }

  private fun createCaptureSessionLocked() {
    val device = cameraDevice ?: return
    val chars = currentCharacteristics ?: return
    val st = previewSurfaceTexture ?: return

    runCatching { captureSession?.close() }
    captureSession = null
    releaseReadersLocked()

    val previewSize = CameraCharacteristicsHelper.choosePreviewSize(chars, currentRatio)
    st.setDefaultBufferSize(previewSize.width, previewSize.height)
    previewSurface?.release()
    val pSurface = Surface(st)
    previewSurface = pSurface

    val jpegSize = CameraCharacteristicsHelper.chooseJpegSize(chars, currentRatio, is108Mp)
    val jReader = ImageReader.newInstance(jpegSize.width, jpegSize.height, ImageFormat.JPEG, 2)
    jReader.setOnImageAvailableListener({ reader ->
      val img = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
      img.use {
        val buf = it.planes[0].buffer
        val bytes = ByteArray(buf.remaining())
        buf.get(bytes)
        val uri = mediaRepo.saveJpeg(bytes, mediaRepo.createTimestampName(if (is108Mp) "IMG_108MP" else "IMG"))
        onStatusMessage(null)
        if (uri != null) {
          onMediaSaved(uri, false)
        }
      }
    }, cameraHandler)
    jpegReader = jReader

    val targets = mutableListOf(pSurface, jReader.surface)

    if (shouldUseRawOnCurrentSession(chars)) {
      val rawSize = CameraCharacteristicsHelper.chooseRawSize(chars)
      if (rawSize != null) {
        val rReader = ImageReader.newInstance(rawSize.width, rawSize.height, ImageFormat.RAW_SENSOR, 2)
        rReader.setOnImageAvailableListener({ reader ->
          val img = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
          pendingRawImage?.close()
          pendingRawImage = img
          tryFlushPendingRaw(chars)
        }, cameraHandler)
        rawReader = rReader
        targets.add(rReader.surface)
      }
    }

    if (turboEnabled && TurboNativeBridge.isNativeAvailable) {
      val tReader = ImageReader.newInstance(640, 480, ImageFormat.YUV_420_888, 2)
      tReader.setOnImageAvailableListener({ reader ->
        val img = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
        img.use {
          val now = System.currentTimeMillis()
          if (now - lastTurboTsMs >= 50L) {
            lastTurboTsMs = now
            val yPlane = it.planes[0]
            val metrics = TurboNativeBridge.analyzeLumaFrame(
              yPlane = yPlane.buffer,
              width = it.width,
              height = it.height,
              rowStride = yPlane.rowStride,
            )
            onTurboMetrics(metrics)
          }
        }
      }, cameraHandler)
      turboReader = tReader
      targets.add(tReader.surface)
    }

    val callback = object : CameraCaptureSession.StateCallback() {
      override fun onConfigured(session: CameraCaptureSession) {
        captureSession = session
        updateRepeatingPreviewLocked()
      }

      override fun onConfigureFailed(session: CameraCaptureSession) {
        val active = currentCameraId
        if (active != null && active != "0" && active != "1") {
          onStatusMessage("Repli capteur principal (ID 0)")
          reopenCameraLocked("0")
        } else {
          onError("Configuration de session impossible (capteur $active)")
        }
      }
    }

    runCatching {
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
    }.onFailure { err ->
      Log.e(TAG, "createCaptureSession failed", err)
      onError("Échec session caméra : ${err.localizedMessage}")
    }
  }

  private fun updateRepeatingPreviewLocked() {
    val device = cameraDevice ?: return
    val session = captureSession ?: return
    val chars = currentCharacteristics ?: return
    val pSurface = previewSurface ?: return

    runCatching {
      val template = if (currentMode == CameraMode.VIDEO) {
        CameraDevice.TEMPLATE_RECORD
      } else {
        CameraDevice.TEMPLATE_PREVIEW
      }
      val builder = device.createCaptureRequest(template)
      builder.addTarget(pSurface)
      turboReader?.surface?.let { builder.addTarget(it) }
      applyCommonParams(builder, chars)
      session.setRepeatingRequest(builder.build(), null, cameraHandler)
    }.onFailure { err ->
      Log.w(TAG, "Repeating request update failed: ${err.message}")
    }
  }

  private fun applyCommonParams(builder: CaptureRequest.Builder, chars: CameraCharacteristics) {
    // Smooth transitions & SAT on logical camera 10
    if (currentCameraId == "10") {
      XiaomiVendorTags.setByte(builder, chars, XiaomiVendorTags.SMOOTH_TRANSITION_ENABLED, 1)
      XiaomiVendorTags.setByte(
        builder,
        chars,
        XiaomiVendorTags.SAT_IS_ZOOMING,
        if (isZoomWheelDragging) 1 else 0,
      )
    }

    // Zoom control (only when on logical 10 or zoomable sensor)
    val effectiveZoom = if (currentMode == CameraMode.PRO) 1.0f else currentZoomRatio
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      val range = chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
      if (range != null) {
        builder.set(CaptureRequest.CONTROL_ZOOM_RATIO, effectiveZoom.coerceIn(range.lower, range.upper))
      }
    } else if (effectiveZoom > 1.01f) {
      chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)?.let { active ->
        builder.set(
          CaptureRequest.SCALER_CROP_REGION,
          CameraCharacteristicsHelper.computeCropRegion(active, effectiveZoom),
        )
      }
    }

    // Quality & Mode Vendor Tags
    XiaomiVendorTags.setByte(
      builder,
      chars,
      XiaomiVendorTags.MFNR_ENABLED,
      if (currentMode != CameraMode.PRO && !is108Mp) 1 else 0,
    )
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
      XiaomiVendorTags.MACRO_MODE_ENABLED,
      if (currentLens == TucanaLens.MACRO) 1 else 0,
    )
    when (currentHdr) {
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
    if (turboEnabled && TurboNativeBridge.isNativeAvailable) {
      XiaomiVendorTags.setByte(builder, chars, XiaomiVendorTags.QTI_HISTOGRAM_ENABLE, 1)
    }

    // Flash preview torch
    builder.set(
      CaptureRequest.FLASH_MODE,
      if (currentFlash == FlashMode.TORCH) CaptureRequest.FLASH_MODE_TORCH else CaptureRequest.FLASH_MODE_OFF,
    )

    // PRO Manual Overrides vs Auto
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

  private fun shouldUseRawOnCurrentSession(chars: CameraCharacteristics): Boolean {
    if (currentMode != CameraMode.PRO || is108Mp) return false
    if (proOutputFormat == ProOutputFormat.JPEG) return false
    if (!currentLens.supportsRaw) return false // Strictly block IDs "2" and "5"
    val caps = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: return false
    return caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW)
  }

  private fun tryFlushPendingRaw(chars: CameraCharacteristics) {
    val img = pendingRawImage ?: return
    val result = pendingCaptureResult ?: return
    pendingRawImage = null
    pendingCaptureResult = null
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

  private fun closeSessionAndDeviceLocked() {
    runCatching {
      mediaRecorder?.let {
        runCatching { it.stop() }
        runCatching { it.release() }
      }
    }
    mediaRecorder = null
    runCatching { captureSession?.close() }
    captureSession = null
    runCatching { cameraDevice?.close() }
    cameraDevice = null
    releaseReadersLocked()
  }

  private fun releaseReadersLocked() {
    runCatching { jpegReader?.close() }
    jpegReader = null
    runCatching { rawReader?.close() }
    rawReader = null
    runCatching { turboReader?.close() }
    turboReader = null
    pendingRawImage?.close()
    pendingRawImage = null
    pendingCaptureResult = null
  }
}
