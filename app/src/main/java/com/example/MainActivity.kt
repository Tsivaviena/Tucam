package com.example

import android.graphics.Color
import android.os.Bundle
import android.view.OrientationEventListener
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.camera.ui.CameraScreen
import com.example.camera.viewmodel.CameraViewModel
import com.example.ui.theme.TucamTheme

class MainActivity : ComponentActivity() {
  private val cameraViewModel: CameraViewModel by viewModels()

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    enableEdgeToEdge(
      statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
      navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
    )

    setContent {
      val uiState by cameraViewModel.uiState.collectAsStateWithLifecycle()

      DisposableEffect(Unit) {
        val listener = object : OrientationEventListener(this@MainActivity) {
          override fun onOrientationChanged(orientation: Int) {
            if (orientation == ORIENTATION_UNKNOWN) return
            val snapped = when {
              orientation >= 315 || orientation < 45 -> 0
              orientation in 45 until 135 -> 90
              orientation in 135 until 225 -> 180
              else -> 270
            }
            cameraViewModel.updateDeviceOrientation(snapped)
          }
        }
        if (listener.canDetectOrientation()) listener.enable()
        onDispose { listener.disable() }
      }

      TucamTheme(themeMode = uiState.settings.themeMode) {
        CameraScreen(viewModel = cameraViewModel)
      }
    }
  }
}
