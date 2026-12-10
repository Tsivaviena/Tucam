#include <jni.h>
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <vector>

#if defined(__aarch64__) || defined(__ARM_NEON)
#include <arm_neon.h>
#define TUCANA_HAS_NEON 1
#else
#define TUCANA_HAS_NEON 0
#endif

namespace {

inline int clampi(int v, int lo, int hi) {
    return v < lo ? lo : (v > hi ? hi : v);
}

void downsampleY4x(
    JNIEnv* env,
    jbyteArray srcNv21,
    int srcW,
    int srcH,
    std::vector<uint8_t>& outSmall,
    int& outW,
    int& outH
) {
    outW = srcW / 4;
    outH = srcH / 4;
    outSmall.resize(static_cast<size_t>(outW) * static_cast<size_t>(outH));

    std::vector<uint8_t> strip(static_cast<size_t>(srcW) * 4);
    for (int sy = 0; sy < outH; ++sy) {
        const jsize offset = static_cast<jsize>(sy * 4) * static_cast<jsize>(srcW);
        env->GetByteArrayRegion(srcNv21, offset, static_cast<jsize>(srcW * 4), reinterpret_cast<jbyte*>(strip.data()));
        const uint8_t* r0 = strip.data();
        const uint8_t* r1 = strip.data() + srcW;
        const uint8_t* r2 = strip.data() + srcW * 2;
        const uint8_t* r3 = strip.data() + srcW * 3;
        uint8_t* dstRow = outSmall.data() + static_cast<size_t>(sy) * static_cast<size_t>(outW);

        for (int sx = 0; sx < outW; ++sx) {
            const int x = sx * 4;
            uint32_t sum = r0[x] + r0[x + 1] + r0[x + 2] + r0[x + 3] +
                           r1[x] + r1[x + 1] + r1[x + 2] + r1[x + 3] +
                           r2[x] + r2[x + 1] + r2[x + 2] + r2[x + 3] +
                           r3[x] + r3[x + 1] + r3[x + 2] + r3[x + 3];
            dstRow[sx] = static_cast<uint8_t>((sum + 8u) >> 4);
        }
    }
}

uint64_t computeRowSad(const uint8_t* a, const uint8_t* b, int len) {
    uint64_t total = 0;
    int i = 0;
#if TUCANA_HAS_NEON
    uint32x4_t vAcc = vdupq_n_u32(0);
    for (; i + 16 <= len; i += 16) {
        uint8x16_t va = vld1q_u8(a + i);
        uint8x16_t vb = vld1q_u8(b + i);
        uint8x16_t diff = vabdq_u8(va, vb);
        vAcc = vpadalq_u16(vAcc, vpaddlq_u8(diff));
    }
    uint32_t lanes[4];
    vst1q_u32(lanes, vAcc);
    total += static_cast<uint64_t>(lanes[0]) + lanes[1] + lanes[2] + lanes[3];
#endif
    for (; i < len; ++i) {
        total += static_cast<uint64_t>(std::abs(static_cast<int>(a[i]) - static_cast<int>(b[i])));
    }
    return total;
}

} // namespace

