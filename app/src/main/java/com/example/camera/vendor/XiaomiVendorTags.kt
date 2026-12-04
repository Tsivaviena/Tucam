package com.example.camera.vendor

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.os.Build
import android.util.Log
import java.util.concurrent.ConcurrentHashMap

/**
 * Safe wrapper around Xiaomi Mi Note 10 (tucana) & QTI Camera2 Vendor Tags.
 * Uses characteristics.availableCaptureRequestKeys first, with safe Xiaomi HAL key lookup
 * fallback (cached rejection blacklist so unsupported tags are only attempted once).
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
  const val SUPERPORTRAIT_ENABLED = "xiaomi.superportrait.enabled"
  const val PORTRAIT_LIGHTING = "xiaomi.portrait.lighting"
  const val SUPER_RESOLUTION_ENABLED = "xiaomi.superResolution.enabled"
  const val DISTORTION_APPLIED = "xiaomi.distortion.distortionLevelApplied"
  const val QTI_HISTOGRAM_ENABLE = "org.codeaurora.qcamera3.histogram.enable"

  private val supportedKeysPerCharacteristics = ConcurrentHashMap<Int, Map<String, CaptureRequest.Key<*>>>()
  private val rejectedTagNames = ConcurrentHashMap.newKeySet<String>()

  private fun isXiaomiVendorHal(): Boolean =
    Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true) ||
      Build.DEVICE.equals("tucana", ignoreCase = true)

  @Suppress("UNCHECKED_CAST")
  fun setByte(
    builder: CaptureRequest.Builder,
    characteristics: CameraCharacteristics?,
    keyName: String,
    value: Byte,
  ): Boolean {
    if (characteristics == null || rejectedTagNames.contains(keyName)) return false
    val keyMap = supportedKeysPerCharacteristics.getOrPut(System.identityHashCode(characteristics)) {
      characteristics.availableCaptureRequestKeys.associateBy { it.name }
    }
    val key = (keyMap[keyName] as? CaptureRequest.Key<Byte>)
      ?: if (isXiaomiVendorHal()) {
        runCatching { CaptureRequest.Key(keyName, Byte::class.java) }.getOrNull()
      } else {
        null
      }
      ?: return false

    return try {
      builder.set(key, value)
      true
    } catch (t: Throwable) {
      rejectedTagNames.add(keyName)
      Log.d(TAG, "Vendor tag $keyName rejected on this HAL/mode: ${t.message}")
      false
    }
  }

  @Suppress("UNCHECKED_CAST")
  fun setInt(
    builder: CaptureRequest.Builder,
    characteristics: CameraCharacteristics?,
    keyName: String,
    value: Int,
  ): Boolean {
    if (characteristics == null || rejectedTagNames.contains(keyName)) return false
    val keyMap = supportedKeysPerCharacteristics.getOrPut(System.identityHashCode(characteristics)) {
      characteristics.availableCaptureRequestKeys.associateBy { it.name }
    }
    val key = (keyMap[keyName] as? CaptureRequest.Key<Int>)
      ?: if (isXiaomiVendorHal()) {
        runCatching { CaptureRequest.Key(keyName, Int::class.javaObjectType) }.getOrNull()
      } else {
        null
      }
      ?: return false

    return try {
      builder.set(key, value)
      true
    } catch (t: Throwable) {
      rejectedTagNames.add(keyName)
      Log.d(TAG, "Vendor int tag $keyName rejected on this HAL/mode: ${t.message}")
      false
    }
  }
}
