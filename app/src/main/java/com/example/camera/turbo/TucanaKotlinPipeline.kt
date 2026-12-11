package com.example.camera.turbo

import com.example.camera.model.TucanaLens

/**
 * Pure-Kotlin lens selection state machine with hysteresis for smooth transitions
 * across 0.6x (ID 3), 1x (ID 0), 2x (ID 2), and 5x (ID 5) on Xiaomi Mi Note 10 (tucana).
 */
object TucanaKotlinPipeline {

  fun selectPhysicalLensForZoom(
    zoomRatio: Float,
    currentLens: TucanaLens,
    hasUw: Boolean,
    has2x: Boolean,
    has5x: Boolean,
  ): TucanaLens {
    if (hasUw) {
      if (currentLens == TucanaLens.ULTRA_WIDE) {
        if (zoomRatio < 1.04f) return TucanaLens.ULTRA_WIDE
      } else if (zoomRatio < 0.96f) {
        return TucanaLens.ULTRA_WIDE
      }
    }

    if (has5x) {
      if (currentLens == TucanaLens.TELE_5X) {
        if (zoomRatio >= 4.72f) return TucanaLens.TELE_5X
      } else if (zoomRatio >= 4.92f) {
        return TucanaLens.TELE_5X
      }
    }

    if (has2x) {
      if (currentLens == TucanaLens.TELE_2X) {
        if (zoomRatio >= 1.90f && (!has5x || zoomRatio < 4.92f)) return TucanaLens.TELE_2X
      } else if (zoomRatio >= 1.96f && (!has5x || zoomRatio < 4.92f)) {
        return TucanaLens.TELE_2X
      }
    }

    return TucanaLens.MAIN
  }
}
