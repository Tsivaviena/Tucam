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
Java_com_example_camera_turbo_TucanaNativeSuite_nativeToneMapHdrNv21(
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

    const float s = std::max(0.0f, std::min(1.0f, static_cast<float>(strength)));

    // Compute downsampled luma map (64x64 grid) for halo-free local tone mapping
    constexpr int GRID = 64;
    std::vector<float> gridAvg(GRID * GRID, 128.0f);
    const int cellW = std::max(1, width / GRID);
    const int cellH = std::max(1, height / GRID);

    for (int gy = 0; gy < GRID; ++gy) {
        const int y0 = gy * cellH;
        const int y1 = std::min(height, y0 + cellH);
        for (int gx = 0; gx < GRID; ++gx) {
            const int x0 = gx * cellW;
            const int x1 = std::min(width, x0 + cellW);
            uint64_t sum = 0;
            uint32_t cnt = 0;
            for (int y = y0; y < y1; y += 4) {
                const uint8_t* row = nv21 + static_cast<size_t>(y) * static_cast<size_t>(width);
                for (int x = x0; x < x1; x += 4) {
                    sum += row[x];
                    cnt++;
                }
            }
            gridAvg[gy * GRID + gx] = cnt > 0 ? static_cast<float>(sum) / static_cast<float>(cnt) : 128.0f;
        }
    }

    // Smooth the 64x64 illumination map
    std::vector<float> gridSmooth(GRID * GRID, 128.0f);
    for (int gy = 0; gy < GRID; ++gy) {
        for (int gx = 0; gx < GRID; ++gx) {
            float acc = 0.0f;
            float wSum = 0.0f;
            for (int dy = -1; dy <= 1; ++dy) {
                const int yy = std::max(0, std::min(GRID - 1, gy + dy));
                for (int dx = -1; dx <= 1; ++dx) {
                    const int xx = std::max(0, std::min(GRID - 1, gx + dx));
                    const float w = (dx == 0 && dy == 0) ? 4.0f : 1.0f;
                    acc += gridAvg[yy * GRID + xx] * w;
                    wSum += w;
                }
            }
            gridSmooth[gy * GRID + gx] = acc / wSum;
        }
    }

    const float invW = static_cast<float>(GRID - 1) / static_cast<float>(std::max(1, width - 1));
    const float invH = static_cast<float>(GRID - 1) / static_cast<float>(std::max(1, height - 1));

    for (int y = 0; y < height; ++y) {
        const float fy = static_cast<float>(y) * invH;
        const int gy0 = std::min(GRID - 1, static_cast<int>(fy));
        const int gy1 = std::min(GRID - 1, gy0 + 1);
        const float ty = fy - static_cast<float>(gy0);
        uint8_t* row = nv21 + static_cast<size_t>(y) * static_cast<size_t>(width);

        for (int x = 0; x < width; ++x) {
            const float fx = static_cast<float>(x) * invW;
            const int gx0 = std::min(GRID - 1, static_cast<int>(fx));
            const int gx1 = std::min(GRID - 1, gx0 + 1);
            const float tx = fx - static_cast<float>(gx0);

            const float g00 = gridSmooth[gy0 * GRID + gx0];
            const float g10 = gridSmooth[gy0 * GRID + gx1];
            const float g01 = gridSmooth[gy1 * GRID + gx0];
            const float g11 = gridSmooth[gy1 * GRID + gx1];
            const float localAvg = (g00 + (g10 - g00) * tx) + ((g01 + (g11 - g01) * tx) - (g00 + (g10 - g00) * tx)) * ty;

            const float px = static_cast<float>(row[x]);
            // Lift dark shadows where local illumination is low, protect bright highlights
            const float gain = 1.0f + s * (112.0f - localAvg) / 255.0f * 0.65f;
            const float mapped = px * gain;
            const float detail = (px - localAvg) * (1.0f + s * 0.16f);
            const float outVal = (mapped * 0.65f) + ((localAvg + detail) * 0.35f);
            row[x] = clampU8(static_cast<int>(outVal + 0.5f));
        }
    }

    env->ReleaseByteArrayElements(nv21Array, raw, 0);
    return JNI_TRUE;
}
