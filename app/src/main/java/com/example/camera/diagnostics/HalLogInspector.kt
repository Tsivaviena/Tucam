package com.example.camera.diagnostics

import android.annotation.SuppressLint
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Log
import android.util.Size
import com.example.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

data class HalLogStatus(
  val activeDirectory: String = "/sdcard/CAMERA/LOG",
  val activeFileName: String = "tucam_diagnostics.log",
  val hasAllFilesAccess: Boolean = false,
  val hasTreeAccess: Boolean = false,
  val isMirrorFallback: Boolean = false,
  val discoveredIdsSummary: String = "En attente…",
  val lastAuditTime: String? = null,
  val previewSnippet: String = "",
)

data class LiveCameraSnapshot(
  val activeCameraId: String? = null,
  val mode: String = "PHOTO",
  val lens: String = "MAIN",
  val zoomRatio: Float = 1.0f,
  val is108Mp: Boolean = false,
  val isPrivApp: Boolean = false,
  val sessionState: String = "IDLE",
)

object HalLogInspector {
  private const val TAG = "HalLogInspector"
  private const val RELATIVE_SUBDIR = "CAMERA/LOG"
  const val UNIFIED_LOG_FILE_NAME = "tucam_diagnostics.log"
  private const val MAX_RING_LINES = 220
  private const val MAX_DISK_TAIL_CHARS = 320_000
  private const val MAX_BUFFER_CHARS = 650_000
  private const val PREFS_NAME = "tucam_log_prefs"
  private const val KEY_LOG_TREE_URI = "log_tree_uri"
  private const val KEY_STARTUP_STORAGE_DISMISSED = "startup_storage_prompt_dismissed"

  private val ioExecutor = Executors.newSingleThreadExecutor { r ->
    Thread(r, "TucamHalLogWriter").apply { isDaemon = true }
  }

