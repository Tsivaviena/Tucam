package com.example.camera.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BlurOn
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.camera.diagnostics.HalLogInspector
import com.example.camera.engine.CameraCharacteristicsHelper
import com.example.camera.model.CameraMode
import com.example.camera.model.TucanaLens
import com.example.camera.viewmodel.CameraViewModel
import com.example.ui.theme.DeepSlateSurface
import com.example.ui.theme.LeicaAmber
import com.example.ui.theme.ObsidianBlack
import com.example.ui.theme.OpticalGray
import com.example.ui.theme.PureWhite
import com.example.ui.theme.SubtleBorder
import kotlinx.coroutines.launch

@Composable
fun CameraScreen(
  viewModel: CameraViewModel,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val portraitMask by viewModel.portraitMaskFlow.collectAsStateWithLifecycle()
  val snackbarHostState = remember { SnackbarHostState() }

  var hasCameraPermission by remember {
    mutableStateOf(
      ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED
    )
  }
  var hasAudioPermission by remember {
    mutableStateOf(
      ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED
    )
  }

  val permissionLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.RequestMultiplePermissions()
  ) { results ->
    hasCameraPermission = results[Manifest.permission.CAMERA] == true ||
      ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
      PackageManager.PERMISSION_GRANTED
    hasAudioPermission = results[Manifest.permission.RECORD_AUDIO] == true ||
      ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
      PackageManager.PERMISSION_GRANTED
  }

  val coroutineScope = androidx.compose.runtime.rememberCoroutineScope()
  var showStartupStorageDialog by remember { mutableStateOf(false) }

  val openStorageTreeLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.OpenDocumentTree()
  ) { uri ->
    if (uri != null) {
      HalLogInspector.saveLogTreeUri(context, uri)
      showStartupStorageDialog = false
      coroutineScope.launch {
        snackbarHostState.showSnackbar("Dossier de stockage interne accordé pour les journaux")
      }
    }
  }

  val exportLogLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.CreateDocument("text/plain")
  ) { uri ->
    if (uri != null) {
      val ok = HalLogInspector.exportLogToUri(context, uri)
      coroutineScope.launch {
        snackbarHostState.showSnackbar(
          if (ok) "Journal HAL exporté avec succès" else "Échec de l'export du journal"
        )
      }
    }
  }

  LaunchedEffect(Unit) {
    if (!hasCameraPermission) {
      permissionLauncher.launch(
        arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
      )
    }
  }

  LaunchedEffect(hasCameraPermission) {
    if (hasCameraPermission) {
      val needed = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        HalLogInspector.isStartupStoragePromptNeeded(context)
      }
      if (needed) {
        showStartupStorageDialog = true
      }
    }
  }

  DisposableEffect(lifecycleOwner, hasCameraPermission) {
    val observer = LifecycleEventObserver { _, event ->
      when (event) {
        Lifecycle.Event.ON_RESUME -> if (hasCameraPermission) viewModel.onAppResumed()
        Lifecycle.Event.ON_PAUSE -> viewModel.onAppPaused()
        else -> Unit
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose {
      lifecycleOwner.lifecycle.removeObserver(observer)
    }
  }

  LaunchedEffect(uiState.cameraError) {
    val err = uiState.cameraError
    if (!err.isNullOrBlank()) {
      snackbarHostState.showSnackbar(err)
      viewModel.dismissError()
    }
  }

  Scaffold(
    modifier = modifier.fillMaxSize(),
    containerColor = ObsidianBlack,
    snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
  ) { _ ->
    if (!hasCameraPermission) {
      PermissionOnboarding(
        onGrantClick = {
          permissionLauncher.launch(
            arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
          )
        },
        onOpenSystemSettings = {
          val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
          }
          runCatching { context.startActivity(intent) }
        },
      )
    } else {
      Box(modifier = Modifier.fillMaxSize().background(ObsidianBlack)) {
        val zoomBounds = CameraCharacteristicsHelper.computeUiZoomBounds(
          activeCameraId = uiState.capabilities.activeCameraId,
          capabilities = uiState.capabilities,
        )
        val effectiveMinZoom = zoomBounds.start
        val effectiveMaxZoom = zoomBounds.endInclusive
        val canZoom = uiState.mode != CameraMode.PRO &&
          uiState.mode != CameraMode.MP_108 &&
          uiState.mode != CameraMode.MACRO &&
          uiState.selectedLens != TucanaLens.SELFIE &&
          uiState.selectedLens != TucanaLens.MACRO

        CameraViewfinder(
          aspectRatio = uiState.aspectRatio,
          mode = uiState.mode,
          isBusy = uiState.isCapturing || uiState.isRecording || uiState.isSettingsOpen,
          focusPointNormalized = uiState.focusPointNormalized,
          detectedFaceCenter = uiState.detectedFaceCenter,
          detectedFaceRadius = uiState.detectedFaceRadius,
          portraitMask = portraitMask,
          portraitFNumber = uiState.portraitFNumber,
          exposureSteps = uiState.exposureCompensationSteps,
          aeCompRange = uiState.capabilities.aeCompRange,
          previewSize = uiState.capabilities.previewSize,
          isFrontCamera = uiState.selectedLens == TucanaLens.SELFIE,
          zoomRatio = uiState.zoomRatio,
          minZoom = effectiveMinZoom,
          maxZoom = effectiveMaxZoom,
          canPinchZoom = canZoom,
          isLensSwitching = uiState.isLensSwitching,
          onSurfaceAvailable = { st -> viewModel.attachSurface(st) },
          onSurfaceDestroyed = { viewModel.detachSurface() },
          onFrameRendered = viewModel::notifyPreviewFrameRendered,
          onStreamStalled = viewModel::recoverStreamIfStalled,
          onScreenAspectMeasured = viewModel::updateScreenAspect,
          onTapToFocus = { nx, ny -> viewModel.tapToFocus(nx, ny) },
          onExposureChange = { steps, dragging -> viewModel.updateExposureCompensation(steps, dragging) },
          onPinchZoom = { ratio, dragging ->
            viewModel.updateZoomRatio(ratio, dragging = dragging, openWheel = false)
          },
        )

        AnimatedVisibility(
          visible = uiState.isCapturing,
          enter = fadeIn(tween(55)),
          exit = fadeOut(tween(160)),
          modifier = Modifier.fillMaxSize(),
        ) {
          Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.32f)))
        }

        AnimatedVisibility(
          visible = uiState.countdownRemaining > 0,
          enter = fadeIn(),
          exit = fadeOut(),
          modifier = Modifier.align(Alignment.Center),
        ) {
          Text(
            text = uiState.countdownRemaining.toString(),
            fontSize = 84.sp,
            style = MaterialTheme.typography.titleLarge,
            color = PureWhite,
          )
        }

        TopCameraBar(
          state = uiState,
          onFlashClick = viewModel::cycleFlash,
          onHdrClick = viewModel::cycleHdr,
          onTimerClick = viewModel::cycleTimer,
          onRatioClick = viewModel::cycleAspectRatio,
          onSettingsClick = { viewModel.setSettingsOpen(true) },
          modifier = Modifier.align(Alignment.TopCenter),
        )

        Column(
          modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
          horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          AnimatedVisibility(
            visible = uiState.mode == CameraMode.PRO && !uiState.isRecording,
            enter = fadeIn(),
            exit = fadeOut(),
          ) {
            ProControlPanel(
              proParams = uiState.proParams,
              activeParam = uiState.activeProParam,
              capabilities = uiState.capabilities,
              onSelectParam = viewModel::selectProParam,
              onUpdateIso = viewModel::updateProIso,
              onUpdateShutter = viewModel::updateProShutter,
              onUpdateFocus = viewModel::updateProFocus,
              onUpdateWb = viewModel::updateProWb,
            )
          }

          AnimatedVisibility(
            visible = uiState.mode == CameraMode.PORTRAIT && !uiState.isRecording,
            enter = fadeIn(),
            exit = fadeOut(),
          ) {
            PortraitApertureSlider(
              currentFNumber = uiState.portraitFNumber,
              onSelectFNumber = viewModel::updatePortraitFNumber,
              modifier = Modifier.padding(bottom = 8.dp),
            )
          }

          if (!uiState.isRecording && uiState.mode != CameraMode.MP_108) {
            LensSelectorAndDial(
              mode = uiState.mode,
              selectedLens = uiState.selectedLens,
              zoomRatio = uiState.zoomRatio,
              minZoom = effectiveMinZoom,
              maxZoom = effectiveMaxZoom,
              isZoomWheelOpen = uiState.isZoomWheelOpen,
              onSelectLens = viewModel::selectLens,
              onToggleZoomWheel = viewModel::toggleZoomWheel,
              onZoomChange = { zoom, dragging, openWheel ->
                viewModel.updateZoomRatio(zoom, dragging = dragging, openWheel = openWheel)
              },
              onCloseWheel = { viewModel.setZoomWheelOpen(false) },
              modifier = Modifier.padding(bottom = 6.dp),
            )
          }

          BottomControlBar(
            activeMode = uiState.mode,
            aspectRatio = uiState.aspectRatio,
            isRecording = uiState.isRecording,
            isCapturing = uiState.isCapturing,
            lastMediaUri = uiState.lastMediaUri,
            lastMediaIsVideo = uiState.lastMediaIsVideo,
            onSelectMode = viewModel::selectMode,
            onShutterClick = { viewModel.onShutterPressed(hasAudioPermission) },
            onLastPhotoClick = {
              val uri = uiState.lastMediaUri ?: return@BottomControlBar
              val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, if (uiState.lastMediaIsVideo) "video/*" else "image/*")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
              }
              runCatching { context.startActivity(viewIntent) }
            },
            onSwitchCameraClick = viewModel::toggleFrontBack,
          )
        }

        if (uiState.isSettingsOpen) {
          SettingsSheet(
            state = uiState,
            onSelectTheme = viewModel::setThemeMode,
            onSelectProFormat = viewModel::setProOutputFormat,
            onSelectVideoQuality = viewModel::setVideoQuality,
            onRunHalAudit = viewModel::runHalAuditNow,
            onExportHalLog = {
              exportLogLauncher.launch(HalLogInspector.getSuggestedExportFileName())
            },
            onShareHalLog = {
              val fullLog = HalLogInspector.getFullLogText()
                .ifBlank { uiState.halLogStatus.previewSnippet }
              val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "Tucam HAL & Lens Log")
                putExtra(Intent.EXTRA_TEXT, fullLog)
              }
              runCatching {
                context.startActivity(Intent.createChooser(sendIntent, "Partager le journal HAL"))
              }
            },
            onRequestAllFilesAccess = {
              openStorageTreeLauncher.launch(HalLogInspector.buildInitialCameraLogDocumentUri())
            },
            onDismiss = { viewModel.setSettingsOpen(false) },
          )
        }

        if (showStartupStorageDialog) {
          StartupStoragePermissionDialog(
            onGrantFolder = {
              openStorageTreeLauncher.launch(HalLogInspector.buildInitialCameraLogDocumentUri())
            },
            onOpenSystemAllFiles = {
              if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val pkgIntent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                  data = Uri.fromParts("package", context.packageName, null)
                }
                val fallbackIntent = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                runCatching { context.startActivity(pkgIntent) }
                  .onFailure { runCatching { context.startActivity(fallbackIntent) } }
              }
              showStartupStorageDialog = false
            },
            onDismissLater = {
              HalLogInspector.dismissStartupStoragePrompt(context)
              showStartupStorageDialog = false
            },
          )
        }
      }
    }
  }
}

