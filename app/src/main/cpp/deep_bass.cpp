#include <jni.h>
#include <cmath>

// Upstream harmonic mult when deep bass is on: 2 * scale * amount
static constexpr double kScale = 0.961275;
static constexpr double kAmount = 1.0;

extern "C" JNIEXPORT jdouble JNICALL
Java_com_tfs_speakercalib_audio_DeepBassHarmonicEngine_nativeHarmonicMult(
        JNIEnv *,
        jclass,
        jboolean enabled) {
    if (!enabled) {
        return 0.0;
    }
    return 2.0 * kScale * kAmount;
}