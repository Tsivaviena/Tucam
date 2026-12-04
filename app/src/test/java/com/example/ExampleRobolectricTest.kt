package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.camera.model.CameraMode
import com.example.camera.model.CameraUiState
import com.example.camera.model.ProOutputFormat
import com.example.camera.model.SensorCapabilities
import com.example.camera.model.TucanaLens
import com.example.camera.turbo.TurboNativeBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `app name matches Tucam`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertEquals("Tucam", appName)
  }

  @Test
  fun `main activity launches cleanly without crash`() {
    val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
    val activity = controller.get()
    assertNotNull(activity)
  }

  @Test
  fun `raw capture is strictly blocked on 2x and 5x tele sensors`() {
    val caps = SensorCapabilities(hardwareSupportsRaw = true)
    val baseState = CameraUiState(
      mode = CameraMode.PRO,
      capabilities = caps,
      settings = com.example.camera.model.AppSettings(proOutputFormat = ProOutputFormat.RAW_AND_JPEG),
    )

    assertTrue(baseState.copy(selectedLens = TucanaLens.MAIN).isRawActiveForCurrentShot)
    assertTrue(baseState.copy(selectedLens = TucanaLens.ULTRA_WIDE).isRawActiveForCurrentShot)
    assertTrue(baseState.copy(selectedLens = TucanaLens.MACRO).isRawActiveForCurrentShot)
    assertFalse(baseState.copy(selectedLens = TucanaLens.TELE_2X).isRawActiveForCurrentShot)
    assertFalse(baseState.copy(selectedLens = TucanaLens.TELE_5X).isRawActiveForCurrentShot)
  }

  @Test
  fun `turbo native bridge initializes safely without external so`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val loaded = TurboNativeBridge.ensureInitialized(context)
    assertFalse(loaded)
  }
}
