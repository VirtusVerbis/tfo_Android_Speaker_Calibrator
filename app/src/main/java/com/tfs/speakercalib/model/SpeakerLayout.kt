package com.tfs.speakercalib.model

/** How sweeps and per-channel fits are scheduled. */
enum class SpeakerLayout(val displayName: String) {
    Auto("Auto"),
    Mono("Single speaker"),
    StereoLr("Dual (L + R)"),
    StereoHybrid("Dual (main + earpiece)"),
    ;

    fun isStereo(): Boolean = this == StereoLr || this == StereoHybrid
}