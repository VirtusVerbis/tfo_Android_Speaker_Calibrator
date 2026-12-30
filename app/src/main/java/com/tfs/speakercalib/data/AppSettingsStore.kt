package com.tfs.speakercalib.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.tfs.speakercalib.model.SpeakerLayout
import kotlinx.coroutines.flow.Flow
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

    companion object {
        private val LAYOUT_KEY = stringPreferencesKey("speaker_layout")
        private val ACTIVE_PROFILE_KEY = stringPreferencesKey("active_profile_id")
    }
}