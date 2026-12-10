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
Java_com_example_camera_turbo_TucanaNativeSuite_nativeProcessNightNv21(
    JNIEnv* env,
    jclass /* clazz */,
    jbyteArray nv21Array,
    jint width,
    jint height,
    jfloat strength
) {
    if (!nv21Array || width < 16 || height < 16) return JNI_FALSE;
    const size_t ySize = static_cast<size_t>(width) * static_cast<size_t>(height);
    const size_t expected = ySize + ySize / 2;
    if (static_cast<size_t>(env->GetArrayLength(nv21Array)) < expected) return JNI_FALSE;

    jbyte* raw = env->GetByteArrayElements(nv21Array, nullptr);
    if (!raw) return JNI_FALSE;
    auto* nv21 = reinterpret_cast<uint8_t*>(raw);

    const float s = std::max(0.0f, std::min(1.5f, static_cast<float>(strength)));

    // Build SuperNight shadow-lift + highlight roll-off LUT
    uint8_t lut[256];
    for (int i = 0; i < 256; ++i) {
        const float x = static_cast<float>(i) / 255.0f;
        const float shadowLift = std::pow(x, 0.84f);
        const float highlightProtect = x > 0.78f ? (x - (x - 0.78f) * 0.25f) : shadowLift;
        const float blended = x + (highlightProtect - x) * std::min(1.0f, s * 0.75f);
        lut[i] = clampU8(static_cast<int>(blended * 255.0f + 0.5f));
    }

    // Edge-preserving bilateral luma denoise + shadow lift
    std::vector<uint8_t> prevRow(static_cast<size_t>(width));
    std::vector<uint8_t> currRow(static_cast<size_t>(width));
    std::vector<uint8_t> nextRow(static_cast<size_t>(width));
    std::copy_n(nv21, static_cast<size_t>(width), prevRow.data());
    std::copy_n(nv21 + width, static_cast<size_t>(width), currRow.data());

    const int rangeTol = static_cast<int>(14.0f + s * 10.0f);
    for (int y = 1; y < height - 1; ++y) {
        const size_t rowOff = static_cast<size_t>(y) * static_cast<size_t>(width);
        std::copy_n(nv21 + rowOff + width, static_cast<size_t>(width), nextRow.data());
        uint8_t* dst = nv21 + rowOff;

        for (int x = 1; x < width - 1; ++x) {
            const int c = static_cast<int>(currRow[x]);
            const int samples[4] = {
                static_cast<int>(prevRow[x]),
                static_cast<int>(nextRow[x]),
                static_cast<int>(currRow[x - 1]),
                static_cast<int>(currRow[x + 1])
            };
            int sum = c * 2;
            int wSum = 2;
            for (int k = 0; k < 4; ++k) {
                if (std::abs(samples[k] - c) <= rangeTol) {
                    sum += samples[k];
                    wSum += 1;
                }
            }
            const int denoised = (sum + (wSum >> 1)) / wSum;
            dst[x] = lut[denoised & 0xFF];
        }
        dst[0] = lut[currRow[0]];
        dst[width - 1] = lut[currRow[width - 1]];

        prevRow.swap(currRow);
        currRow.swap(nextRow);
    }

    // Strong chroma noise smoothing in VU plane for clean low-light colors
    const int halfH = height / 2;
    const int halfW = width / 2;
    uint8_t* uv = nv21 + ySize;
    std::vector<uint8_t> uvPrev(static_cast<size_t>(width));
    std::vector<uint8_t> uvCurr(static_cast<size_t>(width));
    std::vector<uint8_t> uvNext(static_cast<size_t>(width));
    std::copy_n(uv, static_cast<size_t>(width), uvPrev.data());
    std::copy_n(uv + width, static_cast<size_t>(width), uvCurr.data());

    for (int r = 1; r < halfH - 1; ++r) {
        uint8_t* dst = uv + static_cast<size_t>(r) * static_cast<size_t>(width);
        std::copy_n(dst + width, static_cast<size_t>(width), uvNext.data());
        for (int c = 1; c < halfW - 1; ++c) {
            const int idx = c * 2;
            const int vc = uvCurr[idx];
            const int uc = uvCurr[idx + 1];
            const int vAvg = (vc * 2 + uvCurr[idx - 2] + uvCurr[idx + 2] + uvPrev[idx] + uvNext[idx] + 3) / 6;
            const int uAvg = (uc * 2 + uvCurr[idx - 1] + uvCurr[idx + 3] + uvPrev[idx + 1] + uvNext[idx + 1] + 3) / 6;
            if (std::abs(vAvg - vc) < 18) dst[idx] = static_cast<uint8_t>(vAvg);
            if (std::abs(uAvg - uc) < 18) dst[idx + 1] = static_cast<uint8_t>(uAvg);
        }
        uvPrev.swap(uvCurr);
        uvCurr.swap(uvNext);
    }

    env->ReleaseByteArrayElements(nv21Array, raw, 0);
    return JNI_TRUE;
}
