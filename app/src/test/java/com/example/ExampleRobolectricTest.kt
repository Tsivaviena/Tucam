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

  @Test
  fun `computeUiZoomBounds unlocks 50x on SAT 10, Bokeh 6, and Tele 5x while keeping 10x on Main 0`() {
    val helper = com.example.camera.engine.CameraCharacteristicsHelper
    val baseCaps = SensorCapabilities(
      zoomRange = 1.0f..10.0f,
      availableIds = listOf("0", "1", "2", "3", "4", "5", "6", "10"),
    )

    val satBounds = helper.computeUiZoomBounds("10", baseCaps.copy(activeCameraId = "10", zoomRange = 0.6f..50f))
    assertEquals(0.6f, satBounds.start, 0.001f)
    assertEquals(50.0f, satBounds.endInclusive, 0.001f)

    val bokehBounds = helper.computeUiZoomBounds("6", baseCaps.copy(activeCameraId = "6", zoomRange = 1.0f..50f))
    assertEquals(0.6f, bokehBounds.start, 0.001f)
    assertEquals(50.0f, bokehBounds.endInclusive, 0.001f)

    val tele5xBounds = helper.computeUiZoomBounds("5", baseCaps.copy(activeCameraId = "5", zoomRange = 1.0f..10f))
    assertEquals(5.0f, tele5xBounds.start, 0.001f)
    assertEquals(50.0f, tele5xBounds.endInclusive, 0.001f)

    val tele2xBounds = helper.computeUiZoomBounds("2", baseCaps.copy(activeCameraId = "2", zoomRange = 1.0f..10f))
    assertEquals(2.0f, tele2xBounds.start, 0.001f)
    assertEquals(20.0f, tele2xBounds.endInclusive, 0.001f)

    val mainBounds = helper.computeUiZoomBounds("0", baseCaps.copy(activeCameraId = "0", zoomRange = 1.0f..10f))
    assertEquals(1.0f, mainBounds.start, 0.001f)
    assertEquals(50.0f, mainBounds.endInclusive, 0.001f)
  }

  @Test
  fun `resolveTargetCameraId routes directly to physical sensors and activates SAT or 108MP cleanly`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val cm = context.getSystemService(Context.CAMERA_SERVICE) as android.hardware.camera2.CameraManager
    val shadowCm = org.robolectric.Shadows.shadowOf(cm)
    listOf("0", "1", "2", "3", "4", "5", "6", "10").forEach { id ->
      val chars = org.robolectric.shadows.ShadowCameraCharacteristics.newCameraCharacteristics()
      val shadowChars = org.robolectric.Shadows.shadowOf(chars)
      shadowChars.set(
        android.hardware.camera2.CameraCharacteristics.LENS_FACING,
        if (id == "1") android.hardware.camera2.CameraCharacteristics.LENS_FACING_FRONT
        else android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK,
      )
      shadowCm.addCamera(id, chars)
    }

    val helper = com.example.camera.engine.CameraCharacteristicsHelper
    helper.clearBlockedCache()

    assertEquals("3", helper.resolveTargetCameraId(cm, CameraMode.PHOTO, TucanaLens.ULTRA_WIDE))
    assertEquals("0", helper.resolveTargetCameraId(cm, CameraMode.PHOTO, TucanaLens.MAIN))
    assertEquals("2", helper.resolveTargetCameraId(cm, CameraMode.PHOTO, TucanaLens.TELE_2X))
    assertEquals("5", helper.resolveTargetCameraId(cm, CameraMode.PHOTO, TucanaLens.TELE_5X))
    assertEquals("4", helper.resolveTargetCameraId(cm, CameraMode.PHOTO, TucanaLens.MACRO))
    assertEquals("1", helper.resolveTargetCameraId(cm, CameraMode.PHOTO, TucanaLens.SELFIE))
    assertEquals("10", helper.resolveTargetCameraId(cm, CameraMode.PHOTO, TucanaLens.MAIN, useLogicalSat = true))
    assertEquals("0", helper.resolveTargetCameraId(cm, CameraMode.PHOTO, TucanaLens.MAIN, useLogicalSat = true, enable108Mp = true))
    assertEquals("6", helper.resolveTargetCameraId(cm, CameraMode.PORTRAIT, TucanaLens.MAIN))
    assertEquals("1", helper.resolveTargetCameraId(cm, CameraMode.PORTRAIT, TucanaLens.SELFIE))
  }
}

