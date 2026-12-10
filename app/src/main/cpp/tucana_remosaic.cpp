#include <jni.h>
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <vector>

namespace {

inline int clampi(int v, int lo, int hi) {
    return v < lo ? lo : (v > hi ? hi : v);
}

inline uint8_t clampU8(int v) {
    return static_cast<uint8_t>(v < 0 ? 0 : (v > 255 ? 255 : v));
}

// Catmull-Rom cubic 4-tap kernel evaluated at t in [0, 1]
inline float cubicSampleRow(const uint8_t* row, int width, int xCenter, float t) {
    const int x0 = clampi(xCenter - 1, 0, width - 1);
    const int x1 = clampi(xCenter, 0, width - 1);
    const int x2 = clampi(xCenter + 1, 0, width - 1);
    const int x3 = clampi(xCenter + 2, 0, width - 1);

    const float p0 = static_cast<float>(row[x0]);
    const float p1 = static_cast<float>(row[x1]);
    const float p2 = static_cast<float>(row[x2]);
    const float p3 = static_cast<float>(row[x3]);

    const float t2 = t * t;
    const float t3 = t2 * t;
    const float v = 0.5f * ((2.0f * p1) +
                            (-p0 + p2) * t +
                            (2.0f * p0 - 5.0f * p1 + 4.0f * p2 - p3) * t2 +
                            (-p0 + 3.0f * p1 - 3.0f * p2 + p3) * t3);
    return v < 0.0f ? 0.0f : (v > 255.0f ? 255.0f : v);
}

} // namespace

