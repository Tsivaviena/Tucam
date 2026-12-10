#include <jni.h>
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <vector>

namespace {

inline uint8_t clampU8(int v) {
    return static_cast<uint8_t>(v < 0 ? 0 : (v > 255 ? 255 : v));
}

} // namespace

extern "C" JNIEXPORT jboolean JNICALL
Java_com_example_camera_turbo_TucanaNativeSuite_nativeEnhanceTeleNv21(
    JNIEnv* env,
    jclass /* clazz */,
    jbyteArray nv21Array,
    jint width,
    jint height,
    jfloat zoomFactor
) {
    if (!nv21Array || width < 16 || height < 16) return JNI_FALSE;
    const size_t ySize = static_cast<size_t>(width) * static_cast<size_t>(height);
    const size_t expected = ySize + ySize / 2;
    if (static_cast<size_t>(env->GetArrayLength(nv21Array)) < expected) return JNI_FALSE;

    jbyte* raw = env->GetByteArrayElements(nv21Array, nullptr);
    if (!raw) return JNI_FALSE;
    auto* nv21 = reinterpret_cast<uint8_t*>(raw);

    // Adaptive edge-aware micro-contrast & unsharp mask for 2x/5x/10x+ tele optics
    const float amount = std::max(0.18f, std::min(0.68f, 0.24f + (static_cast<float>(zoomFactor) - 2.0f) * 0.04f));
    const int threshold = 4;

    std::vector<uint8_t> prevRow(static_cast<size_t>(width));
    std::vector<uint8_t> currRow(static_cast<size_t>(width));
    std::vector<uint8_t> nextRow(static_cast<size_t>(width));
    std::copy_n(nv21, static_cast<size_t>(width), prevRow.data());
    std::copy_n(nv21 + width, static_cast<size_t>(width), currRow.data());

    for (int y = 1; y < height - 1; ++y) {
        const size_t rowOff = static_cast<size_t>(y) * static_cast<size_t>(width);
        std::copy_n(nv21 + rowOff + width, static_cast<size_t>(width), nextRow.data());
        uint8_t* dst = nv21 + rowOff;

        for (int x = 1; x < width - 1; ++x) {
            const int c = static_cast<int>(currRow[x]);
            const int blur = (static_cast<int>(prevRow[x - 1]) + 2 * prevRow[x] + prevRow[x + 1] +
                              2 * currRow[x - 1] + 4 * c + 2 * currRow[x + 1] +
                              nextRow[x - 1] + 2 * nextRow[x] + nextRow[x + 1] + 8) >> 4;
            const int detail = c - blur;
            if (std::abs(detail) > threshold) {
                const int boosted = c + static_cast<int>(static_cast<float>(detail) * amount);
                dst[x] = clampU8(boosted);
            }
        }

        prevRow.swap(currRow);
        currRow.swap(nextRow);
    }

    // Mild 3-tap horizontal chroma fringe reduction on VU plane at tele magnification
    const int halfH = height / 2;
    const int halfW = width / 2;
    uint8_t* uv = nv21 + ySize;
    std::vector<uint8_t> uvCopy(static_cast<size_t>(width));

    for (int r = 0; r < halfH; ++r) {
        uint8_t* row = uv + static_cast<size_t>(r) * static_cast<size_t>(width);
        std::copy_n(row, static_cast<size_t>(width), uvCopy.data());
        for (int c = 1; c < halfW - 1; ++c) {
            const int idx = c * 2;
            row[idx]     = static_cast<uint8_t>((uvCopy[idx - 2] + 2 * uvCopy[idx] + uvCopy[idx + 2] + 2) >> 2);
            row[idx + 1] = static_cast<uint8_t>((uvCopy[idx - 1] + 2 * uvCopy[idx + 1] + uvCopy[idx + 3] + 2) >> 2);
        }
    }

    env->ReleaseByteArrayElements(nv21Array, raw, 0);
    return JNI_TRUE;
}
