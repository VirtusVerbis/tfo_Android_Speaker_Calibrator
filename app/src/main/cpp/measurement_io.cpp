#include <aaudio/AAudio.h>
#include <android/log.h>
#include <algorithm>
#include <cstdint>
#include <fstream>
#include <jni.h>
#include <vector>

#define LOG_TAG "MeasurementIoNative"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

static void writeWavHeader(std::ostream& out, uint32_t dataBytes, int rate, int channels) {
    out.write("RIFF", 4);
    uint32_t chunkSize = 36 + dataBytes;
    out.write(reinterpret_cast<const char*>(&chunkSize), 4);
    out.write("WAVE", 4);
    out.write("fmt ", 4);
    uint32_t fmtSize = 16;
    uint16_t audioFormat = 1;
    uint16_t numChannels = static_cast<uint16_t>(channels);
    uint32_t sampleRate = static_cast<uint32_t>(rate);
    uint16_t bitsPerSample = 16;
    uint16_t blockAlign = static_cast<uint16_t>(channels * bitsPerSample / 8);
    uint32_t byteRate = sampleRate * blockAlign;
    out.write(reinterpret_cast<const char*>(&fmtSize), 4);
    out.write(reinterpret_cast<const char*>(&audioFormat), 2);
    out.write(reinterpret_cast<const char*>(&numChannels), 2);
    out.write(reinterpret_cast<const char*>(&sampleRate), 4);
    out.write(reinterpret_cast<const char*>(&byteRate), 4);
    out.write(reinterpret_cast<const char*>(&blockAlign), 2);
    out.write(reinterpret_cast<const char*>(&bitsPerSample), 2);
    out.write("data", 4);
    out.write(reinterpret_cast<const char*>(&dataBytes), 4);
}

