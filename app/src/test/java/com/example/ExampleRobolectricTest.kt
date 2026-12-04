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

  @Test
  fun `108mp cascade tries 12032x9024 then 6016x4512 high-res then 4032x3024`() {
    val std = listOf(android.util.Size(4032, 3024), android.util.Size(4000, 3000))
    val hi = listOf(android.util.Size(6016, 4512))
    val helper = com.example.camera.engine.CameraCharacteristicsHelper
    val tier0 = helper.selectJpegSizeFromPools(
      std, hi, hasQcfa108 = true,
      aspectRatio = com.example.camera.model.AspectRatioOption.RATIO_4_3,
      is108Mp = true, highResTier = 0,
    )
    val tier1 = helper.selectJpegSizeFromPools(
      std, hi, hasQcfa108 = true,
      aspectRatio = com.example.camera.model.AspectRatioOption.RATIO_4_3,
      is108Mp = true, highResTier = 1,
    )
    val tier2 = helper.selectJpegSizeFromPools(
      std, hi, hasQcfa108 = true,
      aspectRatio = com.example.camera.model.AspectRatioOption.RATIO_4_3,
      is108Mp = true, highResTier = 2,
    )
    assertEquals(12032, tier0.width)
    assertEquals(9024, tier0.height)
    assertEquals(6016, tier1.width)
    assertEquals(4512, tier1.height)
    assertEquals(4032, tier2.width)
    assertEquals(3024, tier2.height)
  }

  @Test
  fun `computeCropRegion scales active array proportionally for 2x and 5x zoom`() {
    val active = android.graphics.Rect(0, 0, 6016, 4512)
    val crop2x = com.example.camera.engine.CameraCharacteristicsHelper.computeCropRegion(active, 2.0f)
    val crop5x = com.example.camera.engine.CameraCharacteristicsHelper.computeCropRegion(active, 5.0f)
    assertEquals(3008, crop2x.width())
    assertEquals(2256, crop2x.height())
    assertEquals(1202, crop5x.width())
    assertEquals(902, crop5x.height())
  }
}
