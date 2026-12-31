package com.tfs.speakercalib.model

/** One saved calibration per physical speaker layout (fixed slots). */
enum class ProfileSlot(
    val layoutKey: String,
    val segmentLabel: String,
) {
    Mono("mono", "Single"),
    StereoLr("stereo_lr", "L+R"),
    StereoHybrid("stereo_hybrid", "Main+ear"),
    ;

    companion object {
        fun fromLayoutKey(key: String): ProfileSlot? =
            entries.find { it.layoutKey == key.lowercase().replace(' ', '_') }

        fun fromSpeakerLayout(layout: SpeakerLayout): ProfileSlot? = when (layout) {
            SpeakerLayout.Mono -> Mono
            SpeakerLayout.StereoLr -> StereoLr
            SpeakerLayout.StereoHybrid -> StereoHybrid
            SpeakerLayout.Auto -> null
        }
    }
}

data class ProfileSlotUiState(
    val slot: ProfileSlot,
    val profileId: String?,
    /** Locale-formatted created date (e.g. "Dec 31"). */
    val caption: String?,
    val profileTitle: String?,
)