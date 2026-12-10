#include <jni.h>

namespace {
// Lens ordinals matching TucanaLens physical order:
// 0 = ULTRA_WIDE (ID 3, 0.6x)
// 1 = MAIN       (ID 0, 1.0x)
// 2 = TELE_2X    (ID 2, 2.0x)
// 3 = TELE_5X    (ID 5, 5.0x)
constexpr int LENS_UW = 0;
constexpr int LENS_MAIN = 1;
constexpr int LENS_2X = 2;
constexpr int LENS_5X = 3;
} // namespace

extern "C" JNIEXPORT jint JNICALL
Java_com_example_camera_turbo_TucanaNativeSuite_nativeSelectPhysicalLensForZoom(
    JNIEnv* /* env */,
    jclass /* clazz */,
    jfloat zoomRatio,
    jint currentLensOrdinal,
    jboolean hasUw,
    jboolean has2x,
    jboolean has5x
) {
    const float z = static_cast<float>(zoomRatio);
    const int cur = static_cast<int>(currentLensOrdinal);

    // Hysteresis thresholds prevent rapid physical sensor oscillation while dragging zoom
    if (hasUw) {
        if (cur == LENS_UW) {
            if (z < 1.04f) return LENS_UW;
        } else if (z < 0.96f) {
            return LENS_UW;
        }
    }

    if (has5x) {
        if (cur == LENS_5X) {
            if (z >= 4.72f) return LENS_5X;
        } else if (z >= 4.92f) {
            return LENS_5X;
        }
    }

    if (has2x) {
        if (cur == LENS_2X) {
            if (z >= 1.90f && (!has5x || z < 4.92f)) return LENS_2X;
        } else if (z >= 1.96f && (!has5x || z < 4.92f)) {
            return LENS_2X;
        }
    }

    return LENS_MAIN;
}
