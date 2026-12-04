package com.example.camera.vendor

import android.annotation.SuppressLint
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.util.Log
import java.lang.reflect.Constructor
import java.util.concurrent.ConcurrentHashMap

/**
 * Safe wrapper around Xiaomi Mi Note 10 (tucana) & QTI Camera2 Vendor Tags.
 * Discovers keys from CameraCharacteristics first and falls back to guarded reflection
 * without ever crashing on non-Xiaomi devices or unprivileged user builds.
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

  private val cachedKeys = ConcurrentHashMap<String, CaptureRequest.Key<*>>()

  @Suppress("UNCHECKED_CAST")
  fun setByte(
    builder: CaptureRequest.Builder,
    characteristics: CameraCharacteristics?,
    keyName: String,
    value: Byte,
  ): Boolean {
    val key = resolveKey(characteristics, keyName, java.lang.Byte::class.java) as? CaptureRequest.Key<Byte>
      ?: return false
    return try {
      builder.set(key, value)
      true
    } catch (t: Throwable) {
      Log.d(TAG, "Vendor tag $keyName rejected on this HAL/mode: ${t.message}")
      false
    }
  }

  @Suppress("UNCHECKED_CAST")
  private fun <T> resolveKey(
    characteristics: CameraCharacteristics?,
    name: String,
    valueClass: Class<T>,
  ): CaptureRequest.Key<*>? {
    cachedKeys[name]?.let { return it }

    // 1. Prefer official keys exposed directly by the HAL
    val discovered = characteristics?.availableCaptureRequestKeys
      ?.firstOrNull { it.name == name }
    if (discovered != null) {
      cachedKeys[name] = discovered
      return discovered
    }

    // 2. Guarded reflective constructor for hidden vendor tags on custom AOSP ROMs
    val reflected = constructKeyReflectively(name, valueClass)
    if (reflected != null) {
      cachedKeys[name] = reflected
    }
    return reflected
  }

  @SuppressLint("PrivateApi", "DiscouragedPrivateApi")
  private fun <T> constructKeyReflectively(
    name: String,
    valueClass: Class<T>,
  ): CaptureRequest.Key<*>? {
    return try {
      val ctor: Constructor<CaptureRequest.Key<*>> =
        CaptureRequest.Key::class.java.getDeclaredConstructor(String::class.java, Class::class.java)
      ctor.isAccessible = true
      ctor.newInstance(name, valueClass)
    } catch (t: Throwable) {
      Log.d(TAG, "Unable to instantiate vendor key $name: ${t.message}")
      null
    }
  }
}
