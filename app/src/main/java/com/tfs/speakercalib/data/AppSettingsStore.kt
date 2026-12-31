package com.tfs.speakercalib.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.tfs.speakercalib.model.LoudnessMakeup
import com.tfs.speakercalib.model.PlaybackTuning
import com.tfs.speakercalib.model.SpeakerLayout
import com.tfs.speakercalib.model.Voicing
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "tfs_speaker_calib_settings",
)

class AppSettingsStore(private val context: Context) {
    val speakerLayout: Flow<SpeakerLayout> = context.settingsDataStore.data.map { prefs ->
        when (prefs[LAYOUT_KEY]) {
            "mono" -> SpeakerLayout.Mono
            "stereo_lr" -> SpeakerLayout.StereoLr
            "stereo_hybrid" -> SpeakerLayout.StereoHybrid
            else -> SpeakerLayout.Auto
        }
    }

    val activeProfileId: Flow<String?> = context.settingsDataStore.data.map { prefs ->
        prefs[ACTIVE_PROFILE_KEY]
    }.distinctUntilChanged()

    val playbackTuning: Flow<PlaybackTuning> = context.settingsDataStore.data.map { prefs ->
        PlaybackTuning(
            calibrationEnabled = prefs[CALIBRATION_ENABLED_KEY] ?: true,
            fullerBass = prefs[FULLER_BASS_KEY] ?: false,
            deepBass = prefs[DEEP_BASS_KEY] ?: true,
            loudnessCompensation = prefs[LOUDNESS_COMP_KEY] ?: true,
            loudnessMakeup = loudnessFromKey(prefs[LOUDNESS_MAKEUP_KEY]),
            voicing = voicingFromKey(prefs[VOICING_KEY]),
        )
    }

    suspend fun setSpeakerLayout(layout: SpeakerLayout) {
        context.settingsDataStore.edit { prefs ->
            prefs[LAYOUT_KEY] = when (layout) {
                SpeakerLayout.Mono -> "mono"
                SpeakerLayout.StereoLr -> "stereo_lr"
                SpeakerLayout.StereoHybrid -> "stereo_hybrid"
                SpeakerLayout.Auto -> "auto"
            }
        }
    }

    suspend fun setActiveProfileId(id: String?) {
        context.settingsDataStore.edit { prefs ->
            if (id == null) {
                prefs.remove(ACTIVE_PROFILE_KEY)
            } else {
                prefs[ACTIVE_PROFILE_KEY] = id
            }
        }
    }

    suspend fun setPlaybackTuning(tuning: PlaybackTuning) {
        context.settingsDataStore.edit { prefs ->
            prefs[CALIBRATION_ENABLED_KEY] = tuning.calibrationEnabled
            prefs[FULLER_BASS_KEY] = tuning.fullerBass
            prefs[DEEP_BASS_KEY] = tuning.deepBass
            prefs[LOUDNESS_COMP_KEY] = tuning.loudnessCompensation
            prefs[LOUDNESS_MAKEUP_KEY] = tuning.loudnessMakeup.toUpstreamKey()
            prefs[VOICING_KEY] = tuning.voicing.toUpstreamKey()
        }
    }

    companion object {
        private val LAYOUT_KEY = stringPreferencesKey("speaker_layout")
        private val ACTIVE_PROFILE_KEY = stringPreferencesKey("active_profile_id")
        private val CALIBRATION_ENABLED_KEY = booleanPreferencesKey("calibration_enabled")
        private val FULLER_BASS_KEY = booleanPreferencesKey("fuller_bass")
        private val DEEP_BASS_KEY = booleanPreferencesKey("deep_bass")
        private val LOUDNESS_COMP_KEY = booleanPreferencesKey("loudness_compensation")
        private val LOUDNESS_MAKEUP_KEY = stringPreferencesKey("loudness_makeup")
        private val VOICING_KEY = stringPreferencesKey("voicing")

        private fun loudnessFromKey(key: String?): LoudnessMakeup = when (key) {
            "balanced" -> LoudnessMakeup.Balanced
            "matched" -> LoudnessMakeup.Matched
            else -> LoudnessMakeup.Protected
        }

        private fun voicingFromKey(key: String?): Voicing = when (key) {
            "warm" -> Voicing.Warm
            else -> Voicing.Neutral
        }
    }
}