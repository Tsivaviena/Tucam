#include <jni.h>
#include <android/bitmap.h>
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <vector>

namespace {

inline uint8_t clampU8(int v) {
    return static_cast<uint8_t>(v < 0 ? 0 : (v > 255 ? 255 : v));
}

inline float clampf(float v, float lo, float hi) {
    return v < lo ? lo : (v > hi ? hi : v);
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

    const float s = clampf(static_cast<float>(strength), 0.0f, 1.0f);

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

extern "C" JNIEXPORT jboolean JNICALL
Java_com_example_camera_turbo_TucanaNativeSuite_nativeEnhanceBitmapLeicaVibrant(
    JNIEnv* env,
    jclass /* clazz */,
    jobject bitmap,
    jfloat toneStrength,
    jfloat detailBoost
) {
    if (!bitmap) return JNI_FALSE;
    AndroidBitmapInfo info;
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS) return JNI_FALSE;
    if (info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 || info.width < 32 || info.height < 32) return JNI_FALSE;

    void* pixelsVoid = nullptr;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixelsVoid) != ANDROID_BITMAP_RESULT_SUCCESS || !pixelsVoid) {
        return JNI_FALSE;
    }

    const int w = static_cast<int>(info.width);
    const int h = static_cast<int>(info.height);
    auto* pixels = static_cast<uint32_t*>(pixelsVoid);

    const float toneS = clampf(static_cast<float>(toneStrength), 0.0f, 1.0f);
    const float sharpS = clampf(static_cast<float>(detailBoost), 0.0f, 0.55f);

    // 48x48 coarse illumination grid for halo-free Leica dynamic range balance
    constexpr int GRID = 48;
    std::vector<float> gridAvg(GRID * GRID, 128.0f);
    const int cellW = std::max(1, w / GRID);
    const int cellH = std::max(1, h / GRID);

    for (int gy = 0; gy < GRID; ++gy) {
        const int y0 = gy * cellH;
        const int y1 = std::min(h, y0 + cellH);
        for (int gx = 0; gx < GRID; ++gx) {
            const int x0 = gx * cellW;
            const int x1 = std::min(w, x0 + cellW);
            double sum = 0.0;
            uint32_t cnt = 0;
            for (int y = y0; y < y1; y += 6) {
                const uint32_t* row = pixels + static_cast<size_t>(y) * static_cast<size_t>(w);
                for (int x = x0; x < x1; x += 6) {
                    const uint32_t p = row[x];
                    const float r = static_cast<float>(p & 0xFFu);
                    const float g = static_cast<float>((p >> 8) & 0xFFu);
                    const float b = static_cast<float>((p >> 16) & 0xFFu);
                    sum += 0.299 * r + 0.587 * g + 0.114 * b;
                    cnt++;
                }
            }
            gridAvg[gy * GRID + gx] = cnt > 0 ? static_cast<float>(sum / cnt) : 128.0f;
        }
    }

    std::vector<float> gridSmooth(GRID * GRID, 128.0f);
    for (int gy = 0; gy < GRID; ++gy) {
        for (int gx = 0; gx < GRID; ++gx) {
            float acc = 0.0f;
            float wSum = 0.0f;
            for (int dy = -1; dy <= 1; ++dy) {
                const int yy = std::max(0, std::min(GRID - 1, gy + dy));
                for (int dx = -1; dx <= 1; ++dx) {
                    const int xx = std::max(0, std::min(GRID - 1, gx + dx));
                    const float wt = (dx == 0 && dy == 0) ? 4.0f : 1.0f;
                    acc += gridAvg[yy * GRID + xx] * wt;
                    wSum += wt;
                }
            }
            gridSmooth[gy * GRID + gx] = acc / wSum;
        }
    }

    const float invW = static_cast<float>(GRID - 1) / static_cast<float>(std::max(1, w - 1));
    const float invH = static_cast<float>(GRID - 1) / static_cast<float>(std::max(1, h - 1));

    // Rolling 3-row luma buffer for crisp micro-detail without duplicating full image
    std::vector<float> prevLuma(static_cast<size_t>(w), 0.0f);
    std::vector<float> currLuma(static_cast<size_t>(w), 0.0f);
    std::vector<float> nextLuma(static_cast<size_t>(w), 0.0f);

    auto extractLumaRow = [&](int y, std::vector<float>& dst) {
        const uint32_t* row = pixels + static_cast<size_t>(y) * static_cast<size_t>(w);
        for (int x = 0; x < w; ++x) {
            const uint32_t p = row[x];
            dst[x] = 0.299f * static_cast<float>(p & 0xFFu) +
                     0.587f * static_cast<float>((p >> 8) & 0xFFu) +
                     0.114f * static_cast<float>((p >> 16) & 0xFFu);
        }
    };

    extractLumaRow(0, prevLuma);
    extractLumaRow(0, currLuma);

    for (int y = 0; y < h; ++y) {
        const int nextY = std::min(h - 1, y + 1);
        extractLumaRow(nextY, nextLuma);

        const float fy = static_cast<float>(y) * invH;
        const int gy0 = std::min(GRID - 1, static_cast<int>(fy));
        const int gy1 = std::min(GRID - 1, gy0 + 1);
        const float ty = fy - static_cast<float>(gy0);
        uint32_t* row = pixels + static_cast<size_t>(y) * static_cast<size_t>(w);

        for (int x = 0; x < w; ++x) {
            const uint32_t p = row[x];
            const float r = static_cast<float>(p & 0xFFu);
            const float g = static_cast<float>((p >> 8) & 0xFFu);
            const float b = static_cast<float>((p >> 16) & 0xFFu);
            const float luma = currLuma[x];

            // Local illumination tone curve (lift deep shadows, preserve bright highlights)
            const float fx = static_cast<float>(x) * invW;
            const int gx0 = std::min(GRID - 1, static_cast<int>(fx));
            const int gx1 = std::min(GRID - 1, gx0 + 1);
            const float tx = fx - static_cast<float>(gx0);
            const float g00 = gridSmooth[gy0 * GRID + gx0];
            const float g10 = gridSmooth[gy0 * GRID + gx1];
            const float g01 = gridSmooth[gy1 * GRID + gx0];
            const float g11 = gridSmooth[gy1 * GRID + gx1];
            const float localAvg = (g00 + (g10 - g00) * tx) + ((g01 + (g11 - g01) * tx) - (g00 + (g10 - g00) * tx)) * ty;

            const float normL = luma / 255.0f;
            const float shadowFactor = clampf((116.0f - localAvg) / 116.0f, -0.18f, 0.72f);
            const float sCurve = normL + toneS * 0.042f * std::sin(6.2831852f * normL - 3.1415926f);
            float targetLuma = sCurve * 255.0f * (1.0f + toneS * shadowFactor * 0.24f);

            // Micro-detail sharpening on luma only (no color halos!)
            if (x > 0 && x < w - 1 && sharpS > 0.01f) {
                const float blurL = 0.25f * (prevLuma[x] + nextLuma[x] + currLuma[x - 1] + currLuma[x + 1]);
                const float hp = luma - blurL;
                if (std::abs(hp) > 2.2f && std::abs(hp) < 42.0f) {
                    targetLuma += hp * sharpS;
                }
            }

            targetLuma = clampf(targetLuma, 0.0f, 255.0f);
            const float lumaScale = (luma > 2.0f) ? (targetLuma / luma) : 1.0f;

            // Gentle Leica Vibrant saturation (protects near-clipped highlights and deep shadows)
            const float vibWeight = toneS * (1.0f - clampf(std::abs(normL - 0.5f) * 1.6f, 0.0f, 0.85f));
            const float satMul = 1.0f + vibWeight * 0.14f;

            const float sr = targetLuma + (r * lumaScale - targetLuma) * satMul;
            const float sg = targetLuma + (g * lumaScale - targetLuma) * satMul;
            const float sb = targetLuma + (b * lumaScale - targetLuma) * satMul;

            const uint8_t outR = clampU8(static_cast<int>(sr + 0.5f));
            const uint8_t outG = clampU8(static_cast<int>(sg + 0.5f));
            const uint8_t outB = clampU8(static_cast<int>(sb + 0.5f));

            row[x] = (p & 0xFF000000u) |
                     (static_cast<uint32_t>(outB) << 16) |
                     (static_cast<uint32_t>(outG) << 8) |
                     static_cast<uint32_t>(outR);
        }

        prevLuma.swap(currLuma);
        currLuma.swap(nextLuma);
    }

    AndroidBitmap_unlockPixels(env, bitmap);
    return JNI_TRUE;
}
