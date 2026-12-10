#include <jni.h>
#include <algorithm>
#include <cstdint>

#if defined(__aarch64__) || defined(__ARM_NEON)
#include <arm_neon.h>
#define TUCANA_HAS_NEON 1
#else
#define TUCANA_HAS_NEON 0
#endif

extern "C" JNIEXPORT jboolean JNICALL
Java_com_example_camera_turbo_TucanaNativeSuite_nativeYuv420ToNv21(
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

    if (yPixelStride == 1 && yRowStride == width) {
        std::copy_n(yData, ySize, dst);
    } else if (yPixelStride == 1) {
        for (int row = 0; row < height; ++row) {
            std::copy_n(
                yData + static_cast<size_t>(row) * static_cast<size_t>(yRowStride),
                static_cast<size_t>(width),
                dst + static_cast<size_t>(row) * static_cast<size_t>(width)
            );
        }
    } else {
        size_t pos = 0;
        for (int row = 0; row < height; ++row) {
            const uint8_t* rowPtr = yData + static_cast<size_t>(row) * static_cast<size_t>(yRowStride);
            for (int col = 0; col < width; ++col) {
                dst[pos++] = rowPtr[col * yPixelStride];
            }
        }
    }

    const int halfH = height / 2;
    const int halfW = width / 2;
    uint8_t* uvDst = dst + ySize;
    size_t uvPos = 0;

    for (int row = 0; row < halfH; ++row) {
        const uint8_t* vRow = vData + static_cast<size_t>(row) * static_cast<size_t>(vRowStride);
        const uint8_t* uRow = uData + static_cast<size_t>(row) * static_cast<size_t>(uRowStride);
        if (vPixelStride == 2 && uPixelStride == 2 && (uRow - vRow == 1)) {
            // Already NV21 interleaved (V, U)
            std::copy_n(vRow, static_cast<size_t>(width), uvDst + uvPos);
            uvPos += static_cast<size_t>(width);
        } else if (vPixelStride == 1 && uPixelStride == 1) {
            int col = 0;
#if TUCANA_HAS_NEON
            for (; col + 16 <= halfW; col += 16) {
                uint8x16_t vv = vld1q_u8(vRow + col);
                uint8x16_t uu = vld1q_u8(uRow + col);
                uint8x16x2_t vu = {vv, uu};
                vst2q_u8(uvDst + uvPos, vu);
                uvPos += 32;
            }
#endif
            for (; col < halfW; ++col) {
                uvDst[uvPos++] = vRow[col];
                uvDst[uvPos++] = uRow[col];
            }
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

extern "C" JNIEXPORT jboolean JNICALL
Java_com_example_camera_turbo_TucanaNativeSuite_nativeCopyCropNv21(
    JNIEnv* env,
    jclass /* clazz */,
    jbyteArray srcNv21,
    jint srcW,
    jint srcH,
    jint cropX,
    jint cropY,
    jint cropW,
    jint cropH,
    jbyteArray outNv21
) {
    if (!srcNv21 || !outNv21 || srcW < 4 || srcH < 4 || cropW < 4 || cropH < 4) return JNI_FALSE;
    const int cx = std::max(0, cropX) & ~1;
    const int cy = std::max(0, cropY) & ~1;
    const int cw = std::min(cropW, srcW - cx) & ~1;
    const int ch = std::min(cropH, srcH - cy) & ~1;
    if (cw < 4 || ch < 4) return JNI_FALSE;

    const size_t srcExpected = static_cast<size_t>(srcW) * static_cast<size_t>(srcH) * 3 / 2;
    const size_t dstExpected = static_cast<size_t>(cw) * static_cast<size_t>(ch) * 3 / 2;
    if (static_cast<size_t>(env->GetArrayLength(srcNv21)) < srcExpected ||
        static_cast<size_t>(env->GetArrayLength(outNv21)) < dstExpected) {
        return JNI_FALSE;
    }

    jbyte* srcSigned = env->GetByteArrayElements(srcNv21, nullptr);
    jbyte* dstSigned = env->GetByteArrayElements(outNv21, nullptr);
    if (!srcSigned || !dstSigned) {
        if (srcSigned) env->ReleaseByteArrayElements(srcNv21, srcSigned, JNI_ABORT);
        if (dstSigned) env->ReleaseByteArrayElements(outNv21, dstSigned, JNI_ABORT);
        return JNI_FALSE;
    }

    const auto* src = reinterpret_cast<const uint8_t*>(srcSigned);
    auto* dst = reinterpret_cast<uint8_t*>(dstSigned);

    for (int r = 0; r < ch; ++r) {
        std::copy_n(
            src + static_cast<size_t>(cy + r) * static_cast<size_t>(srcW) + static_cast<size_t>(cx),
            static_cast<size_t>(cw),
            dst + static_cast<size_t>(r) * static_cast<size_t>(cw)
        );
    }

    const uint8_t* srcUv = src + static_cast<size_t>(srcW) * static_cast<size_t>(srcH);
    uint8_t* dstUv = dst + static_cast<size_t>(cw) * static_cast<size_t>(ch);
    const int halfCy = cy / 2;
    const int halfCh = ch / 2;
    for (int r = 0; r < halfCh; ++r) {
        std::copy_n(
            srcUv + static_cast<size_t>(halfCy + r) * static_cast<size_t>(srcW) + static_cast<size_t>(cx),
            static_cast<size_t>(cw),
            dstUv + static_cast<size_t>(r) * static_cast<size_t>(cw)
        );
    }

    env->ReleaseByteArrayElements(srcNv21, srcSigned, JNI_ABORT);
    env->ReleaseByteArrayElements(outNv21, dstSigned, 0);
    return JNI_TRUE;
}