  private val initialized = AtomicBoolean(false)
  private val crashHandlerInstalled = AtomicBoolean(false)
  private val priorHistoryMerged = AtomicBoolean(false)
  private val lineTimeFmt = ThreadLocal.withInitial { SimpleDateFormat("HH:mm:ss.SSS", Locale.US) }
  private val fullTimeFmt = ThreadLocal.withInitial { SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US) }

  private fun formatLineTime(date: Date = Date()): String =
    lineTimeFmt.get()?.format(date) ?: ""

  private fun formatFullTime(date: Date = Date()): String =
    fullTimeFmt.get()?.format(date) ?: ""

  @Volatile
  private var appContext: Context? = null

  @Volatile
  private var directLogFile: File? = null

  @Volatile
  private var treeRootUri: Uri? = null

  @Volatile
  private var treeSessionDocUri: Uri? = null

  @Volatile
  private var mirrorMediaStoreUri: Uri? = null

  @Volatile
  private var mirrorDirectoryLabel: String = "Download/CAMERA/LOG"

  @Volatile
  private var previousCrashHandler: Thread.UncaughtExceptionHandler? = null

  @Volatile
  var liveSnapshot: LiveCameraSnapshot = LiveCameraSnapshot()
    private set

  private val sensorRuntimeNotes = ConcurrentHashMap<String, String>()
  private val ringBuffer = ArrayDeque<String>(MAX_RING_LINES)
  private val fullBuffer = StringBuilder(48 * 1024)

  private val _status = MutableStateFlow(HalLogStatus())
  val status: StateFlow<HalLogStatus> = _status.asStateFlow()

  fun init(context: Context) {
    val app = context.applicationContext ?: context
    appContext = app
    treeRootUri = loadSavedTreeUri(app)
    if (!initialized.compareAndSet(false, true)) {
      refreshStorageTarget()
      return
    }

    val header = buildString {
      appendLine("")
      appendLine("════════════════════════════════════════════════════════════════════════")
      appendLine("SESSION START : ${formatFullTime()} | Tucam v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
      appendLine("Runtime Mode  : Pure Kotlin (0 .so native libs) | pkg=${app.packageName}")
      appendLine("════════════════════════════════════════════════════════════════════════")
    }
    synchronized(fullBuffer) {
      fullBuffer.append(header)
    }

    submitIo {
      resolveTargetFileLocked(app, replayHistory = true)
      appendLineLocked(
        "INIT",
        "Unified log ready -> $UNIFIED_LOG_FILE_NAME | allFiles=${checkAllFilesAccess()} tree=${treeRootUri != null}",
      )
    }
  }

  fun getFullLogText(): String = synchronized(fullBuffer) {
    fullBuffer.toString()
  }

  fun getSuggestedExportFileName(): String = "tucam_diagnostics.txt"

  fun buildInitialCameraLogDocumentUri(): Uri =
    DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:CAMERA/LOG")

  fun hasDirectOrTreeAccess(context: Context): Boolean {
    if (checkAllFilesAccess()) return true
    if (loadSavedTreeUri(context) != null) return true
    val publicDir = getPublicCameraLogDir()
    return publicDir != null && ensureWritableDir(publicDir)
  }

  fun isStartupStoragePromptNeeded(context: Context): Boolean {
    val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    val dismissed = prefs.getBoolean(KEY_STARTUP_STORAGE_DISMISSED, false)
    return !dismissed && !hasDirectOrTreeAccess(context)
  }

  fun dismissStartupStoragePrompt(context: Context) {
    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
      .edit()
      .putBoolean(KEY_STARTUP_STORAGE_DISMISSED, true)
      .apply()
  }

  fun saveLogTreeUri(context: Context, treeUri: Uri): Boolean {
    val app = context.applicationContext ?: context
    appContext = app
    runCatching {
      app.contentResolver.takePersistableUriPermission(
        treeUri,
        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
      )
    }
    app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
      .edit()
      .putString(KEY_LOG_TREE_URI, treeUri.toString())
      .putBoolean(KEY_STARTUP_STORAGE_DISMISSED, false)
      .apply()
    treeRootUri = treeUri
    treeSessionDocUri = null
    submitIo {
      resolveTargetFileLocked(app, replayHistory = true)
      appendLineLocked("STORAGE_TREE", "Persisted internal storage folder URI: $treeUri")
    }
    return true
  }

  fun hasPersistedTreeUri(context: Context): Boolean = loadSavedTreeUri(context) != null

  private fun loadSavedTreeUri(context: Context): Uri? {
    val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
      .getString(KEY_LOG_TREE_URI, null)
      ?: return null
    return runCatching { Uri.parse(raw) }.getOrNull()
  }

  fun exportLogToUri(context: Context, uri: Uri): Boolean {
    val content = getFullLogText().ifBlank {
      synchronized(ringBuffer) { ringBuffer.joinToString("\n") }
    }
    return runCatching {
      val resolver = context.contentResolver
      val out = runCatching { resolver.openOutputStream(uri, "wt") }.getOrNull()
        ?: runCatching { resolver.openOutputStream(uri, "w") }.getOrNull()
        ?: resolver.openOutputStream(uri)
        ?: return false
      out.use { it.write(content.toByteArray(Charsets.UTF_8)) }
      logEvent("EXPORT", "Unified diagnostics exported to uri=$uri (${content.length} chars)")
      true
    }.onFailure { err ->
      logError("EXPORT", "Failed to export log to $uri", err)
    }.getOrDefault(false)
  }

  fun refreshStorageTarget() {
    val app = appContext ?: return
    submitIo {
      val hadAllFiles = _status.value.hasAllFilesAccess
      val nowAllFiles = checkAllFilesAccess()
      resolveTargetFileLocked(app, replayHistory = !hadAllFiles && nowAllFiles)
    }
  }

  fun checkAllFilesAccess(): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      runCatching { Environment.isExternalStorageManager() }.getOrDefault(false)
    } else {
      true
    }
  }

  fun installCrashHandler() {
    if (!crashHandlerInstalled.compareAndSet(false, true)) return
    previousCrashHandler = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
      runCatching {
        writeCrashReportSync(thread, throwable)
      }
      previousCrashHandler?.uncaughtException(thread, throwable)
    }
  }

  fun updateSnapshot(transform: (LiveCameraSnapshot) -> LiveCameraSnapshot) {
    liveSnapshot = transform(liveSnapshot)
  }

  fun recordSensorStatus(cameraId: String, statusNote: String) {
    sensorRuntimeNotes[cameraId] = "${formatLineTime()} $statusNote"
  }

  fun logEvent(tag: String, message: String) {
    enqueueLine(tag, message)
  }

  fun logError(tag: String, message: String, throwable: Throwable? = null) {
    val detail = if (throwable != null) {
      "$message | ${throwable::class.java.simpleName}: ${throwable.message}\n${Log.getStackTraceString(throwable)}"
    } else {
      message
    }
    enqueueLine("ERR/$tag", detail)
  }

  fun logLensOrModeSwitch(
    mode: String,
    lens: String,
    zoomRatio: Float,
    resolvedCameraId: String?,
    reason: String,
  ) {
    enqueueLine(
      "SWITCH",
      "mode=$mode lens=$lens zoom=${String.format(Locale.US, "%.2fx", zoomRatio)} -> targetId=${resolvedCameraId ?: "null"} ($reason)",
    )
  }

  fun logCameraOpenAttempt(cameraId: String, isPrivApp: Boolean, generation: Long) {
    updateSnapshot { it.copy(activeCameraId = cameraId, isPrivApp = isPrivApp, sessionState = "OPENING_$cameraId") }
    recordSensorStatus(cameraId, "OPENING")
    enqueueLine("CAM_OPEN", "openCamera(id=$cameraId) gen=$generation isPrivApp=$isPrivApp")
  }

  fun logCameraState(cameraId: String, state: String, detail: String = "") {
    updateSnapshot { it.copy(activeCameraId = cameraId, sessionState = state) }
    recordSensorStatus(cameraId, state)
    val suffix = if (detail.isNotBlank()) " | $detail" else ""
    enqueueLine("CAM_STATE", "id=$cameraId state=$state$suffix")
  }

  fun logSessionConfigure(
    cameraId: String,
    opModeLabel: String,
    surfacesDesc: String,
    success: Boolean,
    elapsedMs: Long,
    detail: String = "",
  ) {
    val statusText = if (success) "OK" else "FAILED"
    recordSensorStatus(cameraId, "SESSION_$statusText ($opModeLabel, ${elapsedMs}ms)")
    val suffix = if (detail.isNotBlank()) " | $detail" else ""
    enqueueLine(
      "SESSION",
      "id=$cameraId opMode=$opModeLabel result=$statusText (${elapsedMs}ms) surfaces=[$surfacesDesc]$suffix",
    )
  }

  fun logFirstFrame(cameraId: String, elapsedMs: Long, timedOut: Boolean) {
    recordSensorStatus(
      cameraId,
      if (timedOut) "TIMEOUT_${elapsedMs}ms" else "STREAM_OK_${elapsedMs}ms",
    )
    enqueueLine(
      "FIRST_FRAME",
      if (timedOut) {
        "id=$cameraId TIMEOUT after ${elapsedMs}ms without frame"
      } else {
        "id=$cameraId rendered first frame in ${elapsedMs}ms"
      },
    )
  }

  fun logCaptureOutcome(
    mode: String,
    cameraId: String,
    requestedDesc: String,
    savedDesc: String,
    success: Boolean,
    detail: String = "",
  ) {
    val statusText = if (success) "SAVED" else "FAILED"
    val suffix = if (detail.isNotBlank()) " | $detail" else ""
    enqueueLine(
      "CAPTURE",
      "$statusText mode=$mode id=$cameraId req=[$requestedDesc] out=[$savedDesc]$suffix",
    )
  }

  fun dumpFullHalAndLenses(
    cameraManager: CameraManager,
    isPrivApp: Boolean,
    triggerReason: String = "STARTUP",
  ) {
    submitIo {
      val app = appContext
      if (app != null) {
        resolveTargetFileLocked(app, replayHistory = false)
      }
      val report = buildHalReport(cameraManager, app, isPrivApp, triggerReason)
      appendRawBlockLocked(report.text)
      _status.update {
        it.copy(
          discoveredIdsSummary = report.summary,
          lastAuditTime = formatLineTime(),
        )
      }
    }
  }

  internal fun buildCrashReport(thread: Thread, throwable: Throwable): String {
    val snap = liveSnapshot
    val recentLines = synchronized(ringBuffer) { ringBuffer.toList().takeLast(60) }
    return buildString {
      appendLine("")
      appendLine("========================================================================")
      appendLine("TUCAM FATAL CRASH REPORT")
      appendLine("Timestamp     : ${formatFullTime()}")
      appendLine("App Version   : ${BuildConfig.VERSION_NAME} (code=${BuildConfig.VERSION_CODE})")
      appendLine("Device        : ${Build.MANUFACTURER} ${Build.MODEL} (device=${Build.DEVICE}, hw=${Build.HARDWARE})")
      appendLine("Android       : ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}) · ${Build.DISPLAY}")
      @Suppress("DEPRECATION")
      val tid = if (Build.VERSION.SDK_INT >= 36) thread.threadId() else thread.id
      appendLine("Thread        : ${thread.name} (id=$tid)")
      appendLine("Camera State  : id=${snap.activeCameraId ?: "none"} mode=${snap.mode} lens=${snap.lens} zoom=${snap.zoomRatio} 108MP=${snap.is108Mp} privApp=${snap.isPrivApp} session=${snap.sessionState}")
      if (sensorRuntimeNotes.isNotEmpty()) {
        appendLine("Sensor Health : ${sensorRuntimeNotes.entries.sortedBy { it.key.toIntOrNull() ?: 99 }.joinToString(" | ") { "${it.key}:${it.value}" }}")
      }
      appendLine("------------------------------------------------------------------------")
      appendLine("STACK TRACE:")
      appendLine(Log.getStackTraceString(throwable))
      appendLine("------------------------------------------------------------------------")
      appendLine("RECENT LIVE EVENTS (${recentLines.size}):")
      recentLines.forEach { appendLine(it) }
      appendLine("========================================================================")
    }
  }

  private data class HalReportOutput(
    val text: String,
    val summary: String,
  )

  private fun buildHalReport(
    cameraManager: CameraManager,
    context: Context?,
    isPrivApp: Boolean,
    triggerReason: String,
  ): HalReportOutput {
    val listedIds = runCatching { cameraManager.cameraIdList.toList() }.getOrElse { emptyList() }
    val candidatePool = (listedIds + (0..15).map { it.toString() }).distinct()
    val reachableIds = mutableListOf<String>()
    val unreachableNotes = mutableListOf<String>()
    val topologyLines = mutableListOf<String>()
    val discoveredDetails = StringBuilder()

    for (id in candidatePool) {
      try {
        val chars = cameraManager.getCameraCharacteristics(id)
        reachableIds += id
        topologyLines += formatTopologyLine(id, id in listedIds, chars)
        discoveredDetails.append(formatCameraCharacteristics(id, id in listedIds, chars))
      } catch (cae: CameraAccessException) {
        unreachableNotes += "ID $id -> CameraAccessException(reason=${cae.reason}: ${cae.message})"
      } catch (iae: IllegalArgumentException) {
        unreachableNotes += "ID $id -> IllegalArgumentException(${iae.message})"
      } catch (t: Throwable) {
        unreachableNotes += "ID $id -> ${t::class.java.simpleName}(${t.message})"
      }
    }

    val storageState = _status.value
    val nativeLibsCount = runCatching {
      val dir = context?.applicationInfo?.nativeLibraryDir?.let { File(it) }
      dir?.listFiles()?.count { it.name.endsWith(".so") } ?: 0
    }.getOrDefault(0)

    val reportText = buildString {
      appendLine("")
      appendLine("==================== TUCAM HAL & 6-LENS AUDIT ($triggerReason) ====================")
      appendLine("Timestamp         : ${formatFullTime()}")
      appendLine("Package / PrivApp : ${context?.packageName ?: "com.android.camera"} | isPrivApp=$isPrivApp | Native(.so)=$nativeLibsCount")
      appendLine("Storage Target    : ${storageState.activeDirectory}/$UNIFIED_LOG_FILE_NAME (allFiles=${checkAllFilesAccess()}, safTree=${storageState.hasTreeAccess}, mirror=${storageState.isMirrorFallback})")
      appendLine("Device / ROM      : ${Build.MANUFACTURER} ${Build.BRAND} ${Build.MODEL} (device=${Build.DEVICE}, board=${Build.BOARD})")
      appendLine("Android Build     : Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) | ${Build.DISPLAY}")
      appendLine("Fingerprint       : ${Build.FINGERPRINT}")
      appendLine("")
      appendLine("--- TUCANA 6 PHYSICAL + LOGICAL SENSOR MAP ---")
      topologyLines.forEach { appendLine("  $it") }
      if (sensorRuntimeNotes.isNotEmpty()) {
        appendLine("  Runtime Notes     : ${sensorRuntimeNotes.entries.sortedBy { it.key.toIntOrNull() ?: 99 }.joinToString(" | ") { "id${it.key}=${it.value}" }}")
      }
      appendLine("")
      appendLine("--- SYSTEM PROPERTIES (CAMERA / HAL) ---")
      val propKeys = listOf(
        "vendor.camera.aux.packagelist",
        "persist.vendor.camera.aux.packagelist",
        "vendor.camera.aux.packageblacklist",
        "persist.vendor.camera.privapp.list",
        "persist.vendor.camera.expose.aux",
        "persist.camera.expose.aux",
        "ro.product.device",
        "ro.board.platform",
        "ro.boot.hardware",
        "ro.build.version.security_patch",
      )
      for (key in propKeys) {
        appendLine("  $key = ${readSystemProperty(key).ifBlank { "<empty>" }}")
      }
      appendLine("")
      appendLine("--- CAMERA ID DISCOVERY ---")
      appendLine("  cameraIdList (official) : ${listedIds.joinToString(", ").ifEmpty { "<empty>" }}")
      appendLine("  Reachable IDs (${reachableIds.size})   : ${reachableIds.joinToString(", ").ifEmpty { "<none>" }}")
      if (unreachableNotes.isNotEmpty()) {
        appendLine("  Unreachable / Rejected probes:")
        unreachableNotes.forEach { appendLine("    - $it") }
      }
      appendLine("")
      append(discoveredDetails)
      appendLine("==================== END HAL & 6-LENS AUDIT ====================")
    }

    val physicalDetected = listOf("0", "1", "2", "3", "4", "5").count { it in reachableIds }
    val summary = "${physicalDetected}/6 capteurs physiques (${reachableIds.size} IDs HAL)"
    return HalReportOutput(reportText, summary)
  }

  private fun formatTopologyLine(
    id: String,
    inOfficialList: Boolean,
    chars: CameraCharacteristics,
  ): String {
    val facing = when (chars.get(CameraCharacteristics.LENS_FACING)) {
      CameraCharacteristics.LENS_FACING_BACK -> "BACK"
      CameraCharacteristics.LENS_FACING_FRONT -> "FRONT"
      else -> "OTHER"
    }
    val pixelArr = chars.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
    val focal = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
    val aperture = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.firstOrNull()
    val caps = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.toList().orEmpty()
    val isLogical = CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA in caps
    val hasRaw = CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW in caps
    val physSubIds = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      runCatching { chars.physicalCameraIds.sorted().joinToString("+") }.getOrDefault("")
    } else {
      ""
    }
    val hasXiaomiReq = runCatching {
      chars.availableCaptureRequestKeys.any { it.name.startsWith("xiaomi.", ignoreCase = true) }
    }.getOrDefault(false)
    val role = when (id) {
      "0" -> "PHYS 1/6 BACK MAIN (1x / 108MP)"
      "1" -> "PHYS 6/6 FRONT SELFIE (32MP)"
      "2" -> "PHYS 3/6 BACK TELE 2x"
      "3" -> "PHYS 2/6 BACK UW 0.6x"
      "4" -> "PHYS 4/6 BACK MACRO"
      "5" -> "PHYS 5/6 BACK PERISCOPE 5x"
      else -> if (isLogical) "LOGICAL MULTI[$physSubIds]" else "HAL VIRTUAL ($facing)"
    }
    val resStr = pixelArr?.let { "${it.width}x${it.height}" } ?: "?"
    val optStr = String.format(Locale.US, "%.2fmm f/%.2f", focal ?: 0f, aperture ?: 0f)
    return "ID ${id.padEnd(2)} | ${role.padEnd(30)} | $resStr | $optStr | RAW=$hasRaw XiaomiKeys=$hasXiaomiReq listed=$inOfficialList"
  }

  @Suppress("UNCHECKED_CAST")
  private fun formatCameraCharacteristics(
    id: String,
    inOfficialList: Boolean,
    chars: CameraCharacteristics,
  ): String = buildString {
    val facing = when (chars.get(CameraCharacteristics.LENS_FACING)) {
      CameraCharacteristics.LENS_FACING_BACK -> "BACK"
      CameraCharacteristics.LENS_FACING_FRONT -> "FRONT"
      CameraCharacteristics.LENS_FACING_EXTERNAL -> "EXTERNAL"
      else -> "UNKNOWN"
    }
    val hwLevel = when (chars.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)) {
      CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
      CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
      CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
      CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3"
      CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "EXTERNAL"
      else -> "UNKNOWN"
    }
    val caps = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.toList().orEmpty()
    val capNames = caps.map { capabilityName(it) }
    val focals = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.joinToString(", ") {
      String.format(Locale.US, "%.2fmm", it)
    } ?: "?"
    val apertures = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.joinToString(", ") {
      String.format(Locale.US, "f/%.2f", it)
    } ?: "?"
    val oisModes = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)?.toList().orEmpty()
    val activeArr = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
    val pixelArr = chars.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
    val physSize = chars.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
    val orientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION)
    val isoRange = chars.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
    val expRange = chars.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
    val minFocus = chars.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE)
    val maxDigZoom = chars.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM)
    val zoomRange = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      runCatching { chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE) }.getOrNull()
    } else null
    val fpsRanges = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
      ?.joinToString(", ") { "[${it.lower}-${it.upper}]" } ?: "?"

    appendLine("------------------------------------------------------------------------")
    appendLine("CAMERA ID $id (inCameraIdList=$inOfficialList) | Facing=$facing | Level=$hwLevel | Orient=$orientation°")
    appendLine("  Capabilities      : ${capNames.joinToString(", ")}")
    appendLine("  Optics            : focal=[$focals] aperture=[$apertures] minFocusDist=$minFocus OIS=$oisModes")
    appendLine("  Sensor Geometry   : pixelArray=$pixelArr activeArray=$activeArr physMm=$physSize")
    appendLine("  Zoom & Exposure   : zoomRatioRange=$zoomRange maxDigitalZoom=$maxDigZoom iso=$isoRange expNs=$expRange")
    appendLine("  AE FPS Ranges     : $fpsRanges")

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      val physIds = runCatching { chars.physicalCameraIds }.getOrDefault(emptySet())
      if (physIds.isNotEmpty()) {
        appendLine("  Physical Sub-IDs  : ${physIds.sorted().joinToString(", ")}")
      }
    }

    val map = runCatching { chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) }.getOrNull()
    if (map != null) {
      appendLine("  Streams (Preview) : ${formatSizeList(map.getOutputSizes(SurfaceTexture::class.java), 10)}")
      appendLine("  Streams (JPEG)    : ${formatSizeList(map.getOutputSizes(ImageFormat.JPEG), 12)}")
      appendLine("  Streams (JPEG Hi) : ${formatSizeList(map.getHighResolutionOutputSizes(ImageFormat.JPEG), 12)}")
      appendLine("  Streams (YUV)     : ${formatSizeList(map.getOutputSizes(ImageFormat.YUV_420_888), 10)}")
      appendLine("  Streams (YUV Hi)  : ${formatSizeList(map.getHighResolutionOutputSizes(ImageFormat.YUV_420_888), 10)}")
      appendLine("  Streams (RAW16)   : ${formatSizeList(map.getOutputSizes(ImageFormat.RAW_SENSOR), 6)}")
      appendLine("  Streams (RAW10)   : ${formatSizeList(map.getOutputSizes(ImageFormat.RAW10), 6)}")
      appendLine("  Streams (Video)   : ${formatSizeList(map.getOutputSizes(MediaRecorder::class.java), 10)}")
    }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      val maxResMap = runCatching {
        chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION)
      }.getOrNull()
      if (maxResMap != null) {
        appendLine("  MaxRes (JPEG)     : ${formatSizeList(maxResMap.getOutputSizes(ImageFormat.JPEG), 8)}")
        appendLine("  MaxRes (YUV)      : ${formatSizeList(maxResMap.getOutputSizes(ImageFormat.YUV_420_888), 8)}")
      }
    }

    val interestingCharKeys = runCatching { chars.keys }.getOrDefault(emptyList()).filter { k ->
      k.name.startsWith("xiaomi.") ||
        k.name.startsWith("com.xiaomi.") ||
        k.name.startsWith("org.codeaurora.") ||
        k.name.startsWith("org.quic.")
    }
    if (interestingCharKeys.isNotEmpty()) {
      appendLine("  Vendor Char Keys (${interestingCharKeys.size}):")
      interestingCharKeys.take(24).forEach { key ->
        val valStr = runCatching { formatAnyValue(chars.get(key as CameraCharacteristics.Key<Any>)) }.getOrDefault("<unreadable>")
        appendLine("    * ${key.name} = $valStr")
      }
    }

    val vendorReqKeys = runCatching { chars.availableCaptureRequestKeys }.getOrDefault(emptyList()).filter { k ->
      k.name.contains("xiaomi", ignoreCase = true) ||
        k.name.contains("qcfa", ignoreCase = true) ||
        k.name.contains("hdr", ignoreCase = true) ||
        k.name.contains("bokeh", ignoreCase = true) ||
        k.name.contains("sat", ignoreCase = true) ||
        k.name.contains("remosaic", ignoreCase = true) ||
        k.name.contains("super", ignoreCase = true) ||
        k.name.contains("hfr", ignoreCase = true)
    }
    if (vendorReqKeys.isNotEmpty()) {
      appendLine("  Vendor Req Keys (${vendorReqKeys.size}): ${vendorReqKeys.joinToString(", ") { it.name }}")
    }
  }

  private fun formatSizeList(sizes: Array<Size>?, limit: Int): String {
    if (sizes == null || sizes.isEmpty()) return "<none>"
    val sorted = sizes.sortedByDescending { it.width.toLong() * it.height.toLong() }
    val shown = sorted.take(limit).joinToString(", ") { "${it.width}x${it.height}" }
    return if (sorted.size > limit) "$shown (+${sorted.size - limit} more)" else shown
  }

  private fun formatAnyValue(value: Any?): String = when (value) {
    null -> "null"
    is IntArray -> value.take(20).joinToString(prefix = "[", postfix = if (value.size > 20) ", …(${value.size})]" else "]")
    is ByteArray -> value.take(20).joinToString(prefix = "[", postfix = if (value.size > 20) ", …(${value.size})]" else "]")
    is FloatArray -> value.take(12).joinToString(prefix = "[", postfix = if (value.size > 12) ", …]" else "]")
    is Array<*> -> value.take(12).joinToString(prefix = "[", postfix = if (value.size > 12) ", …]" else "]")
    else -> value.toString().take(180)
  }

  private fun capabilityName(cap: Int): String = when (cap) {
    CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE -> "BACKWARD_COMPATIBLE"
    CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR -> "MANUAL_SENSOR"
    CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING -> "MANUAL_POST"
    CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW -> "RAW"
    CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_PRIVATE_REPROCESSING -> "PRIV_REPROC"
    CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_READ_SENSOR_SETTINGS -> "READ_SETTINGS"
    CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_BURST_CAPTURE -> "BURST"
    CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_YUV_REPROCESSING -> "YUV_REPROC"
    CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_DEPTH_OUTPUT -> "DEPTH"
    CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_CONSTRAINED_HIGH_SPEED_VIDEO -> "HIGH_SPEED_VIDEO"
    CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA -> "LOGICAL_MULTI_CAMERA"
    CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_SECURE_IMAGE_DATA -> "SECURE"
    else -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
      cap == CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_ULTRA_HIGH_RESOLUTION_SENSOR
    ) {
      "ULTRA_HIGH_RES"
    } else {
      "CAP_$cap"
    }
  }

  @SuppressLint("PrivateApi")
  private fun readSystemProperty(key: String): String {
    return runCatching {
      val cls = Class.forName("android.os.SystemProperties")
      val getMethod = cls.getMethod("get", String::class.java, String::class.java)
      getMethod.invoke(null, key, "") as? String ?: ""
    }.getOrDefault("")
  }

  private fun submitIo(block: () -> Unit) {
    runCatching {
      ioExecutor.execute {
        runCatching(block).onFailure { err ->
          Log.w(TAG, "HalLogInspector background task failed: ${err.message}")
        }
      }
    }.onFailure { err ->
      Log.w(TAG, "HalLogInspector executor rejected task: ${err.message}")
    }
  }

  private fun enqueueLine(tag: String, message: String) {
    val line = "${formatLineTime()} [$tag] $message"
    Log.d(TAG, line)
    val snippet: String
    synchronized(ringBuffer) {
      if (ringBuffer.size >= MAX_RING_LINES) ringBuffer.removeFirst()
      ringBuffer.addLast(line)
      snippet = ringBuffer.takeLast(10).joinToString("\n")
    }
    _status.update { it.copy(previewSnippet = snippet) }
    if (!initialized.get()) {
      appendToFullBuffer(line + "\n")
      return
    }
    submitIo {
      writeRawTextLocked("$line\n")
    }
  }

  private fun appendLineLocked(tag: String, message: String) {
    val line = "${formatLineTime()} [$tag] $message"
    val snippet: String
    synchronized(ringBuffer) {
      if (ringBuffer.size >= MAX_RING_LINES) ringBuffer.removeFirst()
      ringBuffer.addLast(line)
      snippet = ringBuffer.takeLast(10).joinToString("\n")
    }
    _status.update { it.copy(previewSnippet = snippet) }
    writeRawTextLocked("$line\n")
  }

  private fun appendRawBlockLocked(block: String) {
    val normalized = if (block.endsWith("\n")) block else "$block\n"
    writeRawTextLocked(normalized)
  }

  private fun appendToFullBuffer(text: String) {
    synchronized(fullBuffer) {
      fullBuffer.append(text)
      if (fullBuffer.length > MAX_BUFFER_CHARS) {
        val excess = fullBuffer.length - MAX_BUFFER_CHARS + 32_000
        fullBuffer.delete(0, excess.coerceAtMost(fullBuffer.length))
        fullBuffer.insert(0, "... [truncated older diagnostics] ...\n")
      }
    }
  }

  private fun prependPriorHistoryOnce(priorText: String) {
    if (priorText.isBlank()) return
    if (!priorHistoryMerged.compareAndSet(false, true)) return
    val tail = if (priorText.length > MAX_DISK_TAIL_CHARS) {
      "... [older entries trimmed] ...\n" + priorText.takeLast(MAX_DISK_TAIL_CHARS)
    } else {
      priorText
    }
    synchronized(fullBuffer) {
      fullBuffer.insert(0, if (tail.endsWith("\n")) tail else "$tail\n")
      if (fullBuffer.length > MAX_BUFFER_CHARS) {
        val excess = fullBuffer.length - MAX_BUFFER_CHARS + 32_000
        fullBuffer.delete(0, excess.coerceAtMost(fullBuffer.length))
        fullBuffer.insert(0, "... [truncated older diagnostics] ...\n")
      }
    }
  }

  private fun writeRawTextLocked(text: String) {
    appendToFullBuffer(text)
    val file = directLogFile
    if (file != null) {
      runCatching {
        file.parentFile?.mkdirs()
        FileWriter(file, true).use { fw -> fw.write(text) }
      }.onFailure { err ->
        Log.w(TAG, "Direct log write failed (${file.absolutePath}): ${err.message}")
      }
    }
    val ctx = appContext ?: return
    val snapshotText = getFullLogText()

    val treeDoc = treeSessionDocUri
    if (treeDoc != null) {
      writeFullTextToUri(ctx, treeDoc, snapshotText)
    }
    val uri = mirrorMediaStoreUri
    if (uri != null) {
      writeFullTextToUri(ctx, uri, snapshotText)
    }
  }

  /**
   * Writes fatal crash reports directly into the SINGLE unified `tucam_diagnostics.log`
   * (no separate per-crash file) and flushes synchronously before handing off to OS handler.
   */
  private fun writeCrashReportSync(thread: Thread, throwable: Throwable) {
    val report = "\n${buildCrashReport(thread, throwable)}\n"
    appendToFullBuffer(report)
    val snapshotText = getFullLogText()

    val ctx = appContext
    if (ctx != null) {
      val existingDirect = directLogFile ?: resolveFallbackDirectFile(ctx)
      if (existingDirect != null) {
        runCatching {
          existingDirect.parentFile?.mkdirs()
          FileWriter(existingDirect, true).use { it.write(report) }
        }
      }
      val treeDoc = treeSessionDocUri ?: run {
        val savedTree = treeRootUri ?: loadSavedTreeUri(ctx)
        savedTree?.let { findOrCreateFileInTree(ctx, it, UNIFIED_LOG_FILE_NAME) }
      }
      if (treeDoc != null) {
        treeSessionDocUri = treeDoc
        writeFullTextToUri(ctx, treeDoc, snapshotText)
      }
      val mirror = mirrorMediaStoreUri
      if (mirror != null) {
        writeFullTextToUri(ctx, mirror, snapshotText)
      }
    }

    if (Thread.currentThread().name != "TucamHalLogWriter") {
      val latch = CountDownLatch(1)
      runCatching {
        ioExecutor.execute {
          latch.countDown()
        }
        latch.await(600L, TimeUnit.MILLISECONDS)
      }
    }
  }

  private fun writeFullTextToUri(context: Context, uri: Uri, content: String) {
    runCatching {
      val resolver = context.contentResolver
      val os = runCatching { resolver.openOutputStream(uri, "wt") }.getOrNull()
        ?: runCatching { resolver.openOutputStream(uri, "w") }.getOrNull()
        ?: resolver.openOutputStream(uri)
      os?.use { it.write(content.toByteArray(Charsets.UTF_8)) }
    }.onFailure { err ->
      Log.w(TAG, "URI log write failed ($uri): ${err.message}")
    }
  }

  private fun readUriTail(context: Context, uri: Uri): String {
    return runCatching {
      context.contentResolver.openInputStream(uri)?.use { input ->
        val raw = input.readBytes()
        if (raw.isEmpty()) "" else String(raw, Charsets.UTF_8)
      } ?: ""
    }.getOrDefault("")
  }

  private fun resolveFallbackDirectFile(context: Context): File? {
    val publicDir = getPublicCameraLogDir()
    if (publicDir != null && ensureWritableDir(publicDir)) {
      return File(publicDir, UNIFIED_LOG_FILE_NAME)
    }
    val extDir = context.getExternalFilesDir(null)?.let { File(it, RELATIVE_SUBDIR) }
    if (extDir != null && ensureWritableDir(extDir)) {
      return File(extDir, UNIFIED_LOG_FILE_NAME)
    }
    val internalDir = File(context.filesDir, RELATIVE_SUBDIR)
    if (ensureWritableDir(internalDir)) {
      return File(internalDir, UNIFIED_LOG_FILE_NAME)
    }
    return null
  }

  private fun findOrInsertMediaStoreLogUri(context: Context): Pair<Uri, String>? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
    val resolver = context.contentResolver

    // Reuse existing Download/CAMERA/LOG/tucam_diagnostics.log owned by Tucam so we stay single-file
    runCatching {
      val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
      resolver.query(
        collection,
        arrayOf(MediaStore.MediaColumns._ID),
        "${MediaStore.MediaColumns.DISPLAY_NAME} = ?",
        arrayOf(UNIFIED_LOG_FILE_NAME),
        "${MediaStore.MediaColumns.DATE_MODIFIED} DESC",
      )?.use { cursor ->
        if (cursor.moveToFirst()) {
          val id = cursor.getLong(0)
          return ContentUris.withAppendedId(collection, id) to "Download/$RELATIVE_SUBDIR"
        }
      }
    }

    val downloadValues = ContentValues().apply {
      put(MediaStore.MediaColumns.DISPLAY_NAME, UNIFIED_LOG_FILE_NAME)
      put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
      put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$RELATIVE_SUBDIR")
    }
    val dlUri = runCatching {
      resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, downloadValues)
    }.getOrNull()
    if (dlUri != null) {
      return dlUri to "Download/$RELATIVE_SUBDIR"
    }

    val docValues = ContentValues().apply {
      put(MediaStore.MediaColumns.DISPLAY_NAME, UNIFIED_LOG_FILE_NAME)
      put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
      put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOCUMENTS}/$RELATIVE_SUBDIR")
    }
    val docUri = runCatching {
      resolver.insert(MediaStore.Files.getContentUri("external"), docValues)
    }.getOrNull()
    return docUri?.let { it to "Documents/$RELATIVE_SUBDIR" }
  }

  private fun findOrCreateFileInTree(context: Context, treeUri: Uri, fileName: String): Uri? {
    return runCatching {
      val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
      val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocId)
      var existingDocUri: Uri? = null
      runCatching {
        context.contentResolver.query(
          childrenUri,
          arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
          ),
          null,
          null,
          null,
        )?.use { cursor ->
          while (cursor.moveToNext()) {
            val docId = cursor.getString(0)
            val displayName = cursor.getString(1)
            if (displayName == fileName && !docId.isNullOrBlank()) {
              existingDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
              break
            }
          }
        }
      }
      existingDocUri ?: run {
        val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)
        DocumentsContract.createDocument(context.contentResolver, parentDocUri, "text/plain", fileName)
      }
    }.getOrNull()
  }

  private fun formatTreeDirectoryLabel(treeUri: Uri): String {
    val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull().orEmpty()
    return when {
      docId.startsWith("primary:") -> "/sdcard/${docId.removePrefix("primary:")}"
      docId.isNotBlank() -> docId
      else -> "Dossier interne (SAF)"
    }
  }

  private fun resolveTargetFileLocked(context: Context, replayHistory: Boolean) {
    val allFiles = checkAllFilesAccess()
    val savedTree = treeRootUri ?: loadSavedTreeUri(context)
    treeRootUri = savedTree

    val publicDir = getPublicCameraLogDir()
    if (publicDir != null && ensureWritableDir(publicDir)) {
      val target = File(publicDir, UNIFIED_LOG_FILE_NAME)
      val switchedToPublic = directLogFile?.absolutePath != target.absolutePath
      directLogFile = target
      mirrorMediaStoreUri = null
      if (!priorHistoryMerged.get() && target.exists() && target.length() > 0L) {
        val tail = runCatching { target.readText(Charsets.UTF_8) }.getOrDefault("")
        prependPriorHistoryOnce(tail)
      }
      if (replayHistory || switchedToPublic) {
        val currentSessionText = getFullLogText()
        if (currentSessionText.isNotEmpty() && (!target.exists() || target.length() == 0L)) {
          runCatching { FileWriter(target, false).use { it.write(currentSessionText) } }
        }
      }
      _status.update {
        it.copy(
          activeDirectory = publicDir.absolutePath,
          activeFileName = UNIFIED_LOG_FILE_NAME,
          hasAllFilesAccess = allFiles,
          hasTreeAccess = savedTree != null,
          isMirrorFallback = false,
        )
      }
      return
    }

    if (savedTree != null) {
      if (treeSessionDocUri == null) {
        treeSessionDocUri = findOrCreateFileInTree(context, savedTree, UNIFIED_LOG_FILE_NAME)
      }
      val treeDoc = treeSessionDocUri
      if (treeDoc != null) {
        mirrorMediaStoreUri = null
        if (!priorHistoryMerged.get()) {
          val existing = readUriTail(context, treeDoc)
          prependPriorHistoryOnce(existing)
        }
        val snapshot = getFullLogText()
        if (snapshot.isNotEmpty()) {
          writeFullTextToUri(context, treeDoc, snapshot)
        }
        val extDir = context.getExternalFilesDir(null)?.let { File(it, RELATIVE_SUBDIR) }
        if (extDir != null && ensureWritableDir(extDir)) {
          directLogFile = File(extDir, UNIFIED_LOG_FILE_NAME)
        }
        _status.update {
          it.copy(
            activeDirectory = formatTreeDirectoryLabel(savedTree),
            activeFileName = UNIFIED_LOG_FILE_NAME,
            hasAllFilesAccess = allFiles,
            hasTreeAccess = true,
            isMirrorFallback = false,
          )
        }
        return
      }
    }

    val extDir = context.getExternalFilesDir(null)?.let { File(it, RELATIVE_SUBDIR) }
    if (extDir != null && ensureWritableDir(extDir)) {
      val target = File(extDir, UNIFIED_LOG_FILE_NAME)
      val changed = directLogFile?.absolutePath != target.absolutePath
      directLogFile = target
      if (!priorHistoryMerged.get() && target.exists() && target.length() > 0L) {
        val tail = runCatching { target.readText(Charsets.UTF_8) }.getOrDefault("")
        prependPriorHistoryOnce(tail)
      }
      if (changed) {
        val snapshot = getFullLogText()
        if (snapshot.isNotEmpty() && (!target.exists() || target.length() == 0L)) {
          runCatching { FileWriter(target, false).use { it.write(snapshot) } }
        }
      }
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && mirrorMediaStoreUri == null) {
      val inserted = findOrInsertMediaStoreLogUri(context)
      if (inserted != null) {
        mirrorMediaStoreUri = inserted.first
        mirrorDirectoryLabel = inserted.second
        if (!priorHistoryMerged.get()) {
          val existing = readUriTail(context, inserted.first)
          prependPriorHistoryOnce(existing)
        }
        val snapshot = getFullLogText()
        if (snapshot.isNotEmpty()) {
          writeFullTextToUri(context, inserted.first, snapshot)
        }
      }
    }
    _status.update {
      it.copy(
        activeDirectory = if (mirrorMediaStoreUri != null) {
          mirrorDirectoryLabel
        } else {
          extDir?.absolutePath ?: "/sdcard/CAMERA/LOG"
        },
        activeFileName = UNIFIED_LOG_FILE_NAME,
        hasAllFilesAccess = allFiles,
        hasTreeAccess = false,
        isMirrorFallback = true,
      )
    }
  }

  @Suppress("DEPRECATION")
  private fun getPublicCameraLogDir(): File? {
    return runCatching {
      val root = Environment.getExternalStorageDirectory() ?: return@runCatching null
      File(root, RELATIVE_SUBDIR)
    }.getOrNull()
  }

  private fun ensureWritableDir(dir: File): Boolean {
    return runCatching {
      if (!dir.exists()) {
        dir.mkdirs()
      }
      if (!dir.isDirectory) return false
      val probe = File(dir, ".tucam_probe")
      FileWriter(probe, false).use { it.write("ok") }
      probe.delete()
      true
    }.getOrDefault(false)
  }
}
