package com.example

import com.example.camera.model.AspectRatioOption
import com.example.camera.model.CameraMode
import com.example.camera.model.CameraUiState
import com.example.camera.model.ProOutputFormat
import com.example.camera.model.SensorCapabilities
import com.example.camera.model.TucanaLens
import com.example.camera.turbo.TucanaNativeSuite
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {
  @Test
  fun rawCaptureIsBlockedOn2xAnd5xSensors() {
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
  fun lensDefaultZoomAndPhysicalIdsMatchTucanaMapping() {
    assertEquals("3", TucanaLens.ULTRA_WIDE.physicalId)
    assertEquals(0.6f, TucanaLens.ULTRA_WIDE.defaultZoomRatio, 0.001f)
    assertEquals("0", TucanaLens.MAIN.physicalId)
    assertEquals(1.0f, TucanaLens.MAIN.defaultZoomRatio, 0.001f)
    assertEquals("2", TucanaLens.TELE_2X.physicalId)
    assertEquals(2.0f, TucanaLens.TELE_2X.defaultZoomRatio, 0.001f)
    assertEquals("5", TucanaLens.TELE_5X.physicalId)
    assertEquals(5.0f, TucanaLens.TELE_5X.defaultZoomRatio, 0.001f)
    assertEquals("4", TucanaLens.MACRO.physicalId)
    assertEquals("1", TucanaLens.SELFIE.physicalId)
  }

  @Test
  fun aspectRatioOptionsDefineExpectedViewfinderRatios() {
    assertEquals(3f / 4f, AspectRatioOption.RATIO_4_3.ratioValue!!, 0.001f)
    assertEquals(9f / 16f, AspectRatioOption.RATIO_16_9.ratioValue!!, 0.001f)
    assertNull(AspectRatioOption.FULL_SCREEN.ratioValue)
  }

  @Test
  fun blockedCameraIdsCacheNeverBlocksMainOrSelfie() {
    com.example.camera.engine.CameraCharacteristicsHelper.clearBlockedCache()
    com.example.camera.engine.CameraCharacteristicsHelper.markCameraBlocked("0")
    com.example.camera.engine.CameraCharacteristicsHelper.markCameraBlocked("1")
    com.example.camera.engine.CameraCharacteristicsHelper.markCameraBlocked("5")
    assertFalse(com.example.camera.engine.CameraCharacteristicsHelper.isCameraBlocked("0"))
    assertFalse(com.example.camera.engine.CameraCharacteristicsHelper.isCameraBlocked("1"))
    assertTrue(com.example.camera.engine.CameraCharacteristicsHelper.isCameraBlocked("5"))
    com.example.camera.engine.CameraCharacteristicsHelper.clearBlockedCache()
    assertFalse(com.example.camera.engine.CameraCharacteristicsHelper.isCameraBlocked("5"))
  }

  @Test
  fun systemThemeIsDefaultAndPortraitBokehHasValidBounds() {
    val settings = com.example.camera.model.AppSettings()
    assertEquals(com.example.camera.model.AppThemeMode.SYSTEM, settings.themeMode)

    val bokeh = com.example.camera.model.PortraitBokehConfig()
    assertEquals(2.0f, bokeh.fNumber, 0.001f)
    assertTrue(bokeh.subjectCenterX in 0f..1f)
    assertTrue(bokeh.subjectCenterY in 0f..1f)
  }

  @Test
  fun computeUiZoomBoundsAreBidirectionalAcrossAllPhysicalRearSensors() {
    val helper = com.example.camera.engine.CameraCharacteristicsHelper
    val baseCaps = SensorCapabilities(
      zoomRange = 1.0f..10.0f,
      availableIds = listOf("0", "1", "2", "3", "4", "5", "6"),
    )

    listOf("3", "0", "2", "5", "6").forEach { camId ->
      val bounds = helper.computeUiZoomBounds(camId, baseCaps.copy(activeCameraId = camId))
      assertEquals(0.6f, bounds.start, 0.001f)
      assertEquals(50.0f, bounds.endInclusive, 0.001f)
    }

    val mainIsolated = helper.computeUiZoomBounds(
      "0",
      SensorCapabilities(activeCameraId = "0", zoomRange = 1.0f..10.0f, availableIds = listOf("0", "1")),
    )
    assertEquals(1.0f, mainIsolated.start, 0.001f)
    assertEquals(10.0f, mainIsolated.endInclusive, 0.001f)
  }

  @Test
  fun nativeSuiteDeclares10EnginesAndPhysicalZoomHysteresisWorks() {
    assertEquals(10, TucanaNativeSuite.totalCount)
    assertEquals(10, TucanaNativeSuite.ALL_ENGINE_NAMES.distinct().size)

    assertEquals(
      TucanaLens.ULTRA_WIDE,
      TucanaNativeSuite.selectPhysicalLensForZoom(0.6f, TucanaLens.MAIN, hasUw = true, has2x = true, has5x = true),
    )
    // Hysteresis keeps ULTRA_WIDE up to 1.03x when already on ULTRA_WIDE
    assertEquals(
      TucanaLens.ULTRA_WIDE,
      TucanaNativeSuite.selectPhysicalLensForZoom(1.01f, TucanaLens.ULTRA_WIDE, hasUw = true, has2x = true, has5x = true),
    )
    assertEquals(
      TucanaLens.MAIN,
      TucanaNativeSuite.selectPhysicalLensForZoom(1.05f, TucanaLens.ULTRA_WIDE, hasUw = true, has2x = true, has5x = true),
    )
    assertEquals(
      TucanaLens.TELE_2X,
      TucanaNativeSuite.selectPhysicalLensForZoom(2.0f, TucanaLens.MAIN, hasUw = true, has2x = true, has5x = true),
    )
    assertEquals(
      TucanaLens.TELE_5X,
      TucanaNativeSuite.selectPhysicalLensForZoom(5.0f, TucanaLens.TELE_2X, hasUw = true, has2x = true, has5x = true),
    )
    assertEquals(
      TucanaLens.TELE_5X,
      TucanaNativeSuite.selectPhysicalLensForZoom(4.8f, TucanaLens.TELE_5X, hasUw = true, has2x = true, has5x = true),
    )
    assertEquals(
      TucanaLens.TELE_2X,
      TucanaNativeSuite.selectPhysicalLensForZoom(4.6f, TucanaLens.TELE_5X, hasUw = true, has2x = true, has5x = true),
    )
  }

  @Test
  fun miuiModesInclude108MpAndMacroAndCleanRawLabel() {
    assertEquals(
      listOf(
        CameraMode.PRO,
        CameraMode.VIDEO,
        CameraMode.PHOTO,
        CameraMode.PORTRAIT,
        CameraMode.NIGHT,
        CameraMode.MP_108,
        CameraMode.MACRO,
      ),
      CameraMode.entries,
    )
    assertEquals("RAW", ProOutputFormat.RAW_DNG.label)
    assertTrue(CameraUiState(mode = CameraMode.MP_108).is108MpActive)
    assertTrue(CameraUiState(mode = CameraMode.PHOTO, is108MpEnabled = true).is108MpActive)
    assertFalse(CameraUiState(mode = CameraMode.PHOTO, is108MpEnabled = false).is108MpActive)
  }

  @Test
  fun videoQualityOptionsMatchTucanaHalWithoutUnsupported4k60() {
    val entries = com.example.camera.model.VideoQualityOption.entries
    assertEquals(3, entries.size)
    assertEquals(1920, entries[0].width)
    assertEquals(30, entries[0].targetFps)
    assertEquals(1920, entries[1].width)
    assertEquals(60, entries[1].targetFps)
    assertEquals(3840, entries[2].width)
    assertEquals(30, entries[2].targetFps)
  }
}