extern "C" JNIEXPORT jint JNICALL
Java_com_example_camera_turbo_TucanaNativeSuite_nativeEstimateGlobalShift(
    JNIEnv* env,
    jclass /* clazz */,
    jbyteArray refNv21,
    jbyteArray movNv21,
    jint width,
    jint height,
    jint maxShift,
    jintArray outShiftDxDy
) {
    if (!refNv21 || !movNv21 || !outShiftDxDy || width < 32 || height < 32) return 0;
    if (env->GetArrayLength(outShiftDxDy) < 2) return 0;

    const jsize ySize = static_cast<jsize>(width) * static_cast<jsize>(height);
    if (env->GetArrayLength(refNv21) < ySize || env->GetArrayLength(movNv21) < ySize) return 0;

    std::vector<uint8_t> refSmall, movSmall;
    int sw = 0, sh = 0;
    downsampleY4x(env, refNv21, width, height, refSmall, sw, sh);
    downsampleY4x(env, movNv21, width, height, movSmall, sw, sh);

    const int coarseMax = clampi(maxShift / 4, 2, 16);
    const int marginX = std::max(coarseMax + 2, sw / 8);
    const int marginY = std::max(coarseMax + 2, sh / 8);
    const int roiW = sw - 2 * marginX;
    const int roiH = sh - 2 * marginY;
    if (roiW < 16 || roiH < 16) return 0;

    uint64_t bestSad = UINT64_MAX;
    int bestDx = 0;
    int bestDy = 0;

    for (int dy = -coarseMax; dy <= coarseMax; ++dy) {
        for (int dx = -coarseMax; dx <= coarseMax; ++dx) {
            uint64_t sad = 0;
            for (int y = marginY; y < marginY + roiH; y += 2) {
                const uint8_t* rPtr = refSmall.data() + static_cast<size_t>(y) * static_cast<size_t>(sw) + marginX;
                const uint8_t* mPtr = movSmall.data() + static_cast<size_t>(y + dy) * static_cast<size_t>(sw) + (marginX + dx);
                sad += computeRowSad(rPtr, mPtr, roiW);
            }
            if (sad < bestSad) {
                bestSad = sad;
                bestDx = dx;
                bestDy = dy;
            }
        }
    }

    // Refine at full resolution around 4x coarse shift in central patch (512x512)
    const int patchW = std::min(512, width - 2 * maxShift - 16);
    const int patchH = std::min(512, height - 2 * maxShift - 16);
    int fullDx = bestDx * 4;
    int fullDy = bestDy * 4;

    if (patchW >= 64 && patchH >= 64) {
        const int startX = (width - patchW) / 2;
        const int startY = (height - patchH) / 2;
        const int span = patchW + 16;

        std::vector<uint8_t> refPatch(static_cast<size_t>(patchH) * static_cast<size_t>(patchW));
        std::vector<uint8_t> movBand(static_cast<size_t>(span));

        for (int r = 0; r < patchH; ++r) {
            const jsize off = static_cast<jsize>(startY + r) * static_cast<jsize>(width) + startX;
            env->GetByteArrayRegion(refNv21, off, patchW, reinterpret_cast<jbyte*>(refPatch.data() + static_cast<size_t>(r) * patchW));
        }

        uint64_t fineBest = UINT64_MAX;
        const int baseDx = fullDx;
        const int baseDy = fullDy;
        for (int dy = baseDy - 3; dy <= baseDy + 3; ++dy) {
            for (int dx = baseDx - 3; dx <= baseDx + 3; ++dx) {
                if (std::abs(dx) > maxShift || std::abs(dy) > maxShift) continue;
                uint64_t sad = 0;
                for (int r = 0; r < patchH; r += 2) {
                    const int my = clampi(startY + r + dy, 0, height - 1);
                    const int mx = clampi(startX + dx, 0, width - patchW);
                    const jsize off = static_cast<jsize>(my) * static_cast<jsize>(width) + mx;
                    env->GetByteArrayRegion(movNv21, off, patchW, reinterpret_cast<jbyte*>(movBand.data()));
                    sad += computeRowSad(refPatch.data() + static_cast<size_t>(r) * patchW, movBand.data(), patchW);
                }
                if (sad < fineBest) {
                    fineBest = sad;
                    fullDx = dx;
                    fullDy = dy;
                }
            }
        }
    }

    jint res[2] = { fullDx, fullDy };
    env->SetIntArrayRegion(outShiftDxDy, 0, 2, res);

    const uint64_t pixelsCompared = static_cast<uint64_t>(roiW) * static_cast<uint64_t>((roiH + 1) / 2);
    const double avgDiff = pixelsCompared > 0 ? static_cast<double>(bestSad) / static_cast<double>(pixelsCompared) : 255.0;
    const int confidence = clampi(static_cast<int>(100.0 - avgDiff * 2.2), 0, 100);
    return confidence;
}
