#include <jni.h>
#include <android/bitmap.h>
#include <android/log.h>
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <vector>

#define LOG_TAG "TucanaTurboNative"

namespace {

inline float clampf(float v, float lo, float hi) {
    return v < lo ? lo : (v > hi ? hi : v);
}

inline int clampi(int v, int lo, int hi) {
    return v < lo ? lo : (v > hi ? hi : v);
}

inline float smoothstep(float edge0, float edge1, float x) {
    float t = clampf((x - edge0) / (edge1 - edge0), 0.0f, 1.0f);
    return t * t * (3.0f - 2.0f * t);
}

// Fast deterministic spatial hash in [-0.5f, +0.5f] to eliminate 8-bit gradient banding
inline float spatialDither(int x, int y) {
    uint32_t n = static_cast<uint32_t>(x) * 374761393u + static_cast<uint32_t>(y) * 668265263u;
    n = (n ^ (n >> 13)) * 1274126177u;
    n ^= (n >> 16);
    return (static_cast<float>(n & 0xFFu) / 255.0f) - 0.5f;
}

// Separable O(1)/pixel floating-point box blur pass along rows on packed RGBA_F16/float4 channels
void horizontalGaussianPass(
    const float* srcR, const float* srcG, const float* srcB,
    float* dstR, float* dstG, float* dstB,
    int width, int height, int radius
) {
    const int diameter = radius * 2 + 1;
    const float inv = 1.0f / static_cast<float>(diameter);

    for (int y = 0; y < height; ++y) {
        const int off = y * width;
        float sumR = 0.0f, sumG = 0.0f, sumB = 0.0f;
        for (int i = -radius; i <= radius; ++i) {
            const int sx = clampi(i, 0, width - 1);
            sumR += srcR[off + sx];
            sumG += srcG[off + sx];
            sumB += srcB[off + sx];
        }
        for (int x = 0; x < width; ++x) {
            dstR[off + x] = sumR * inv;
            dstG[off + x] = sumG * inv;
            dstB[off + x] = sumB * inv;

            const int prevX = clampi(x - radius, 0, width - 1);
            const int nextX = clampi(x + radius + 1, 0, width - 1);
            sumR += srcR[off + nextX] - srcR[off + prevX];
            sumG += srcG[off + nextX] - srcG[off + prevX];
            sumB += srcB[off + nextX] - srcB[off + prevX];
        }
    }
}

void verticalGaussianPass(
    const float* srcR, const float* srcG, const float* srcB,
    float* dstR, float* dstG, float* dstB,
    int width, int height, int radius
) {
    const int diameter = radius * 2 + 1;
    const float inv = 1.0f / static_cast<float>(diameter);

    std::vector<float> colSumR(width, 0.0f);
    std::vector<float> colSumG(width, 0.0f);
    std::vector<float> colSumB(width, 0.0f);

    for (int i = -radius; i <= radius; ++i) {
        const int sy = clampi(i, 0, height - 1);
        const int rowOff = sy * width;
        for (int x = 0; x < width; ++x) {
            colSumR[x] += srcR[rowOff + x];
            colSumG[x] += srcG[rowOff + x];
            colSumB[x] += srcB[rowOff + x];
        }
    }

    for (int y = 0; y < height; ++y) {
        const int outOff = y * width;
        const int prevOff = clampi(y - radius, 0, height - 1) * width;
        const int nextOff = clampi(y + radius + 1, 0, height - 1) * width;
        for (int x = 0; x < width; ++x) {
            dstR[outOff + x] = colSumR[x] * inv;
            dstG[outOff + x] = colSumG[x] * inv;
            dstB[outOff + x] = colSumB[x] * inv;

            colSumR[x] += srcR[nextOff + x] - srcR[prevOff + x];
            colSumG[x] += srcG[nextOff + x] - srcG[prevOff + x];
            colSumB[x] += srcB[nextOff + x] - srcB[prevOff + x];
        }
    }
}

float sampleBilinearMask(const float* mask, int maskW, int maskH, float u, float v) {
    const float fx = clampf(u * static_cast<float>(maskW - 1), 0.0f, static_cast<float>(maskW - 1));
    const float fy = clampf(v * static_cast<float>(maskH - 1), 0.0f, static_cast<float>(maskH - 1));
    const int x0 = static_cast<int>(fx);
    const int y0 = static_cast<int>(fy);
    const int x1 = std::min(x0 + 1, maskW - 1);
    const int y1 = std::min(y0 + 1, maskH - 1);
    const float tx = fx - static_cast<float>(x0);
    const float ty = fy - static_cast<float>(y0);

    const float m00 = mask[y0 * maskW + x0];
    const float m10 = mask[y0 * maskW + x1];
    const float m01 = mask[y1 * maskW + x0];
    const float m11 = mask[y1 * maskW + x1];
    const float top = m00 + (m10 - m00) * tx;
    const float bot = m01 + (m11 - m01) * tx;
    return top + (bot - top) * ty;
}

} // namespace

