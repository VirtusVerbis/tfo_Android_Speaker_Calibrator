package com.tfs.speakercalib

import com.chaquo.python.android.PyApplication
import com.tfs.speakercalib.dsp.CalibrationBridge

class SpeakerCalibApplication : PyApplication() {
    override fun onCreate() {
        super.onCreate()
        CalibrationBridge.markReadyAfterPlatformStart()
    }
}