@Composable
private fun StartupStoragePermissionDialog(
  onGrantFolder: () -> Unit,
  onOpenSystemAllFiles: () -> Unit,
  onDismissLater: () -> Unit,
) {
  Box(
    modifier = Modifier
      .fillMaxSize()
      .background(Color.Black.copy(alpha = 0.72f))
      .padding(24.dp),
    contentAlignment = Alignment.Center,
  ) {
    Column(
      modifier = Modifier
        .widthIn(max = 420.dp)
        .clip(RoundedCornerShape(24.dp))
        .background(DeepSlateSurface)
        .border(0.8.dp, SubtleBorder, RoundedCornerShape(24.dp))
        .padding(24.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Box(
        modifier = Modifier
          .size(58.dp)
          .clip(CircleShape)
          .background(LeicaAmber.copy(alpha = 0.14f))
          .border(1.dp, LeicaAmber, CircleShape),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = Icons.Outlined.FolderOpen,
          contentDescription = null,
          tint = LeicaAmber,
          modifier = Modifier.size(28.dp),
        )
      }

      Text(
        text = stringResource(R.string.perm_storage_title),
        style = MaterialTheme.typography.titleLarge,
        color = PureWhite,
        textAlign = TextAlign.Center,
      )
      Text(
        text = stringResource(R.string.perm_storage_subtitle),
        style = MaterialTheme.typography.bodyMedium,
        color = OpticalGray,
        textAlign = TextAlign.Center,
      )

      Spacer(modifier = Modifier.height(2.dp))

      Button(
        onClick = onGrantFolder,
        colors = ButtonDefaults.buttonColors(containerColor = LeicaAmber, contentColor = ObsidianBlack),
        modifier = Modifier
          .fillMaxWidth()
          .height(48.dp)
          .testTag("startup_grant_tree_button"),
      ) {
        Text(
          text = stringResource(R.string.perm_storage_grant),
          style = MaterialTheme.typography.labelLarge,
        )
      }

      OutlinedButton(
        onClick = onOpenSystemAllFiles,
        modifier = Modifier
          .fillMaxWidth()
          .height(48.dp)
          .testTag("startup_open_all_files_button"),
      ) {
        Text(
          text = stringResource(R.string.perm_storage_system_settings),
          style = MaterialTheme.typography.labelLarge,
          color = PureWhite,
        )
      }

      TextButton(
        onClick = onDismissLater,
        modifier = Modifier
          .fillMaxWidth()
          .height(48.dp)
          .testTag("startup_dismiss_storage_button"),
      ) {
        Text(
          text = stringResource(R.string.perm_storage_later),
          style = MaterialTheme.typography.labelLarge,
          color = OpticalGray,
        )
      }
    }
  }
}