extern "C" JNIEXPORT jint JNICALL
Java_com_example_camera_turbo_TurboNativeBridge_nativeAnalyzeLuma(
    JNIEnv* env,
    jclass /* clazz */,
    jobject yPlaneBuffer,
    jint width,
    jint height,
    jint rowStride,
    jintArray outHistogram64,
    jfloatArray outPeakingPointsXY
) {
    if (!yPlaneBuffer || width < 8 || height < 8 || rowStride < width) return 0;

    auto* yData = static_cast<const uint8_t*>(env->GetDirectBufferAddress(yPlaneBuffer));
    jlong capacity = env->GetDirectBufferCapacity(yPlaneBuffer);
    if (!yData || capacity < static_cast<jlong>(rowStride) * (height - 1) + width) return 0;

    jint hist[64] = {0};
    float peaking[600];
    int peakCount = 0;

    const int stepX = std::max(2, width / 48);
    const int stepY = std::max(2, height / 48);

    for (int y = 2; y < height - 2; y += stepY) {
        const uint8_t* rowPrev = yData + (y - 1) * rowStride;
        const uint8_t* rowCurr = yData + y * rowStride;
        const uint8_t* rowNext = yData + (y + 1) * rowStride;
        for (int x = 2; x < width - 2; x += stepX) {
            uint8_t luma = rowCurr[x];
            hist[luma >> 2]++;

            int gx = static_cast<int>(rowCurr[x + 1]) - static_cast<int>(rowCurr[x - 1]);
            int gy = static_cast<int>(rowNext[x]) - static_cast<int>(rowPrev[x]);
            int gradSq = gx * gx + gy * gy;
            if (gradSq > 1600 && peakCount < 280) {
                peaking[peakCount * 2] = static_cast<float>(x) / static_cast<float>(width);
                peaking[peakCount * 2 + 1] = static_cast<float>(y) / static_cast<float>(height);
                peakCount++;
            }
        }
    }

    if (outHistogram64 && env->GetArrayLength(outHistogram64) >= 64) {
        env->SetIntArrayRegion(outHistogram64, 0, 64, hist);
    }
    if (outPeakingPointsXY && peakCount > 0 && env->GetArrayLength(outPeakingPointsXY) >= peakCount * 2) {
        env->SetFloatArrayRegion(outPeakingPointsXY, 0, peakCount * 2, peaking);
    }
    return peakCount;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_example_camera_turbo_TurboNativeBridge_nativeBlurBitmapRgba(
    JNIEnv* env,
    jclass /* clazz */,
    jobject bitmap,
    jint radius,
    jint passes
) {
    if (!bitmap || radius < 1) return JNI_FALSE;
    AndroidBitmapInfo info;
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS) return JNI_FALSE;
    if (info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 || info.width < 4 || info.height < 4) {
        return JNI_FALSE;
    }

    void* pixelsVoid = nullptr;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixelsVoid) != ANDROID_BITMAP_RESULT_SUCCESS || !pixelsVoid) {
        return JNI_FALSE;
    }

    const int w = static_cast<int>(info.width);
    const int h = static_cast<int>(info.height);
    const int safeRadius = clampi(radius, 1, 72);
    const int safePasses = clampi(passes, 1, 4);
    const size_t count = static_cast<size_t>(w) * static_cast<size_t>(h);

    // Floating-point linear-light pipeline prevents precision quantization & pixel blocks
    std::vector<float> bufR(count), bufG(count), bufB(count);
    std::vector<float> tmpR(count), tmpG(count), tmpB(count);
    auto* pixels = static_cast<uint32_t*>(pixelsVoid);

    for (size_t i = 0; i < count; ++i) {
        const uint32_t px = pixels[i];
        float r = static_cast<float>(px & 0xFFu);
        float g = static_cast<float>((px >> 8) & 0xFFu);
        float b = static_cast<float>((px >> 16) & 0xFFu);

        // Soft highlight bloom weighting in linear float space for creamy DSLR specular discs
        const float luma = (r * 0.299f + g * 0.587f + b * 0.114f);
        if (luma > 195.0f) {
            const float boost = 1.0f + ((luma - 195.0f) / 60.0f) * 0.24f;
            r = std::min(255.0f * 1.18f, r * boost);
            g = std::min(255.0f * 1.18f, g * boost);
            b = std::min(255.0f * 1.18f, b * boost);
        }
        bufR[i] = r;
        bufG[i] = g;
        bufB[i] = b;
    }

    // 3+ separable passes approximate an exact continuous 2D Gaussian blur
    for (int p = 0; p < safePasses; ++p) {
        const int rPass = std::max(1, (p == 0) ? safeRadius : (safeRadius * 4) / 5);
        horizontalGaussianPass(bufR.data(), bufG.data(), bufB.data(), tmpR.data(), tmpG.data(), tmpB.data(), w, h, rPass);
        verticalGaussianPass(tmpR.data(), tmpG.data(), tmpB.data(), bufR.data(), bufG.data(), bufB.data(), w, h, rPass);
    }

    for (int y = 0; y < h; ++y) {
        const size_t rowOff = static_cast<size_t>(y) * static_cast<size_t>(w);
        for (int x = 0; x < w; ++x) {
            const size_t idx = rowOff + static_cast<size_t>(x);
            const float dither = spatialDither(x, y) * 1.1f;
            const uint8_t outR = static_cast<uint8_t>(clampi(static_cast<int>(bufR[idx] + dither + 0.5f), 0, 255));
            const uint8_t outG = static_cast<uint8_t>(clampi(static_cast<int>(bufG[idx] + dither + 0.5f), 0, 255));
            const uint8_t outB = static_cast<uint8_t>(clampi(static_cast<int>(bufB[idx] + dither + 0.5f), 0, 255));
            pixels[idx] = 0xFF000000u |
                          (static_cast<uint32_t>(outB) << 16) |
                          (static_cast<uint32_t>(outG) << 8) |
                          static_cast<uint32_t>(outR);
        }
    }

    AndroidBitmap_unlockPixels(env, bitmap);
    return JNI_TRUE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_example_camera_turbo_TurboNativeBridge_nativeCompositeBokeh(
    JNIEnv* env,
    jclass /* clazz */,
    jobject sharpBitmap,
    jobject blurBitmap,
    jfloatArray maskArray,
    jint maskW,
    jint maskH
) {
    if (!sharpBitmap || !blurBitmap || !maskArray || maskW < 2 || maskH < 2) return JNI_FALSE;
    if (env->GetArrayLength(maskArray) < maskW * maskH) return JNI_FALSE;

    AndroidBitmapInfo sharpInfo, blurInfo;
    if (AndroidBitmap_getInfo(env, sharpBitmap, &sharpInfo) != ANDROID_BITMAP_RESULT_SUCCESS ||
        AndroidBitmap_getInfo(env, blurBitmap, &blurInfo) != ANDROID_BITMAP_RESULT_SUCCESS) {
        return JNI_FALSE;
    }
    if (sharpInfo.format != ANDROID_BITMAP_FORMAT_RGBA_8888 ||
        blurInfo.format != ANDROID_BITMAP_FORMAT_RGBA_8888 ||
        sharpInfo.width != blurInfo.width ||
        sharpInfo.height != blurInfo.height) {
        return JNI_FALSE;
    }

    void* sharpVoid = nullptr;
    void* blurVoid = nullptr;
    if (AndroidBitmap_lockPixels(env, sharpBitmap, &sharpVoid) != ANDROID_BITMAP_RESULT_SUCCESS) {
        return JNI_FALSE;
    }
    if (AndroidBitmap_lockPixels(env, blurBitmap, &blurVoid) != ANDROID_BITMAP_RESULT_SUCCESS) {
        AndroidBitmap_unlockPixels(env, sharpBitmap);
        return JNI_FALSE;
    }

    jfloat* maskPtr = env->GetFloatArrayElements(maskArray, nullptr);
    if (!maskPtr) {
        AndroidBitmap_unlockPixels(env, blurBitmap);
        AndroidBitmap_unlockPixels(env, sharpBitmap);
        return JNI_FALSE;
    }

    const int w = static_cast<int>(sharpInfo.width);
    const int h = static_cast<int>(sharpInfo.height);
    const float invW = 1.0f / static_cast<float>(std::max(1, w - 1));
    const float invH = 1.0f / static_cast<float>(std::max(1, h - 1));

    auto* sharpPx = static_cast<uint32_t*>(sharpVoid);
    const auto* blurPx = static_cast<const uint32_t*>(blurVoid);

    for (int y = 0; y < h; ++y) {
        const float v = static_cast<float>(y) * invH;
        const size_t rowOff = static_cast<size_t>(y) * static_cast<size_t>(w);
        for (int x = 0; x < w; ++x) {
            const float u = static_cast<float>(x) * invW;
            const float rawConf = sampleBilinearMask(maskPtr, maskW, maskH, u, v);
            // Smooth optical feather zone prevents blocky edges on hair, shoulders & textures
            const float fg = smoothstep(0.24f, 0.76f, rawConf);
            if (fg >= 0.996f) continue;

            const uint32_t s = sharpPx[rowOff + x];
            const uint32_t b = blurPx[rowOff + x];

            const float sR = static_cast<float>(s & 0xFFu);
            const float sG = static_cast<float>((s >> 8) & 0xFFu);
            const float sB = static_cast<float>((s >> 16) & 0xFFu);

            const float bR = static_cast<float>(b & 0xFFu);
            const float bG = static_cast<float>((b >> 8) & 0xFFu);
            const float bB = static_cast<float>((b >> 16) & 0xFFu);

            const float dither = (1.0f - fg) * spatialDither(x, y) * 0.85f;
            const uint8_t outR = static_cast<uint8_t>(clampi(static_cast<int>(bR + (sR - bR) * fg + dither + 0.5f), 0, 255));
            const uint8_t outG = static_cast<uint8_t>(clampi(static_cast<int>(bG + (sG - bG) * fg + dither + 0.5f), 0, 255));
            const uint8_t outB = static_cast<uint8_t>(clampi(static_cast<int>(bB + (sB - bB) * fg + dither + 0.5f), 0, 255));

            sharpPx[rowOff + x] = 0xFF000000u |
                                  (static_cast<uint32_t>(outB) << 16) |
                                  (static_cast<uint32_t>(outG) << 8) |
                                  static_cast<uint32_t>(outR);
        }
    }

    env->ReleaseFloatArrayElements(maskArray, maskPtr, JNI_ABORT);
    AndroidBitmap_unlockPixels(env, blurBitmap);
    AndroidBitmap_unlockPixels(env, sharpBitmap);
    return JNI_TRUE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_example_camera_turbo_TurboNativeBridge_nativeYuv420ToNv21(
    JNIEnv* env,
    jclass /* clazz */,
    jobject yBufObj,
    jobject uBufObj,
    jobject vBufObj,
    jint width,
    jint height,
    jint yRowStride,
    jint yPixelStride,
    jint uRowStride,
    jint uPixelStride,
    jint vRowStride,
    jint vPixelStride,
    jbyteArray outNv21Array
) {
    if (!yBufObj || !uBufObj || !vBufObj || !outNv21Array || width < 2 || height < 2) {
        return JNI_FALSE;
    }

    const size_t ySize = static_cast<size_t>(width) * static_cast<size_t>(height);
    const size_t expectedSize = ySize + ySize / 2;
    if (static_cast<size_t>(env->GetArrayLength(outNv21Array)) < expectedSize) {
        return JNI_FALSE;
    }

    auto* yData = static_cast<const uint8_t*>(env->GetDirectBufferAddress(yBufObj));
    auto* uData = static_cast<const uint8_t*>(env->GetDirectBufferAddress(uBufObj));
    auto* vData = static_cast<const uint8_t*>(env->GetDirectBufferAddress(vBufObj));
    if (!yData || !uData || !vData) {
        return JNI_FALSE;
    }

    jbyte* dstSigned = env->GetByteArrayElements(outNv21Array, nullptr);
    if (!dstSigned) return JNI_FALSE;
    auto* dst = reinterpret_cast<uint8_t*>(dstSigned);

    // Copy Y plane
    if (yPixelStride == 1 && yRowStride == width) {
        std::copy_n(yData, ySize, dst);
    } else if (yPixelStride == 1) {
        for (int row = 0; row < height; ++row) {
            std::copy_n(yData + static_cast<size_t>(row) * yRowStride, width, dst + static_cast<size_t>(row) * width);
        }
    } else {
        size_t pos = 0;
        for (int row = 0; row < height; ++row) {
            const uint8_t* rowPtr = yData + static_cast<size_t>(row) * yRowStride;
            for (int col = 0; col < width; ++col) {
                dst[pos++] = rowPtr[col * yPixelStride];
            }
        }
    }

    // Interleave VU for NV21
    const int halfH = height / 2;
    const int halfW = width / 2;
    uint8_t* uvDst = dst + ySize;
    size_t uvPos = 0;
    for (int row = 0; row < halfH; ++row) {
        const uint8_t* vRow = vData + static_cast<size_t>(row) * vRowStride;
        const uint8_t* uRow = uData + static_cast<size_t>(row) * uRowStride;
        if (vPixelStride == 2 && uPixelStride == 2 && (vRow - uRow == 1)) {
            std::copy_n(vRow, static_cast<size_t>(width), uvDst + uvPos);
            uvPos += width;
        } else {
            for (int col = 0; col < halfW; ++col) {
                uvDst[uvPos++] = vRow[col * vPixelStride];
                uvDst[uvPos++] = uRow[col * uPixelStride];
            }
        }
    }

    env->ReleaseByteArrayElements(outNv21Array, dstSigned, 0);
    return JNI_TRUE;
}
