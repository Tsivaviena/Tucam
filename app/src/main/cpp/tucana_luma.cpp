#include <jni.h>
#include <algorithm>
#include <cstdint>

extern "C" JNIEXPORT jint JNICALL
Java_com_example_camera_turbo_TucanaNativeSuite_nativeAnalyzeLuma(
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
    const jlong capacity = env->GetDirectBufferCapacity(yPlaneBuffer);
    if (!yData || capacity < static_cast<jlong>(rowStride) * (height - 1) + width) return 0;

    jint hist[64] = {0};
    float peaking[600];
    int peakCount = 0;

    const int stepX = std::max(2, width / 48);
    const int stepY = std::max(2, height / 48);

    for (int y = 2; y < height - 2; y += stepY) {
        const uint8_t* rowPrev = yData + static_cast<size_t>(y - 1) * static_cast<size_t>(rowStride);
        const uint8_t* rowCurr = yData + static_cast<size_t>(y) * static_cast<size_t>(rowStride);
        const uint8_t* rowNext = yData + static_cast<size_t>(y + 1) * static_cast<size_t>(rowStride);
        for (int x = 2; x < width - 2; x += stepX) {
            const uint8_t luma = rowCurr[x];
            hist[luma >> 2]++;

            const int gx = static_cast<int>(rowCurr[x + 1]) - static_cast<int>(rowCurr[x - 1]);
            const int gy = static_cast<int>(rowNext[x]) - static_cast<int>(rowPrev[x]);
            const int gradSq = gx * gx + gy * gy;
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
