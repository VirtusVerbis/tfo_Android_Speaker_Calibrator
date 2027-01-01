package com.tfs.speakercalib.audio

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AudioEffect
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min
import kotlin.math.pow

/**
 * Synchronized playback + capture for calibration sweeps at 48 kHz.
 */
class MeasurementAudioIo(private val context: Context) {
    private val tag = "MeasurementAudioIo"
    val sampleRateHz: Int = 48_000

    /** Set after each [recordWhilePlaying] or [playSpeakerWarmup]. */
    var lastCaptureInfo: MeasurementCaptureInfo? = null
        private set

    /** Warmup duration attached to capture metadata until the calibrate run ends. */
    var lastWarmupDurationMs: Int = 0
        private set

    fun clearWarmupDurationForNewRun() {
        lastWarmupDurationMs = 0
    }

    /** Prefer AAudio measurement IO when the native library loads and reports support. */
    val prefersAaudio: Boolean
        get() = MeasurementIoNative.isSupported

    val unprocessedSupported: Boolean
        get() {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val supports = context.getSystemService(AudioManager::class.java)
                    ?.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED)
                if (supports == "true") return true
            }
            return false
        }

    /** Preferred Java capture source for Diagnostics; processed devices may still fall back to MIC. */
    val javaCaptureSourceLabel: String
        get() = if (unprocessedSupported) {
            "UNPROCESSED"
        } else {
            "VOICE_RECOGNITION (MIC fallback)"
        }

    /** Rough mic level in dBFS during silence (for pre-sweep quiet check). */
    suspend fun sampleAmbientRmsDb(durationMs: Int = 450): Double = withContext(Dispatchers.IO) {
        require(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED) {
            "RECORD_AUDIO not granted"
        }
        val processedPath = !unprocessedSupported
        val settleFrames = if (processedPath) {
            sampleRateHz * PROCESSED_AMBIENT_SETTLE_MS / 1000
        } else {
            0
        }
        val measureFrames = (sampleRateHz * durationMs / 1000).coerceAtLeast(1024)
        val frames = settleFrames + measureFrames
        val opened = openAudioRecord(frames)
        val scratch = ShortArray(WRITE_CHUNK_FRAMES * CHANNELS_IN)
        val buffer = ShortArray(frames * CHANNELS_IN)
        var samplesCollected = 0
        opened.record.startRecording()
        try {
            while (samplesCollected < buffer.size) {
                val read = opened.record.read(scratch, 0, scratch.size)
                if (read <= 0) break
                val copy = min(read, buffer.size - samplesCollected)
                scratch.copyInto(buffer, samplesCollected, 0, copy)
                samplesCollected += copy
            }
        } finally {
            releaseOpened(opened)
        }
        val ambientDb = if (processedPath) {
            AmbientRms.processedDbfs(buffer, samplesCollected, settleFrames)
        } else {
            AmbientRms.rawDbfs(buffer, samplesCollected)
        }
        Log.i(
            tag,
            "Ambient check unprocessed=$unprocessedSupported source=${sourceLabel(opened.source)} " +
                "dBFS=${"%.1f".format(ambientDb)} samples=$samplesCollected settle=$settleFrames",
        )
        ambientDb
    }

    /** Low-level playback through the measurement path to settle the driver (capture discarded). */
    suspend fun playSpeakerWarmup(
        durationMs: Int = WARMUP_MS_DEFAULT,
        levelDbfs: Double = -28.0,
    ): Unit = withContext(Dispatchers.IO) {
        val frames = (sampleRateHz * durationMs / 1000).coerceAtLeast(sampleRateHz / 10)
        val stereo = ShortArray(frames * CHANNELS_OUT)
        val amp = kotlin.math.min(0.08, 10.0.pow(levelDbfs / 20.0))
        var pink = 0.0
        for (i in 0 until frames) {
            pink = 0.97 * pink + 0.03 * (kotlin.random.Random.nextDouble(-1.0, 1.0))
            val sample = (pink * amp * Short.MAX_VALUE).toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
            stereo[i * 2] = sample
            stereo[i * 2 + 1] = sample
        }
        lastWarmupDurationMs = durationMs
        val scratch = File(context.cacheDir, "measurement/warmup.wav")
        recordWhilePlaying(stereo, scratch, recordLeadFrames = 0, recordTailFrames = 0)
        runCatching { scratch.delete() }
    }

    suspend fun recordWhilePlaying(
        playbackPcm16: ShortArray,
        outputFile: File,
        recordLeadFrames: Int,
        recordTailFrames: Int = 0,
    ): Unit = withContext(Dispatchers.IO) {
        require(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED) {
            "RECORD_AUDIO not granted"
        }
        if (prefersAaudio) {
            val ok = MeasurementIoNative.recordWhilePlaying(
                playbackPcm16,
                outputFile,
                recordLeadFrames,
                recordTailFrames,
                sampleRateHz,
                unprocessedSupported,
            )
            if (ok) {
                val frames = recordLeadFrames + playbackPcm16.size / CHANNELS_OUT + recordTailFrames
                lastCaptureInfo = MeasurementCaptureInfo(
                    backend = "aaudio",
                    unprocessedRequested = unprocessedSupported,
                    sampleRateHz = sampleRateHz,
                    captureFrames = frames,
                    warmupMs = lastWarmupDurationMs,
                )
                Log.d(tag, "Wrote capture (AAudio) ${outputFile.length()} bytes")
                return@withContext
            }
            Log.w(tag, "AAudio capture failed; falling back to Java IO")
        }
        val totalRecordFrames = recordLeadFrames + playbackPcm16.size / CHANNELS_OUT + recordTailFrames
        val recordBuffer = ShortArray(totalRecordFrames * CHANNELS_IN)
        val audioTrack = buildAudioTrack()
        val opened = openAudioRecord(totalRecordFrames)
        val audioRecord = opened.record
        audioTrack.play()
        audioRecord.startRecording()
        try {
            var recordIndex = 0
            val leadEnd = System.nanoTime() + (recordLeadFrames * 1_000_000_000L / sampleRateHz)
            while (System.nanoTime() < leadEnd && recordIndex < recordLeadFrames) {
                recordIndex += pumpRecord(audioRecord, recordBuffer, recordIndex, CHANNELS_IN)
            }
            var playOffset = 0
            while (playOffset < playbackPcm16.size) {
                val played = audioTrack.write(
                    playbackPcm16,
                    playOffset,
                    min(playbackPcm16.size - playOffset, WRITE_CHUNK_FRAMES * CHANNELS_OUT),
                )
                if (played > 0) {
                    playOffset += played
                }
                while (recordIndex < recordLeadFrames + playOffset / CHANNELS_OUT &&
                    recordIndex < totalRecordFrames
                ) {
                    recordIndex += pumpRecord(audioRecord, recordBuffer, recordIndex, CHANNELS_IN)
                }
            }
            val tailEnd = System.nanoTime() + (recordTailFrames * 1_000_000_000L / sampleRateHz)
            while (
                (recordTailFrames > 0 && System.nanoTime() < tailEnd) ||
                recordIndex < totalRecordFrames
            ) {
                val pumped = pumpRecord(audioRecord, recordBuffer, recordIndex, CHANNELS_IN)
                if (pumped == 0) break
                recordIndex += pumped
            }
        } finally {
            runCatching { audioTrack.stop() }
            audioTrack.release()
            releaseOpened(opened)
        }
        writeWav(outputFile, recordBuffer, sampleRateHz, CHANNELS_IN)
        lastCaptureInfo = MeasurementCaptureInfo(
            backend = "java",
            unprocessedRequested = unprocessedSupported,
            sampleRateHz = sampleRateHz,
            captureFrames = totalRecordFrames,
            warmupMs = lastWarmupDurationMs,
        )
        Log.d(tag, "Wrote capture ${outputFile.length()} bytes")
    }

    private fun pumpRecord(
        audioRecord: AudioRecord,
        buffer: ShortArray,
        frameIndex: Int,
        channels: Int,
    ): Int {
        val scratch = ShortArray(WRITE_CHUNK_FRAMES * channels)
        val read = audioRecord.read(scratch, 0, scratch.size)
        if (read <= 0) return 0
        val frames = read / channels
        val start = frameIndex * channels
        if (start + read > buffer.size) return 0
        scratch.copyInto(buffer, start, 0, read)
        return frames
    }

    private fun buildAudioTrack(): AudioTrack {
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRateHz,
            AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        val format = AudioFormat.Builder()
            .setSampleRate(sampleRateHz)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
            .build()
        return AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(format)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(minBuf.coerceAtLeast(WRITE_CHUNK_FRAMES * CHANNELS_OUT * 2))
            .build()
    }

    private fun openAudioRecord(capacityFrames: Int): OpenAudioRecord {
        if (unprocessedSupported) {
            val record = createAudioRecord(capacityFrames, MediaRecorder.AudioSource.UNPROCESSED)
            return OpenAudioRecord(record, MediaRecorder.AudioSource.UNPROCESSED)
        }
        val sources = intArrayOf(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC,
        )
        var lastFailure: Exception? = null
        for (source in sources) {
            try {
                val record = createAudioRecord(capacityFrames, source)
                if (record.state != AudioRecord.STATE_INITIALIZED) {
                    record.release()
                    Log.w(tag, "AudioRecord source=${sourceLabel(source)} not initialized")
                    continue
                }
                val effects = disableCaptureProcessing(record)
                Log.d(
                    tag,
                    "Opened processed AudioRecord source=${sourceLabel(source)} " +
                        "session=${record.audioSessionId} effects=${effects.size}",
                )
                return OpenAudioRecord(record, source, effects)
            } catch (e: Exception) {
                lastFailure = e
                Log.w(tag, "AudioRecord source=${sourceLabel(source)} failed", e)
            }
        }
        throw lastFailure ?: IllegalStateException("Could not open processed microphone")
    }

    private fun createAudioRecord(capacityFrames: Int, source: Int): AudioRecord {
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRateHz,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        val format = AudioFormat.Builder()
            .setSampleRate(sampleRateHz)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
            .build()
        return AudioRecord.Builder()
            .setAudioSource(source)
            .setAudioFormat(format)
            .setBufferSizeInBytes(
                minBuf.coerceAtLeast(capacityFrames * CHANNELS_IN * 2)
            )
            .build()
    }

    private fun disableCaptureProcessing(record: AudioRecord): List<AudioEffect> {
        val sessionId = record.audioSessionId
        if (sessionId == 0) {
            Log.d(tag, "Skip capture effects; sessionId=0")
            return emptyList()
        }
        val effects = mutableListOf<AudioEffect>()
        fun attach(effect: AudioEffect?) {
            if (effect == null) return
            runCatching { effect.enabled = false }
            effects += effect
        }
        if (AutomaticGainControl.isAvailable()) {
            attach(runCatching { AutomaticGainControl.create(sessionId) }.getOrNull())
        }
        if (NoiseSuppressor.isAvailable()) {
            attach(runCatching { NoiseSuppressor.create(sessionId) }.getOrNull())
        }
        if (AcousticEchoCanceler.isAvailable()) {
            attach(runCatching { AcousticEchoCanceler.create(sessionId) }.getOrNull())
        }
        return effects
    }

    private fun releaseOpened(opened: OpenAudioRecord) {
        runCatching { opened.record.stop() }
        opened.effects.forEach { effect ->
            runCatching { effect.release() }
        }
        opened.record.release()
    }

    private fun sourceLabel(source: Int): String = when (source) {
        MediaRecorder.AudioSource.UNPROCESSED -> "UNPROCESSED"
        MediaRecorder.AudioSource.VOICE_RECOGNITION -> "VOICE_RECOGNITION"
        MediaRecorder.AudioSource.MIC -> "MIC"
        else -> source.toString()
    }

    private data class OpenAudioRecord(
        val record: AudioRecord,
        val source: Int,
        val effects: List<AudioEffect> = emptyList(),
    )

    private fun writeWav(file: File, samples: ShortArray, rate: Int, channels: Int) {
        file.parentFile?.mkdirs()
        val dataBytes = samples.size * 2
        FileOutputStream(file).use { stream ->
            stream.write(wavHeader(dataBytes, rate, channels))
            val buffer = ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN)
            for (sample in samples) {
                buffer.clear()
                buffer.putShort(sample)
                stream.write(buffer.array())
            }
        }
    }

    private fun wavHeader(dataBytes: Int, rate: Int, channels: Int): ByteArray {
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray())
        header.putInt(36 + dataBytes)
        header.put("WAVE".toByteArray())
        header.put("fmt ".toByteArray())
        header.putInt(16)
        header.putShort(1)
        header.putShort(channels.toShort())
        header.putInt(rate)
        header.putInt(rate * channels * 2)
        header.putShort((channels * 2).toShort())
        header.putShort(16)
        header.put("data".toByteArray())
        header.putInt(dataBytes)
        return header.array()
    }

    companion object {
        private const val CHANNELS_OUT = 2
        private const val CHANNELS_IN = 1
        private const val WRITE_CHUNK_FRAMES = 1024
        const val WARMUP_MS_DEFAULT = 400
        const val WARMUP_ENABLED = true
        const val PROCESSED_AMBIENT_SETTLE_MS = 200

        fun pcm16StereoFromBytes(bytes: ByteArray): ShortArray {
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val out = ShortArray(bytes.size / 2)
            for (i in out.indices) {
                out[i] = buffer.short
            }
            return out
        }
    }
}