package com.tfs.speakercalib.audio

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import com.tfs.speakercalib.model.SpeakerLayout

enum class ResolvedSpeakerLayout {
    Mono,
    StereoLr,
    StereoHybrid,
    Unresolved,
}

object SpeakerLayoutResolver {
    fun resolve(context: Context, selection: SpeakerLayout): ResolvedSpeakerLayout {
        return when (selection) {
            SpeakerLayout.Mono -> ResolvedSpeakerLayout.Mono
            SpeakerLayout.StereoLr -> ResolvedSpeakerLayout.StereoLr
            SpeakerLayout.StereoHybrid -> ResolvedSpeakerLayout.StereoHybrid
            SpeakerLayout.Auto -> detectBuiltIn(context)
        }
    }

    fun toLayoutKey(resolved: ResolvedSpeakerLayout): String = when (resolved) {
        ResolvedSpeakerLayout.Mono -> "mono"
        ResolvedSpeakerLayout.StereoLr -> "stereo_lr"
        ResolvedSpeakerLayout.StereoHybrid -> "stereo_hybrid"
        ResolvedSpeakerLayout.Unresolved -> "unresolved"
    }

    private fun detectBuiltIn(context: Context): ResolvedSpeakerLayout {
        val manager = context.getSystemService(AudioManager::class.java) ?: return ResolvedSpeakerLayout.Unresolved
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return ResolvedSpeakerLayout.Unresolved
        }
        val outputs = manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val speakers = outputs.filter {
            it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER ||
                it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE
        }
        if (speakers.isEmpty()) return ResolvedSpeakerLayout.Unresolved
        val channelCounts = speakers.map { maxOf(1, it.channelCounts.maxOrNull() ?: 1) }
        return when {
            channelCounts.any { it >= 2 } -> ResolvedSpeakerLayout.StereoLr
            channelCounts.all { it == 1 } -> ResolvedSpeakerLayout.Mono
            else -> ResolvedSpeakerLayout.Unresolved
        }
    }
}