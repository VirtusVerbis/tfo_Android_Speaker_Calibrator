#include <jni.h>
#include <cmath>
#include <vector>

static double harmonic_sample(double x, double drive, double scale, double amount) {
    const double u = drive * x;
    const double logistic = 1.0 / (1.0 + std::exp(-2.0 * u));
    return 2.0 * scale * amount * logistic - scale * amount;
}

extern "C" JNIEXPORT jdouble JNICALL
Java_com_tfs_speakercalib_audio_DeepBassHarmonicEngine_nativeHarmonicMult(
        JNIEnv*,
        jclass,
        jdouble mult) {
    if (mult <= 0.0) {
        return 0.0;
    }
    return mult;
}

extern "C" JNIEXPORT jdouble JNICALL
Java_com_tfs_speakercalib_audio_DeepBassHarmonicEngine_nativeReferenceRms(
        JNIEnv*,
        jclass,
        jdouble knee_hz,
        jdouble strength,
        jdouble drive,
        jdouble scale,
        jdouble amount) {
    const double hz = knee_hz > 10.0 ? knee_hz : 120.0;
    const double scaleStr = strength > 0.0 ? strength : 0.65;
    const double kDrive = drive > 0.1 ? drive : 1.75;
    const double kScale = scale > 0.01 ? scale : 0.961275;
    const double kAmount = amount > 0.01 ? amount : 1.45;
    const int bins = 64;
    std::vector<double> samples;
    samples.reserve(bins);
    for (int i = 0; i < bins; ++i) {
        const double t = static_cast<double>(i) / static_cast<double>(bins - 1);
        const double freq = 30.0 + t * (hz * 2.5);
        const double x = 0.25 * std::sin(2.0 * 3.141592653589793 * freq / 48000.0 * 200.0);
        samples.push_back(harmonic_sample(x, kDrive, kScale, kAmount) * scaleStr);
    }
    double sum = 0.0;
    for (double v : samples) {
        sum += v * v;
    }
    return std::sqrt(sum / static_cast<double>(samples.size()));
}