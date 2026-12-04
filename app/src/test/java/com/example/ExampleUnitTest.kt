package com.example

import com.example.camera.model.AspectRatioOption
import com.example.camera.model.CameraMode
import com.example.camera.model.CameraUiState
import com.example.camera.model.ProOutputFormat
import com.example.camera.model.SensorCapabilities
import com.example.camera.model.TucanaLens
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
}
