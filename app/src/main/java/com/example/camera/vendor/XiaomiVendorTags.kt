package com.example.camera.vendor

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.util.Log
import java.util.concurrent.ConcurrentHashMap

/**
 * Safe wrapper around Xiaomi Mi Note 10 (tucana) & QTI Camera2 Vendor Tags.
 * Strictly checks characteristics.availableCaptureRequestKeys before setting any vendor tag,
 * preventing HAL metadata rejections or freezes on AOSP/LineageOS CamX builds that do not
 * register proprietary MIUI keys for third-party or standard Camera2 clients.
 */
object XiaomiVendorTags {
  private const val TAG = "XiaomiVendorTags"

  const val SMOOTH_TRANSITION_ENABLED = "xiaomi.smoothTransition.enabled"
  const val SAT_IS_ZOOMING = "xiaomi.satIsZooming"
  const val MFNR_ENABLED = "xiaomi.mfnr.enabled"
  const val HDR_ENABLED = "xiaomi.hdr.enabled"
  const val HDR_CHECKER_ENABLED = "xiaomi.hdr.hdrChecker.enabled"
  const val SUPERNIGHT_ENABLED = "xiaomi.supernight.enabled"
  const val QUADCFA_ENABLED = "xiaomi.quadcfa.enabled"
  const val REMOSAIC_ENABLED = "xiaomi.remosaic.enabled"
  const val MACRO_MODE_ENABLED = "xiaomi.MacroMode.enabled"
  const val BOKEH_ENABLED = "xiaomi.bokeh.enabled"
  const val DISTORTION_APPLIED = "xiaomi.distortion.distortionLevelApplied"
  const val QTI_HISTOGRAM_ENABLE = "org.codeaurora.qcamera3.histogram.enable"

  private val supportedKeysPerCharacteristics = ConcurrentHashMap<Int, Map<String, CaptureRequest.Key<*>>>()

  @Suppress("UNCHECKED_CAST")
  fun setByte(
    builder: CaptureRequest.Builder,
    characteristics: CameraCharacteristics?,
    keyName: String,
    value: Byte,
  ): Boolean {
    if (characteristics == null) return false
    val keyMap = supportedKeysPerCharacteristics.getOrPut(System.identityHashCode(characteristics)) {
      characteristics.availableCaptureRequestKeys.associateBy { it.name }
    }
    val key = keyMap[keyName] as? CaptureRequest.Key<Byte> ?: return false
    return try {
      builder.set(key, value)
      true
    } catch (t: Throwable) {
      Log.d(TAG, "Vendor tag $keyName rejected on this HAL/mode: ${t.message}")
      false
    }
  }
}
