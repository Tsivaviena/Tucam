package com.example.camera.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BlurOn
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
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

  LaunchedEffect(Unit) {
    if (!hasCameraPermission) {
      permissionLauncher.launch(
        arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
      )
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
          uiState.selectedLens != TucanaLens.SELFIE &&
          uiState.selectedLens != TucanaLens.MACRO

        // 1. Live Camera Viewfinder with Semantic Portrait Bokeh & Frame Watchdog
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
          onSurfaceAvailable = { st -> viewModel.attachSurface(st) },
          onSurfaceDestroyed = { viewModel.detachSurface() },
          onStreamStalled = viewModel::recoverStreamIfStalled,
          onScreenAspectMeasured = viewModel::updateScreenAspect,
          onTapToFocus = { nx, ny -> viewModel.tapToFocus(nx, ny) },
          onExposureChange = { steps, dragging -> viewModel.updateExposureCompensation(steps, dragging) },
          onPinchZoom = { ratio, dragging ->
            viewModel.updateZoomRatio(ratio, dragging = dragging, openWheel = false)
          },
        )

        // 2. Subtle Shutter Capture Flash Feedback
        AnimatedVisibility(
          visible = uiState.isCapturing,
          enter = fadeIn(tween(60)),
          exit = fadeOut(tween(180)),
          modifier = Modifier.fillMaxSize(),
        ) {
          Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)))
        }

        // 3. Countdown Overlay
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

        // 4. Top Transparent Control Bar
        TopCameraBar(
          state = uiState,
          onFlashClick = viewModel::cycleFlash,
          onHdrClick = viewModel::cycleHdr,
          onTimerClick = viewModel::cycleTimer,
          onRatioClick = viewModel::cycleAspectRatio,
          on108MpClick = viewModel::toggle108Mp,
          onSettingsClick = { viewModel.setSettingsOpen(true) },
          modifier = Modifier.align(Alignment.TopCenter),
        )

        // 5. Bottom Deck: PRO Sliders + Portrait Aperture + Lens Selector + Mode Carousel + Shutter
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
            PortraitApertureBar(
              currentFNumber = uiState.portraitFNumber,
              onSelectFNumber = viewModel::updatePortraitFNumber,
              modifier = Modifier.padding(bottom = 8.dp),
            )
          }

          if (!uiState.isRecording && uiState.selectedLens != TucanaLens.SELFIE) {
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
              modifier = Modifier.padding(bottom = 4.dp),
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

        // 6. Clean Settings Modal Sheet (Theme + Output Format + Video Quality)
        if (uiState.isSettingsOpen) {
          SettingsSheet(
            state = uiState,
            onSelectTheme = viewModel::setThemeMode,
            onSelectProFormat = viewModel::setProOutputFormat,
            onSelectVideoQuality = viewModel::setVideoQuality,
            onDismiss = { viewModel.setSettingsOpen(false) },
          )
        }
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
private fun PortraitApertureBar(
  currentFNumber: Float,
  onSelectFNumber: (Float) -> Unit,
  modifier: Modifier = Modifier,
) {
  val stops = listOf(1.4f, 2.0f, 2.8f, 4.0f, 5.6f, 8.0f)
  Row(
    modifier = modifier
      .clip(RoundedCornerShape(22.dp))
      .background(Color(0x99101218))
      .padding(horizontal = 10.dp, vertical = 5.dp)
      .testTag("portrait_aperture_bar"),
    horizontalArrangement = Arrangement.spacedBy(6.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(
      imageVector = Icons.Outlined.BlurOn,
      contentDescription = stringResource(R.string.cd_portrait_bokeh),
      tint = LeicaAmber,
      modifier = Modifier.size(16.dp),
    )
    Spacer(modifier = Modifier.width(2.dp))
    stops.forEach { stop ->
      val active = kotlin.math.abs(currentFNumber - stop) < 0.15f
      Box(
        modifier = Modifier
          .clip(RoundedCornerShape(12.dp))
          .background(if (active) LeicaAmber else Color.White.copy(alpha = 0.12f))
          .clickable { onSelectFNumber(stop) }
          .padding(horizontal = 8.dp, vertical = 4.dp)
          .testTag("portrait_f_${stop.toString().replace('.', '_')}"),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = "f/${stop}",
          style = MaterialTheme.typography.labelSmall,
          color = if (active) Color.Black else PureWhite,
        )
      }
    }
  }
}
