#include <jni.h>
#include <cmath>
#include <vector>

static constexpr double kScale = 0.961275;
static constexpr double kAmount = 1.45;
static constexpr double kDrive = 1.75;

/** bankstown-style logistic saturation sample (reference / tuning). */
static double harmonic_sample(double x) {
    const double u = kDrive * x;
    const double logistic = 1.0 / (1.0 + std::exp(-2.0 * u));
    return 2.0 * kScale * kAmount * logistic - kScale * kAmount;
}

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

extern "C" JNIEXPORT jdouble JNICALL
Java_com_tfs_speakercalib_audio_DeepBassHarmonicEngine_nativeReferenceRms(
        JNIEnv *,
        jclass,
        jdouble knee_hz,
        jdouble strength) {
    const double hz = knee_hz > 10.0 ? knee_hz : 120.0;
    const double scale = strength > 0.0 ? strength : 0.65;
    const int bins = 64;
  std::vector<double> samples;
    samples.reserve(bins);
    for (int i = 0; i < bins; ++i) {
        const double t = static_cast<double>(i) / static_cast<double>(bins - 1);
        const double freq = 30.0 + t * (hz * 2.5);
        const double x = 0.25 * std::sin(2.0 * 3.141592653589793 * freq / 48000.0 * 200.0);
        samples.push_back(harmonic_sample(x) * scale);
    }
    double sum = 0.0;
    for (double v : samples) {
        sum += v * v;
    }
    return std::sqrt(sum / static_cast<double>(samples.size()));
}