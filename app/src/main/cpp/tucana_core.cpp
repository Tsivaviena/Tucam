#include <jni.h>
#include <cstdint>

#if defined(__aarch64__) || defined(__ARM_NEON)
#include <arm_neon.h>
#define TUCANA_HAS_NEON 1
#else
#define TUCANA_HAS_NEON 0
#endif

extern "C" JNIEXPORT jint JNICALL
Java_com_example_camera_turbo_TucanaNativeSuite_nativeCoreEngineInfo(
    JNIEnv* /* env */,
    jclass /* clazz */
) {
    // Version 3.0.0 encoded as 300; bit 16 indicates ARM64 NEON SIMD active
    return 300 | (TUCANA_HAS_NEON << 16);
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_example_camera_turbo_TucanaNativeSuite_nativeCoreBenchNeon(
    JNIEnv* env,
    jclass /* clazz */,
    jbyteArray data,
    jint length
) {
    if (!data || length <= 0) return 0L;
    const jsize arrLen = env->GetArrayLength(data);
    const int n = length < arrLen ? length : arrLen;
    jbyte* ptr = env->GetByteArrayElements(data, nullptr);
    if (!ptr) return 0L;

    const auto* u8 = reinterpret_cast<const uint8_t*>(ptr);
    uint64_t acc = 0ULL;
    int i = 0;

#if TUCANA_HAS_NEON
    uint32x4_t vSum = vdupq_n_u32(0);
    for (; i + 16 <= n; i += 16) {
        uint8x16_t v = vld1q_u8(u8 + i);
        uint16x8_t p16 = vpaddlq_u8(v);
        vSum = vpadalq_u16(vSum, p16);
    }
    uint32_t lanes[4];
    vst1q_u32(lanes, vSum);
    acc += static_cast<uint64_t>(lanes[0]) + lanes[1] + lanes[2] + lanes[3];
#endif

    for (; i < n; ++i) {
        acc += u8[i];
    }

    env->ReleaseByteArrayElements(data, ptr, JNI_ABORT);
    return static_cast<jlong>(acc);
}