@Composable
private fun PermissionOnboarding(
  onGrantClick: () -> Unit,
  onOpenSystemSettings: () -> Unit,
) {
  Box(
    modifier = Modifier
      .fillMaxSize()
      .background(ObsidianBlack)
      .padding(28.dp),
    contentAlignment = Alignment.Center,
  ) {
    Column(
      modifier = Modifier
        .widthIn(max = 420.dp)
        .clip(RoundedCornerShape(24.dp))
        .background(DeepSlateSurface)
        .border(0.8.dp, SubtleBorder, RoundedCornerShape(24.dp))
        .padding(24.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Box(
        modifier = Modifier
          .size(64.dp)
          .clip(CircleShape)
          .background(LeicaAmber.copy(alpha = 0.14f))
          .border(1.dp, LeicaAmber, CircleShape),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = Icons.Outlined.PhotoCamera,
          contentDescription = null,
          tint = LeicaAmber,
          modifier = Modifier.size(30.dp),
        )
      }

      Text(
        text = stringResource(R.string.perm_title),
        style = MaterialTheme.typography.titleLarge,
        color = PureWhite,
        textAlign = TextAlign.Center,
      )
      Text(
        text = stringResource(R.string.perm_subtitle),
        style = MaterialTheme.typography.bodyMedium,
        color = OpticalGray,
        textAlign = TextAlign.Center,
      )

      Spacer(modifier = Modifier.height(4.dp))

      Button(
        onClick = onGrantClick,
        colors = ButtonDefaults.buttonColors(containerColor = LeicaAmber, contentColor = ObsidianBlack),
        modifier = Modifier
          .fillMaxWidth()
          .height(48.dp)
          .testTag("grant_camera_permission_button"),
      ) {
        Text(
          text = stringResource(R.string.perm_grant),
          style = MaterialTheme.typography.labelLarge,
        )
      }

      OutlinedButton(
        onClick = onOpenSystemSettings,
        modifier = Modifier
          .fillMaxWidth()
          .height(48.dp)
          .testTag("open_app_settings_button"),
      ) {
        Text(
          text = stringResource(R.string.perm_settings),
          style = MaterialTheme.typography.labelLarge,
          color = PureWhite,
        )
      }
    }
  }
}

