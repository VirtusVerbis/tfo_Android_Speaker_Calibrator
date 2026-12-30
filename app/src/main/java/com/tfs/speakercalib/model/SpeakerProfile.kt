package com.tfs.speakercalib.model

import java.time.Instant

/** Active calibration file (upstream JSON shape embedded when present). */
data class SpeakerProfile(
    val id: String,
    val title: String,
    val layout: SpeakerLayout,
    val createdAt: Instant = Instant.now(),
    val androidRouteId: String? = null,
    /** Serialized upstream profile / fit JSON for Chaquopy apply pipeline. */
    val rawJson: String? = null,
)