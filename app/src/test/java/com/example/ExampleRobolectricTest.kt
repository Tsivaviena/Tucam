package com.example

import android.content.Context
import android.graphics.ImageFormat
import android.util.Size
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import com.example.camera.diagnostics.HalLogInspector
import com.example.camera.engine.CameraCharacteristicsHelper
import com.example.camera.model.CameraMode
import com.example.camera.model.CameraUiState
import com.example.camera.model.ProOutputFormat
import com.example.camera.model.SensorCapabilities
import com.example.camera.model.TucanaLens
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
  fun `hal log inspector formats crash reports with live camera snapshot and events`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    HalLogInspector.init(context)
    HalLogInspector.updateSnapshot {
      it.copy(activeCameraId = "5", mode = "PHOTO", lens = "5(id=5)", zoomRatio = 5.0f, sessionState = "OPENED")
    }
    HalLogInspector.logEvent("TEST_TAG", "Simulated lens probe id=5")

    val report = HalLogInspector.buildCrashReport(
      Thread.currentThread(),
      IllegalStateException("Simulated HAL error on sensor 5"),
    )
    assertTrue(report.contains("TUCAM FATAL CRASH REPORT"))
    assertTrue(report.contains("id=5"))
    assertTrue(report.contains("Simulated HAL error on sensor 5"))
    assertTrue(report.contains("Simulated lens probe id=5"))
  }

  @Test
  fun `108mp 4-tier cascade uses 27MP YUV SuperRes burst when HAL blocks 12032x9024`() {
    val stdJpeg = listOf(Size(4032, 3024), Size(4000, 3000))
    val hiJpeg = listOf(Size(6016, 4512))
    val stdYuv = listOf(Size(6016, 4512), Size(4032, 3024))
    val hiYuv = listOf(Size(12032, 9024))

    val tier0 = CameraCharacteristicsHelper.select108MpPlanFromPools(
      stdJpeg, hiJpeg, stdYuv, hiYuv, hasQcfa108 = true, tier = 0,
    )
    val tier1 = CameraCharacteristicsHelper.select108MpPlanFromPools(
      stdJpeg, hiJpeg, stdYuv, hiYuv, hasQcfa108 = true, tier = 1,
    )
    val tier2 = CameraCharacteristicsHelper.select108MpPlanFromPools(
      stdJpeg, hiJpeg, stdYuv, hiYuv, hasQcfa108 = true, tier = 2,
    )
    val tier3 = CameraCharacteristicsHelper.select108MpPlanFromPools(
      stdJpeg, hiJpeg, stdYuv, hiYuv, hasQcfa108 = true, tier = 3,
    )

    assertEquals(12032, tier0.size.width)
    assertEquals(9024, tier0.size.height)
    assertEquals(ImageFormat.JPEG, tier0.imageFormat)
    assertTrue(tier0.useQcfaSession)
    assertFalse(tier0.useSuperResBurst)

    assertEquals(12032, tier1.size.width)
    assertEquals(9024, tier1.size.height)
    assertEquals(ImageFormat.YUV_420_888, tier1.imageFormat)
    assertTrue(tier1.useQcfaSession)
    assertFalse(tier1.useSuperResBurst)

    assertEquals(6016, tier2.size.width)
    assertEquals(4512, tier2.size.height)
    assertEquals(ImageFormat.YUV_420_888, tier2.imageFormat)
    assertFalse(tier2.useQcfaSession)
    assertTrue(tier2.useSuperResBurst)
    assertEquals("108 MP · Kotlin (12032×9024)", CameraCharacteristicsHelper.format108MpPlanLabel(tier2))

    assertEquals(4032, tier3.size.width)
    assertEquals(3024, tier3.size.height)
    assertEquals(ImageFormat.JPEG, tier3.imageFormat)
    assertFalse(tier3.useQcfaSession)
    assertFalse(tier3.useSuperResBurst)
  }

  @Test
  fun `computeCropRegion scales active array proportionally for 2x and 5x zoom`() {
    val active = android.graphics.Rect(0, 0, 6016, 4512)
    val crop2x = CameraCharacteristicsHelper.computeCropRegion(active, 2.0f)
    val crop5x = CameraCharacteristicsHelper.computeCropRegion(active, 5.0f)
    assertEquals(3008, crop2x.width())
    assertEquals(2256, crop2x.height())
    assertEquals(1202, crop5x.width())
    assertEquals(902, crop5x.height())
  }

  @Test
  fun `computeUiZoomBounds unlocks bidirectional 0_6x to 50x across physical rear lenses`() {
    val baseCaps = SensorCapabilities(
      zoomRange = 1.0f..10.0f,
      availableIds = listOf("0", "1", "2", "3", "4", "5", "6"),
    )

    val tele5xBounds = CameraCharacteristicsHelper.computeUiZoomBounds("5", baseCaps.copy(activeCameraId = "5"))
    assertEquals(0.6f, tele5xBounds.start, 0.001f)
    assertEquals(50.0f, tele5xBounds.endInclusive, 0.001f)

    val tele2xBounds = CameraCharacteristicsHelper.computeUiZoomBounds("2", baseCaps.copy(activeCameraId = "2"))
    assertEquals(0.6f, tele2xBounds.start, 0.001f)
    assertEquals(50.0f, tele2xBounds.endInclusive, 0.001f)

    val mainBounds = CameraCharacteristicsHelper.computeUiZoomBounds("0", baseCaps.copy(activeCameraId = "0"))
    assertEquals(0.6f, mainBounds.start, 0.001f)
    assertEquals(50.0f, mainBounds.endInclusive, 0.001f)
  }

  @Test
  fun `resolveTargetCameraId routes directly to physical sensors without ID 10 SAT`() {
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

    CameraCharacteristicsHelper.clearBlockedCache()

    assertEquals("3", CameraCharacteristicsHelper.resolveTargetCameraId(cm, CameraMode.PHOTO, TucanaLens.ULTRA_WIDE))
    assertEquals("0", CameraCharacteristicsHelper.resolveTargetCameraId(cm, CameraMode.PHOTO, TucanaLens.MAIN))
    assertEquals("2", CameraCharacteristicsHelper.resolveTargetCameraId(cm, CameraMode.PHOTO, TucanaLens.TELE_2X))
    assertEquals("5", CameraCharacteristicsHelper.resolveTargetCameraId(cm, CameraMode.PHOTO, TucanaLens.TELE_5X))
    assertEquals("5", CameraCharacteristicsHelper.resolveTargetCameraId(cm, CameraMode.VIDEO, TucanaLens.TELE_5X))
    assertEquals("4", CameraCharacteristicsHelper.resolveTargetCameraId(cm, CameraMode.MACRO, TucanaLens.MAIN))
    assertEquals("0", CameraCharacteristicsHelper.resolveTargetCameraId(cm, CameraMode.MP_108, TucanaLens.MAIN))
    assertEquals("1", CameraCharacteristicsHelper.resolveTargetCameraId(cm, CameraMode.PHOTO, TucanaLens.SELFIE))
    assertEquals("0", CameraCharacteristicsHelper.resolveTargetCameraId(cm, CameraMode.PORTRAIT, TucanaLens.MAIN))
    assertEquals("2", CameraCharacteristicsHelper.resolveTargetCameraId(cm, CameraMode.PORTRAIT, TucanaLens.TELE_2X))
    assertEquals("1", CameraCharacteristicsHelper.resolveTargetCameraId(cm, CameraMode.PORTRAIT, TucanaLens.SELFIE))
    assertFalse("6" in CameraCharacteristicsHelper.discoverReachableIds(cm))
  }

  @Test
  fun `xiaomi vendor tags never report unsupported keys as supported`() {
    val chars = org.robolectric.shadows.ShadowCameraCharacteristics.newCameraCharacteristics()
    assertFalse(
      com.example.camera.vendor.XiaomiVendorTags.isSupported(
        chars,
        com.example.camera.vendor.XiaomiVendorTags.HDR_ENABLED,
      )
    )
    assertFalse(
      com.example.camera.vendor.XiaomiVendorTags.isSupported(
        chars,
        com.example.camera.vendor.XiaomiVendorTags.SUPERNIGHT_ENABLED,
      )
    )
  }

  @Test
  fun `hal log inspector updates live preview snippet and exports text to temp uri`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    HalLogInspector.init(context)
    HalLogInspector.logEvent("VERIFY_5X", "Probe sensor 5 clean request")
    val snippet = HalLogInspector.status.value.previewSnippet
    assertTrue(snippet.contains("Probe sensor 5 clean request"))

    val exportFile = java.io.File(context.cacheDir, "test_export_hal.txt")
    val exportUri = android.net.Uri.fromFile(exportFile)
    val ok = HalLogInspector.exportLogToUri(context, exportUri)
    assertTrue(ok)
    assertTrue(exportFile.exists())
    val exportedText = exportFile.readText()
    assertTrue(exportedText.contains("Probe sensor 5 clean request"))
    exportFile.delete()
  }

  @Test
  fun `resolveTargetCameraId routes 5x to logical 50x SAT ID 11 when present and falls back cleanly`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val cm = context.getSystemService(Context.CAMERA_SERVICE) as android.hardware.camera2.CameraManager
    val shadowCm = org.robolectric.Shadows.shadowOf(cm)
    listOf("0", "1", "2", "3", "4", "5", "11").forEach { id ->
      val chars = org.robolectric.shadows.ShadowCameraCharacteristics.newCameraCharacteristics()
      val shadowChars = org.robolectric.Shadows.shadowOf(chars)
      shadowChars.set(
        android.hardware.camera2.CameraCharacteristics.LENS_FACING,
        if (id == "1") android.hardware.camera2.CameraCharacteristics.LENS_FACING_FRONT
        else android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK,
      )
      if (id == "11") {
        shadowChars.set(
          android.hardware.camera2.CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM,
          50.0f,
        )
      }
      shadowCm.addCamera(id, chars)
    }

    CameraCharacteristicsHelper.clearBlockedCache()
    assertEquals("11", CameraCharacteristicsHelper.resolveTargetCameraId(cm, CameraMode.PHOTO, TucanaLens.TELE_5X))

    // Without Xiaomi vendor SAT keys on custom ROMs, blocking ID 11 must guard standalone ID 5
    // and route safely to ID 2 (5x hybrid) to protect camerahalserver from wedging.
    CameraCharacteristicsHelper.markCameraBlocked("11")
    assertEquals("2", CameraCharacteristicsHelper.resolveTargetCameraId(cm, CameraMode.PHOTO, TucanaLens.TELE_5X))

    CameraCharacteristicsHelper.markCameraBlocked("2")
    assertEquals("0", CameraCharacteristicsHelper.resolveTargetCameraId(cm, CameraMode.PHOTO, TucanaLens.TELE_5X))
    CameraCharacteristicsHelper.clearBlockedCache()
  }

  @Test
  fun `hal log inspector startup storage prompt clears when SAF tree uri is saved`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    context.getSharedPreferences("tucam_log_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    org.robolectric.shadows.ShadowEnvironment.setExternalStorageState(android.os.Environment.MEDIA_UNMOUNTED)
    try {
      // Even when /sdcard/CAMERA/LOG isn't directly writable, make sure prompt triggers until SAF tree is saved
      assertFalse(HalLogInspector.hasPersistedTreeUri(context))
      val treeUri = android.net.Uri.parse("content://com.android.externalstorage.documents/tree/primary%3ACAMERA%2FLOG")
      assertTrue(HalLogInspector.saveLogTreeUri(context, treeUri))
      assertTrue(HalLogInspector.hasPersistedTreeUri(context))
      assertTrue(HalLogInspector.hasDirectOrTreeAccess(context))
      assertFalse(HalLogInspector.isStartupStoragePromptNeeded(context))
    } finally {
      org.robolectric.shadows.ShadowEnvironment.setExternalStorageState(android.os.Environment.MEDIA_MOUNTED)
    }
  }

  @Test
  fun `pure kotlin portrait segmentation generates subject matte without native so libraries`() {
    val bitmap = android.graphics.Bitmap.createBitmap(128, 128, android.graphics.Bitmap.Config.ARGB_8888)
    bitmap.eraseColor(android.graphics.Color.rgb(40, 80, 120))
    for (y in 36..92) {
      for (x in 44..84) {
        bitmap.setPixel(x, y, android.graphics.Color.rgb(218, 172, 148))
      }
    }
    val processor = com.example.camera.portrait.PortraitSegmentationProcessor()
    val mask = processor.segmentStillBitmap(bitmap)
    processor.close()
    bitmap.recycle()

    assertNotNull(mask)
    val m = mask!!
    assertTrue(m.width >= 64 && m.height >= 64)
    val centerConf = m.confidence[(m.height / 2) * m.width + (m.width / 2)]
    val cornerConf = m.confidence[0]
    assertTrue("Center foreground confidence ($centerConf) should exceed background corner ($cornerConf)", centerConf > cornerConf)
  }

  @Test
  fun `hal log inspector uses single unified diagnostics file name`() {
    assertEquals("tucam_diagnostics.log", HalLogInspector.UNIFIED_LOG_FILE_NAME)
    assertEquals("tucam_diagnostics.txt", HalLogInspector.getSuggestedExportFileName())
  }

  @Test
  fun `hal log inspector concurrent multi-thread formatting and crash report never throw`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    HalLogInspector.installCrashHandler()
    HalLogInspector.init(context)

    val errors = java.util.concurrent.CopyOnWriteArrayList<Throwable>()
    val threads = (0 until 6).map { workerIdx ->
      Thread {
        runCatching {
          repeat(30) { i ->
            HalLogInspector.recordSensorStatus((workerIdx % 6).toString(), "STEP_$i")
            HalLogInspector.logEvent("STRESS_$workerIdx", "Concurrent entry $i")
          }
        }.onFailure { errors.add(it) }
      }.apply { start() }
    }
    threads.forEach { it.join(3000L) }
    assertTrue("Expected zero concurrent logging errors, got: $errors", errors.isEmpty())

    val report = HalLogInspector.buildCrashReport(
      Thread.currentThread(),
      RuntimeException("Post-stress verification"),
    )
    assertTrue(report.contains("Post-stress verification"))
  }

  @org.junit.Rule
  @JvmField
  val composeRule = androidx.compose.ui.test.junit4.createEmptyComposeRule()

  @Test
  fun `main activity with granted camera permission composes 6 lens capsule without crash`() {
    val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    org.robolectric.Shadows.shadowOf(app).grantPermissions(
      android.Manifest.permission.CAMERA,
      android.Manifest.permission.RECORD_AUDIO,
    )
    val cm = app.getSystemService(Context.CAMERA_SERVICE) as android.hardware.camera2.CameraManager
    val shadowCm = org.robolectric.Shadows.shadowOf(cm)
    listOf("0", "1", "2", "3", "4", "5", "11").forEach { id ->
      val chars = org.robolectric.shadows.ShadowCameraCharacteristics.newCameraCharacteristics()
      org.robolectric.Shadows.shadowOf(chars).set(
        android.hardware.camera2.CameraCharacteristics.LENS_FACING,
        if (id == "1") android.hardware.camera2.CameraCharacteristics.LENS_FACING_FRONT
        else android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK,
      )
      shadowCm.addCamera(id, chars)
    }

    androidx.test.core.app.ActivityScenario.launch(MainActivity::class.java).use {
      composeRule.waitForIdle()
      importCheckAndAssertTags()
    }
  }

  private fun importCheckAndAssertTags() {
    listOf(
      "lens_selector_capsule",
      "lens_pill_4",
      "lens_pill_3",
      "lens_pill_0",
      "lens_pill_2",
      "lens_pill_5",
      "lens_pill_1",
    ).forEach { tag ->
      composeRule.onNodeWithTag(tag).assertExists()
    }
  }
}
