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
import com.tfs.speakercalib.model.ProfileSlot
import com.tfs.speakercalib.model.SpeakerLayout
import com.tfs.speakercalib.model.Voicing
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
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

    val graphicEqOverlayEnabled: Flow<Boolean> = context.settingsDataStore.data.map { prefs ->
        prefs[GRAPHIC_EQ_OVERLAY_KEY] ?: true
    }.distinctUntilChanged()

    val spectrumScale: Flow<com.tfs.speakercalib.ui.chart.SpectrumScale> =
        context.settingsDataStore.data.map { prefs ->
            com.tfs.speakercalib.ui.chart.SpectrumScale.fromStorageKey(prefs[SPECTRUM_SCALE_KEY])
        }.distinctUntilChanged()

    val spectrumRainbowEnabled: Flow<Boolean> = context.settingsDataStore.data.map { prefs ->
        prefs[SPECTRUM_RAINBOW_KEY] ?: false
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

    suspend fun getProfileSlotId(slot: ProfileSlot): String? =
        context.settingsDataStore.data.first()[slot.preferencesKey]

    suspend fun setProfileSlotId(slot: ProfileSlot, profileId: String) {
        context.settingsDataStore.edit { prefs ->
            prefs[slot.preferencesKey] = profileId
        }
    }

    suspend fun clearProfileSlotId(slot: ProfileSlot) {
        context.settingsDataStore.edit { prefs ->
            prefs.remove(slot.preferencesKey)
        }
    }

    suspend fun setGraphicEqOverlayEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { prefs ->
            prefs[GRAPHIC_EQ_OVERLAY_KEY] = enabled
        }
    }

    suspend fun setSpectrumScale(scale: com.tfs.speakercalib.ui.chart.SpectrumScale) {
        context.settingsDataStore.edit { prefs ->
            prefs[SPECTRUM_SCALE_KEY] = scale.toStorageKey()
        }
    }

    suspend fun setSpectrumRainbowEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { prefs ->
            prefs[SPECTRUM_RAINBOW_KEY] = enabled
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
        private val GRAPHIC_EQ_OVERLAY_KEY = booleanPreferencesKey("graphic_eq_overlay_enabled")
        private val SPECTRUM_SCALE_KEY = stringPreferencesKey("spectrum_scale")
        private val SPECTRUM_RAINBOW_KEY = booleanPreferencesKey("spectrum_rainbow_enabled")
        private val LOUDNESS_MAKEUP_KEY = stringPreferencesKey("loudness_makeup")
        private val VOICING_KEY = stringPreferencesKey("voicing")
        private val SLOT_MONO_KEY = stringPreferencesKey("profile_slot_mono")
        private val SLOT_STEREO_LR_KEY = stringPreferencesKey("profile_slot_stereo_lr")
        private val SLOT_STEREO_HYBRID_KEY = stringPreferencesKey("profile_slot_stereo_hybrid")

        private val ProfileSlot.preferencesKey
            get() = when (this) {
                ProfileSlot.Mono -> SLOT_MONO_KEY
                ProfileSlot.StereoLr -> SLOT_STEREO_LR_KEY
                ProfileSlot.StereoHybrid -> SLOT_STEREO_HYBRID_KEY
            }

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