@Composable
private fun PortraitApertureSlider(
  currentFNumber: Float,
  onSelectFNumber: (Float) -> Unit,
  modifier: Modifier = Modifier,
) {
  val haptic = LocalHapticFeedback.current
  val minF = 1.4f
  val maxF = 16.0f
  val logMin = kotlin.math.ln(minF)
  val logMax = kotlin.math.ln(maxF)
  val logSpan = (logMax - logMin).coerceAtLeast(0.01f)
  val latestF by rememberUpdatedState(currentFNumber.coerceIn(minF, maxF))
  var dragF by remember { mutableFloatStateOf(currentFNumber) }
  var lastTickBucket by remember { mutableFloatStateOf(-1f) }

  val norm = ((kotlin.math.ln(currentFNumber.coerceIn(minF, maxF)) - logMin) / logSpan).coerceIn(0f, 1f)
  val fLabel = if (currentFNumber >= 9.95f) {
    "f/${kotlin.math.round(currentFNumber).toInt()}"
  } else {
    String.format(java.util.Locale.US, "f/%.1f", currentFNumber)
  }

  Row(
    modifier = modifier
      .width(268.dp)
      .heightIn(min = 48.dp)
      .clip(RoundedCornerShape(24.dp))
      .background(Color(0x9C0C0D12))
      .border(0.8.dp, SubtleBorder, RoundedCornerShape(24.dp))
      .pointerInput(Unit) {
        detectHorizontalDragGestures(
          onDragStart = {
            dragF = latestF
          },
          onHorizontalDrag = { _, dragAmount ->
            val curNorm = ((kotlin.math.ln(dragF.coerceIn(minF, maxF)) - logMin) / logSpan).coerceIn(0f, 1f)
            val nextNorm = (curNorm + dragAmount / 320f).coerceIn(0f, 1f)
            dragF = kotlin.math.exp(logMin + nextNorm * logSpan).coerceIn(minF, maxF)
            val bucket = kotlin.math.round(nextNorm * 20f)
            if (bucket != lastTickBucket) {
              lastTickBucket = bucket
              haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
            onSelectFNumber(dragF)
          },
        )
      }
      .padding(horizontal = 14.dp, vertical = 10.dp)
      .testTag("portrait_aperture_slider"),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Icon(
      imageVector = Icons.Outlined.BlurOn,
      contentDescription = stringResource(R.string.cd_portrait_bokeh),
      tint = LeicaAmber,
      modifier = Modifier.size(16.dp),
    )
    Text(
      text = fLabel,
      style = MaterialTheme.typography.labelLarge,
      color = LeicaAmber,
      modifier = Modifier.width(46.dp),
    )
    androidx.compose.foundation.Canvas(
      modifier = Modifier
        .weight(1f)
        .height(22.dp),
    ) {
      val pad = 4.dp.toPx()
      val span = (size.width - pad * 2f).coerceAtLeast(1f)
      val midY = size.height / 2f
      val totalTicks = 20
      for (i in 0..totalTicks) {
        val x = pad + (i.toFloat() / totalTicks.toFloat()) * span
        val isMajor = i % 5 == 0
        val halfH = if (isMajor) 5.5.dp.toPx() else 3.dp.toPx()
        drawLine(
          color = if (isMajor) PureWhite.copy(alpha = 0.65f) else OpticalGray.copy(alpha = 0.4f),
          start = Offset(x, midY - halfH),
          end = Offset(x, midY + halfH),
          strokeWidth = if (isMajor) 1.4.dp.toPx() else 1.dp.toPx(),
          cap = StrokeCap.Round,
        )
      }
      val thumbX = pad + norm * span
      drawLine(
        color = LeicaAmber,
        start = Offset(thumbX, midY - 9.dp.toPx()),
        end = Offset(thumbX, midY + 9.dp.toPx()),
        strokeWidth = 2.6.dp.toPx(),
        cap = StrokeCap.Round,
      )
    }
  }
}