static int pumpInput(AAudioStream* in, int16_t* captureMono, int totalFrames, int frameIndex) {
    int16_t scratch[1024];
    while (frameIndex < totalFrames) {
        const int want = std::min(1024, totalFrames - frameIndex);
        const auto read = AAudioStream_read(in, scratch, want, 0);
        if (read <= 0) {
            break;
        }
        for (int i = 0; i < read; ++i) {
            captureMono[frameIndex + i] = scratch[i];
        }
        frameIndex += static_cast<int>(read);
    }
    return frameIndex;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_tfs_speakercalib_audio_MeasurementIoNative_isSupportedNative(JNIEnv*, jclass) {
#if __ANDROID_API__ >= 29
    return AAudio_isAAudioSupported() == AAUDIO_OK ? JNI_TRUE : JNI_FALSE;
#else
    return JNI_TRUE;
#endif
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_tfs_speakercalib_audio_MeasurementIoNative_recordWhilePlayingNative(
        JNIEnv* env,
        jclass,
        jshortArray playbackStereo,
        jstring outputPath,
        jint leadFrames,
        jint tailFrames,
        jint sampleRate,
        jboolean useUnprocessedMic) {
    const jsize playSamples = env->GetArrayLength(playbackStereo);
    if (playSamples <= 0 || (playSamples % 2) != 0) {
        return JNI_FALSE;
    }
    const int playFrames = static_cast<int>(playSamples / 2);
    const int totalRecordFrames = leadFrames + playFrames + tailFrames;
    std::vector<int16_t> capture(static_cast<size_t>(totalRecordFrames));

    jshort* playData = env->GetShortArrayElements(playbackStereo, nullptr);
    if (!playData) {
        return JNI_FALSE;
    }

    AAudioStreamBuilder* outBuilder = nullptr;
    AAudioStreamBuilder* inBuilder = nullptr;
    AAudioStream* outStream = nullptr;
    AAudioStream* inStream = nullptr;
    bool ok = false;

    auto cleanup = [&]() {
        if (outStream) {
            AAudioStream_requestStop(outStream);
            AAudioStream_close(outStream);
        }
        if (inStream) {
            AAudioStream_requestStop(inStream);
            AAudioStream_close(inStream);
        }
        if (outBuilder) {
            AAudioStreamBuilder_delete(outBuilder);
        }
        if (inBuilder) {
            AAudioStreamBuilder_delete(inBuilder);
        }
        env->ReleaseShortArrayElements(playbackStereo, playData, JNI_ABORT);
    };

    if (AAudio_createStreamBuilder(&outBuilder) != AAUDIO_OK ||
        AAudio_createStreamBuilder(&inBuilder) != AAUDIO_OK) {
        cleanup();
        return JNI_FALSE;
    }

    AAudioStreamBuilder_setDirection(outBuilder, AAUDIO_DIRECTION_OUTPUT);
    AAudioStreamBuilder_setPerformanceMode(outBuilder, AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
    AAudioStreamBuilder_setSharingMode(outBuilder, AAUDIO_SHARING_MODE_SHARED);
    AAudioStreamBuilder_setFormat(outBuilder, AAUDIO_FORMAT_PCM_I16);
    AAudioStreamBuilder_setChannelCount(outBuilder, 2);
    AAudioStreamBuilder_setSampleRate(outBuilder, sampleRate);
    AAudioStreamBuilder_setUsage(outBuilder, AAUDIO_USAGE_MEDIA);
    AAudioStreamBuilder_setContentType(outBuilder, AAUDIO_CONTENT_TYPE_MUSIC);

    AAudioStreamBuilder_setDirection(inBuilder, AAUDIO_DIRECTION_INPUT);
    AAudioStreamBuilder_setPerformanceMode(inBuilder, AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
    AAudioStreamBuilder_setSharingMode(inBuilder, AAUDIO_SHARING_MODE_SHARED);
    AAudioStreamBuilder_setFormat(inBuilder, AAUDIO_FORMAT_PCM_I16);
    AAudioStreamBuilder_setChannelCount(inBuilder, 1);
    AAudioStreamBuilder_setSampleRate(inBuilder, sampleRate);
    AAudioStreamBuilder_setInputPreset(
            inBuilder,
            useUnprocessedMic ? AAUDIO_INPUT_PRESET_UNPROCESSED
                              : AAUDIO_INPUT_PRESET_VOICE_RECOGNITION);

    if (AAudioStreamBuilder_openStream(outBuilder, &outStream) != AAUDIO_OK ||
        AAudioStreamBuilder_openStream(inBuilder, &inStream) != AAUDIO_OK) {
        LOGE("Failed to open AAudio streams");
        cleanup();
        return JNI_FALSE;
    }

    AAudioStream_requestStart(inStream);
    AAudioStream_requestStart(outStream);

    int recordFrame = pumpInput(inStream, capture.data(), totalRecordFrames, 0);
    while (recordFrame < leadFrames) {
        recordFrame = pumpInput(inStream, capture.data(), leadFrames, recordFrame);
    }

    int playFrame = 0;
    while (playFrame < playFrames) {
        const int chunk = std::min(1024, playFrames - playFrame);
        const auto written = AAudioStream_write(
                outStream,
                playData + static_cast<ptrdiff_t>(playFrame) * 2,
                chunk,
                0);
        if (written <= 0) {
            break;
        }
        playFrame += static_cast<int>(written);
        const int target = std::min(leadFrames + playFrame, totalRecordFrames);
        while (recordFrame < target) {
            recordFrame = pumpInput(inStream, capture.data(), target, recordFrame);
        }
    }

    while (recordFrame < totalRecordFrames) {
        recordFrame = pumpInput(inStream, capture.data(), totalRecordFrames, recordFrame);
    }

    const char* path = env->GetStringUTFChars(outputPath, nullptr);
    if (path) {
        std::ofstream out(path, std::ios::binary);
        if (out) {
            const uint32_t dataBytes =
                    static_cast<uint32_t>(capture.size() * sizeof(int16_t));
            writeWavHeader(out, dataBytes, sampleRate, 1);
            out.write(reinterpret_cast<const char*>(capture.data()), dataBytes);
            ok = out.good();
        }
        env->ReleaseStringUTFChars(outputPath, path);
    }

    cleanup();
    return ok ? JNI_TRUE : JNI_FALSE;
}