extern "C" JNIEXPORT jboolean JNICALL
Java_com_example_camera_turbo_TucanaNativeSuite_nativeSuperRes108MpNv21(
    JNIEnv* env,
    jclass /* clazz */,
    jobjectArray framesArray,
    jintArray shiftsDxDy,
    jint frameCount,
    jint srcW,
    jint srcH,
    jint dstW,
    jint dstH,
    jfloat sharpenStrength,
    jbyteArray outNv21
) {
    if (!framesArray || !outNv21 || frameCount < 1 || srcW < 64 || srcH < 64 || dstW < srcW || dstH < srcH) {
        return JNI_FALSE;
    }

    const int safeFrames = std::min(static_cast<int>(frameCount), 4);
    if (env->GetArrayLength(framesArray) < safeFrames) return JNI_FALSE;

    const size_t srcNv21Size = static_cast<size_t>(srcW) * static_cast<size_t>(srcH) * 3 / 2;
    const size_t dstYSize = static_cast<size_t>(dstW) * static_cast<size_t>(dstH);
    const size_t dstNv21Size = dstYSize + dstYSize / 2;
    if (static_cast<size_t>(env->GetArrayLength(outNv21)) < dstNv21Size) {
        return JNI_FALSE;
    }

    std::vector<jbyteArray> frameRefs(safeFrames, nullptr);
    std::vector<int> shiftDx(safeFrames, 0);
    std::vector<int> shiftDy(safeFrames, 0);

    for (int f = 0; f < safeFrames; ++f) {
        auto arr = static_cast<jbyteArray>(env->GetObjectArrayElement(framesArray, f));
        if (!arr || static_cast<size_t>(env->GetArrayLength(arr)) < srcNv21Size) {
            return JNI_FALSE;
        }
        frameRefs[f] = arr;
    }

    if (shiftsDxDy && env->GetArrayLength(shiftsDxDy) >= safeFrames * 2) {
        std::vector<jint> rawShifts(static_cast<size_t>(safeFrames) * 2);
        env->GetIntArrayRegion(shiftsDxDy, 0, safeFrames * 2, rawShifts.data());
        for (int f = 0; f < safeFrames; ++f) {
            shiftDx[f] = clampi(rawShifts[f * 2], -48, 48);
            shiftDy[f] = clampi(rawShifts[f * 2 + 1], -48, 48);
        }
    }

    // Strip-based multi-frame fusion + directional Catmull-Rom 108MP upscaling (<6 MB native scratch)
    constexpr int SRC_STRIP_H = 48;
    constexpr int PAD = 3;
    const int stripStrideY = SRC_STRIP_H + 2 * PAD;

    std::vector<uint8_t> refStrip(static_cast<size_t>(stripStrideY) * static_cast<size_t>(srcW));
    std::vector<uint8_t> movStrip(static_cast<size_t>(stripStrideY) * static_cast<size_t>(srcW));
    std::vector<uint16_t> accumY(static_cast<size_t>(stripStrideY) * static_cast<size_t>(srcW));
    std::vector<uint16_t> weightY(static_cast<size_t>(stripStrideY) * static_cast<size_t>(srcW));
    std::vector<uint8_t> fusedStrip(static_cast<size_t>(stripStrideY) * static_cast<size_t>(srcW));

    const float scaleX = static_cast<float>(srcW) / static_cast<float>(dstW);
    const float scaleY = static_cast<float>(srcH) / static_cast<float>(dstH);
    const float clampedSharpen = std::max(0.0f, std::min(1.0f, static_cast<float>(sharpenStrength)));

    const int maxOutRowsPerStrip = (SRC_STRIP_H * dstH + srcH - 1) / srcH + 4;
    std::vector<uint8_t> outYStrip(static_cast<size_t>(maxOutRowsPerStrip) * static_cast<size_t>(dstW));

    for (int syStart = 0; syStart < srcH; syStart += SRC_STRIP_H) {
        const int syEnd = std::min(syStart + SRC_STRIP_H, srcH);
        const int loadStart = std::max(0, syStart - PAD);
        const int loadEnd = std::min(srcH, syEnd + PAD);
        const int loadRows = loadEnd - loadStart;
        const size_t loadBytes = static_cast<size_t>(loadRows) * static_cast<size_t>(srcW);

        env->GetByteArrayRegion(
            frameRefs[0],
            static_cast<jsize>(loadStart) * static_cast<jsize>(srcW),
            static_cast<jsize>(loadBytes),
            reinterpret_cast<jbyte*>(refStrip.data())
        );

        for (size_t i = 0; i < loadBytes; ++i) {
            accumY[i] = static_cast<uint16_t>(refStrip[i]) * 4u;
            weightY[i] = 4u;
        }

        for (int f = 1; f < safeFrames; ++f) {
            const int dx = shiftDx[f];
            const int dy = shiftDy[f];
            for (int r = 0; r < loadRows; ++r) {
                const int srcRow = clampi(loadStart + r + dy, 0, srcH - 1);
                env->GetByteArrayRegion(
                    frameRefs[f],
                    static_cast<jsize>(srcRow) * static_cast<jsize>(srcW),
                    static_cast<jsize>(srcW),
                    reinterpret_cast<jbyte*>(movStrip.data() + static_cast<size_t>(r) * srcW)
                );
            }

            // Ghost-rejected temporal blend: reject moving objects if local delta exceeds threshold
            for (int r = 0; r < loadRows; ++r) {
                const uint8_t* refR = refStrip.data() + static_cast<size_t>(r) * srcW;
                const uint8_t* movR = movStrip.data() + static_cast<size_t>(r) * srcW;
                uint16_t* accR = accumY.data() + static_cast<size_t>(r) * srcW;
                uint16_t* wR = weightY.data() + static_cast<size_t>(r) * srcW;

                for (int x = 0; x < srcW; ++x) {
                    const int mx = clampi(x + dx, 0, srcW - 1);
                    const uint8_t rv = refR[x];
                    const uint8_t mv = movR[mx];
                    const int diff = std::abs(static_cast<int>(rv) - static_cast<int>(mv));
                    if (diff < 22) {
                        const uint16_t w = (diff < 8) ? 3u : 1u;
                        accR[x] += static_cast<uint16_t>(mv) * w;
                        wR[x] += w;
                    }
                }
            }
        }

        for (size_t i = 0; i < loadBytes; ++i) {
            fusedStrip[i] = static_cast<uint8_t>((accumY[i] + (weightY[i] >> 1)) / weightY[i]);
        }

        const int dyStart = static_cast<int>(std::ceil(static_cast<float>(syStart) / scaleY));
        const int dyEnd = (syEnd == srcH)
            ? dstH
            : std::min(dstH, static_cast<int>(std::ceil(static_cast<float>(syEnd) / scaleY)));
        const int outRows = std::max(0, dyEnd - dyStart);
        if (outRows == 0) continue;

        for (int oy = 0; oy < outRows; ++oy) {
            const int dstRowAbs = dyStart + oy;
            const float fy = (static_cast<float>(dstRowAbs) + 0.5f) * scaleY - 0.5f;
            const int iy = static_cast<int>(std::floor(fy));
            const float ty = fy - static_cast<float>(iy);

            const int r0 = clampi(iy - 1 - loadStart, 0, loadRows - 1);
            const int r1 = clampi(iy     - loadStart, 0, loadRows - 1);
            const int r2 = clampi(iy + 1 - loadStart, 0, loadRows - 1);
            const int r3 = clampi(iy + 2 - loadStart, 0, loadRows - 1);

            const uint8_t* pRow0 = fusedStrip.data() + static_cast<size_t>(r0) * srcW;
            const uint8_t* pRow1 = fusedStrip.data() + static_cast<size_t>(r1) * srcW;
            const uint8_t* pRow2 = fusedStrip.data() + static_cast<size_t>(r2) * srcW;
            const uint8_t* pRow3 = fusedStrip.data() + static_cast<size_t>(r3) * srcW;

            uint8_t* dstRow = outYStrip.data() + static_cast<size_t>(oy) * static_cast<size_t>(dstW);
            const float ty2 = ty * ty;
            const float ty3 = ty2 * ty;
            const float wy0 = 0.5f * (-ty + 2.0f * ty2 - ty3);
            const float wy1 = 0.5f * (2.0f - 5.0f * ty2 + 3.0f * ty3);
            const float wy2 = 0.5f * (ty + 4.0f * ty2 - 3.0f * ty3);
            const float wy3 = 0.5f * (-ty2 + ty3);

            for (int ox = 0; ox < dstW; ++ox) {
                const float fx = (static_cast<float>(ox) + 0.5f) * scaleX - 0.5f;
                const int ix = static_cast<int>(std::floor(fx));
                const float tx = fx - static_cast<float>(ix);

                const float h0 = cubicSampleRow(pRow0, srcW, ix, tx);
                const float h1 = cubicSampleRow(pRow1, srcW, ix, tx);
                const float h2 = cubicSampleRow(pRow2, srcW, ix, tx);
                const float h3 = cubicSampleRow(pRow3, srcW, ix, tx);
                float val = h0 * wy0 + h1 * wy1 + h2 * wy2 + h3 * wy3;

                // Crisp detail recovery for 108MP texture
                if (clampedSharpen > 0.01f) {
                    const int cx = clampi(ix, 1, srcW - 2);
                    const float center = static_cast<float>(pRow1[cx]);
                    const float avgNbr = 0.25f * (pRow1[cx - 1] + pRow1[cx + 1] + pRow0[cx] + pRow2[cx]);
                    const float detail = center - avgNbr;
                    if (std::abs(detail) > 2.0f) {
                        val += detail * clampedSharpen;
                    }
                }
                dstRow[ox] = clampU8(static_cast<int>(val + 0.5f));
            }
        }

        env->SetByteArrayRegion(
            outNv21,
            static_cast<jsize>(dyStart) * static_cast<jsize>(dstW),
            static_cast<jsize>(outRows) * static_cast<jsize>(dstW),
            reinterpret_cast<const jbyte*>(outYStrip.data())
        );
    }

    // Upscale VU chroma plane in strips (bilinear smooth chroma suppresses color aliasing)
    const int srcHalfW = srcW / 2;
    const int srcHalfH = srcH / 2;
    const int dstHalfW = dstW / 2;
    const int dstHalfH = dstH / 2;
    const size_t srcYBytes = static_cast<size_t>(srcW) * static_cast<size_t>(srcH);
    const size_t dstYBytes = static_cast<size_t>(dstW) * static_cast<size_t>(dstH);

    constexpr int CHROMA_STRIP_H = 32;
    std::vector<uint8_t> srcUvStrip(static_cast<size_t>(CHROMA_STRIP_H + 2) * static_cast<size_t>(srcW));
    const int maxOutUvRows = (CHROMA_STRIP_H * dstHalfH + srcHalfH - 1) / srcHalfH + 4;
    std::vector<uint8_t> outUvStrip(static_cast<size_t>(maxOutUvRows) * static_cast<size_t>(dstW));

    for (int syStart = 0; syStart < srcHalfH; syStart += CHROMA_STRIP_H) {
        const int syEnd = std::min(syStart + CHROMA_STRIP_H, srcHalfH);
        const int loadStart = std::max(0, syStart - 1);
        const int loadEnd = std::min(srcHalfH, syEnd + 1);
        const int loadRows = loadEnd - loadStart;

        env->GetByteArrayRegion(
            frameRefs[0],
            static_cast<jsize>(srcYBytes + static_cast<size_t>(loadStart) * static_cast<size_t>(srcW)),
            static_cast<jsize>(static_cast<size_t>(loadRows) * static_cast<size_t>(srcW)),
            reinterpret_cast<jbyte*>(srcUvStrip.data())
        );

        const int dyStart = static_cast<int>(std::ceil(static_cast<float>(syStart) / scaleY));
        const int dyEnd = (syEnd == srcHalfH)
            ? dstHalfH
            : std::min(dstHalfH, static_cast<int>(std::ceil(static_cast<float>(syEnd) / scaleY)));
        const int outRows = std::max(0, dyEnd - dyStart);
        if (outRows == 0) continue;

        for (int oy = 0; oy < outRows; ++oy) {
            const float fy = (static_cast<float>(dyStart + oy) + 0.5f) * scaleY - 0.5f;
            const int iy = static_cast<int>(std::floor(fy));
            const float ty = fy - static_cast<float>(iy);
            const int r0 = clampi(iy - loadStart, 0, loadRows - 1);
            const int r1 = clampi(iy + 1 - loadStart, 0, loadRows - 1);
            const uint8_t* uv0 = srcUvStrip.data() + static_cast<size_t>(r0) * srcW;
            const uint8_t* uv1 = srcUvStrip.data() + static_cast<size_t>(r1) * srcW;
            uint8_t* dstRow = outUvStrip.data() + static_cast<size_t>(oy) * static_cast<size_t>(dstW);

            for (int ox = 0; ox < dstHalfW; ++ox) {
                const float fx = (static_cast<float>(ox) + 0.5f) * scaleX - 0.5f;
                const int ix = static_cast<int>(std::floor(fx));
                const float tx = fx - static_cast<float>(ix);
                const int x0 = clampi(ix, 0, srcHalfW - 1) * 2;
                const int x1 = clampi(ix + 1, 0, srcHalfW - 1) * 2;

                const float vTop = uv0[x0] + (uv0[x1] - uv0[x0]) * tx;
                const float vBot = uv1[x0] + (uv1[x1] - uv1[x0]) * tx;
                const float uTop = uv0[x0 + 1] + (uv0[x1 + 1] - uv0[x0 + 1]) * tx;
                const float uBot = uv1[x0 + 1] + (uv1[x1 + 1] - uv1[x0 + 1]) * tx;

                dstRow[ox * 2]     = clampU8(static_cast<int>(vTop + (vBot - vTop) * ty + 0.5f));
                dstRow[ox * 2 + 1] = clampU8(static_cast<int>(uTop + (uBot - uTop) * ty + 0.5f));
            }
        }

        env->SetByteArrayRegion(
            outNv21,
            static_cast<jsize>(dstYBytes + static_cast<size_t>(dyStart) * static_cast<size_t>(dstW)),
            static_cast<jsize>(outRows) * static_cast<jsize>(dstW),
            reinterpret_cast<const jbyte*>(outUvStrip.data())
        );
    }

    return JNI_TRUE;
}
