package com.tfs.speakercalib.audio

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.tfs.speakercalib.MainActivity
import com.tfs.speakercalib.R
import com.tfs.speakercalib.data.AppSettingsStore
import com.tfs.speakercalib.data.ProfileRepository
import com.tfs.speakercalib.dsp.CalibrationBridge
import com.tfs.speakercalib.model.LoudnessMakeup
import com.tfs.speakercalib.model.PlaybackTuning
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import android.content.BroadcastReceiver
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import kotlin.coroutines.resume
import org.json.JSONObject

class TuningForegroundService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val applyMutex = Mutex()
    private var engine: CompositeApplyEngine? = null
    private var tuning = PlaybackTuning()
    private var coeffCacheKey: String? = null
    private var bypassLevelMatchDb = 0f
    private var inputGainDb = 0f
    private var preqCutoffHz: FloatArray? = null
    private var preqGainDb: FloatArray? = null
    private var profileTitle: String? = null
    private var profileJson: String? = null
    private var calibrating = false

    override fun onCreate() {
        super.onCreate()
        engine = CompositeApplyEngine(this).also { it.attach() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_SET_CALIBRATION_ENABLED -> {
                tuning = tuning.copy(
                    calibrationEnabled = intent.getBooleanExtra(EXTRA_ENABLED, true),
                )
            }
            ACTION_SET_CALIBRATING -> {
                calibrating = intent.getBooleanExtra(EXTRA_CALIBRATING, false)
                engine?.setCalibrating(calibrating)
            }
            ACTION_APPLY_TUNING -> {
                tuning = readTuningFromIntent(intent)
            }
            ACTION_RELOAD_PROFILE -> Unit
            ACTION_QUERY_TUNING_STATE -> {
                broadcastTuningState(
                    speakerCorrectionAttached = engine?.speakerCorrectionAttached == true,
                )
                return START_STICKY
            }
        }
        startForegroundWithTypes()
        when (intent?.action) {
            ACTION_RELOAD_PROFILE, null -> {
                val notifyReload = intent?.action == ACTION_RELOAD_PROFILE
                scope.launch {
                    applyMutex.withLock {
                        syncTuningFromStore()
                        reloadProfileCoefficients()
                        val attached = applyCurrent()
                        if (notifyReload) {
                            sendProfileReloadBroadcast(buildProfileReloadResult(attached))
                        }
                    }
                }
            }
            ACTION_APPLY_TUNING -> {
                scope.launch {
                    applyMutex.withLock {
                        if (requiresCoefficientReload()) {
                            reloadProfileCoefficients()
                        }
                        applyCurrent()
                    }
                }
            }
            ACTION_SET_CALIBRATION_ENABLED -> {
                scope.launch {
                    applyMutex.withLock {
                        syncTuningFromStore()
                        if (requiresCoefficientReload()) {
                            reloadProfileCoefficients()
                        }
                        applyCurrent()
                    }
                }
            }
            ACTION_SET_CALIBRATING -> {
                val calFlag = calibrating
                scope.launch {
                    applyMutex.withLock {
                        applyCurrent()
                        sendMeasurementDspAppliedBroadcast(calFlag)
                    }
                }
            }
            else -> applyCurrent()
        }
        return START_STICKY
    }

    private fun readTuningFromIntent(intent: Intent): PlaybackTuning {
        return PlaybackTuning(
            calibrationEnabled = intent.getBooleanExtra(EXTRA_CALIBRATION_ENABLED, tuning.calibrationEnabled),
            fullerBass = intent.getBooleanExtra(EXTRA_FULLER_BASS, tuning.fullerBass),
            deepBass = intent.getBooleanExtra(EXTRA_DEEP_BASS, tuning.deepBass),
            loudnessCompensation = intent.getBooleanExtra(EXTRA_LOUDNESS_COMP, tuning.loudnessCompensation),
            loudnessMakeup = makeupFromExtra(intent.getStringExtra(EXTRA_LOUDNESS_MAKEUP)),
            voicing = tuning.voicing,
        )
    }

    private suspend fun syncTuningFromStore() {
        tuning = AppSettingsStore(this).playbackTuning.first()
    }

    private fun coefficientCacheKey(profileId: String?, t: PlaybackTuning): String =
        "${profileId.orEmpty()}|${t.fullerBass}|${t.loudnessMakeup}|${t.calibrationEnabled}"

    private suspend fun requiresCoefficientReload(): Boolean {
        val profileId = AppSettingsStore(this).activeProfileId.first()
        val key = coefficientCacheKey(profileId, tuning)
        return key != coeffCacheKey || preqGainDb == null
    }

    private suspend fun reloadProfileCoefficients() {
        val settings = AppSettingsStore(this)
        val profiles = ProfileRepository(this)
        val profileId = settings.activeProfileId.first()
        coeffCacheKey = coefficientCacheKey(profileId, tuning)
        if (profileId == null) {
            profileTitle = null
            profileJson = null
            bypassLevelMatchDb = 0f
            inputGainDb = 0f
            preqCutoffHz = null
            preqGainDb = null
            engine?.setLimiterCeilingDbfs(PlaybackLimiterConfig.DEFAULT_CEILING_DBFS)
            return
        }
        val profile = profiles.loadProfile(profileId)
        val raw = profile?.rawJson
        if (raw == null) {
            Log.w(TAG, "Active profile $profileId missing on disk")
            return
        }
        profileJson = raw
        runCatching {
            withContext(Dispatchers.Default) {
                CalibrationBridge.init(applicationContext)
                val root = JSONObject(raw)
                val ceiling = root.optJSONObject("safety")
                    ?.optDouble("limiter_ceiling_dbfs", PlaybackLimiterConfig.DEFAULT_CEILING_DBFS.toDouble())
                    ?.toFloat() ?: PlaybackLimiterConfig.DEFAULT_CEILING_DBFS
                engine?.setLimiterCeilingDbfs(ceiling)
                profileTitle = root.optJSONObject("meta")?.optString("title")
                    ?: root.optString("created_at")
                val bass = CalibrationBridge.bassKey(tuning.fullerBass)
                val loudness = tuning.loudnessMakeup.toUpstreamKey()
                val effectiveFit = CalibrationBridge.effectiveFitJson(raw, bass, loudness)
                bypassLevelMatchDb = CalibrationBridge.bypassLevelMatchDb(effectiveFit).toFloat()
                val fitObj = JSONObject(effectiveFit)
                val trim = fitObj.optJSONObject("channel_trim")
                engine?.setChannelTrimDb(
                    trim?.optDouble("left_db", 0.0)?.toFloat() ?: 0f,
                    trim?.optDouble("right_db", 0.0)?.toFloat() ?: 0f,
                )
                inputGainDb = fitObj.optDouble("net_input_gain_db", 0.0).toFloat()
                val rate = root.optJSONObject("measurement")?.optInt("rate_hz", 48_000) ?: 48_000
                val gains = CalibrationBridge.dpPreqGains(
                    effectiveFit,
                    DynamicsProcessingEngine.DEFAULT_BAND_COUNT,
                    rate,
                )
                preqCutoffHz = gains.cutoffHz
                preqGainDb = gains.gainDb
                val qualityJson = root.optJSONObject("measurement")?.optJSONObject("quality")?.toString()
                val harmonic = CalibrationBridge.deepBassHarmonicParams(effectiveFit, qualityJson)
                engine?.setDeepBassHarmonicParams(DeepBassHarmonicParams.fromJson(harmonic))
                val bassShelf = fitObj.optJSONObject("bass_shelf")?.optDouble("gain_db", 0.0)?.toFloat() ?: 0f
                val linear = fitObj.optDouble("input_gain_linear", 1.0).toFloat()
                engine?.setFitGainsForLoudness(linear, bassShelf)
            }
        }.onFailure { Log.e(TAG, "Failed to load profile coefficients", it) }
    }

    private fun applyCurrent(): Boolean {
        val attached = engine?.ensureDynamicsAttached() == true
        engine?.apply(
            tuning = tuning,
            bypassLevelMatchDb = bypassLevelMatchDb,
            preqCutoffHz = preqCutoffHz,
            preqGainDb = preqGainDb,
            inputGainDb = if (tuning.calibrationEnabled) inputGainDb else bypassLevelMatchDb,
        )
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification())
        broadcastTuningState(attached)
        return attached
    }

    private fun broadcastTuningState(speakerCorrectionAttached: Boolean) {
        val snapshot = TuningStateSnapshot(
            serviceRunning = true,
            speakerCorrectionAttached = speakerCorrectionAttached,
            mbcActive = engine?.dynamicsMbcActive == true,
        )
        lastSnapshot = snapshot
        sendBroadcast(
            Intent(ACTION_TUNING_STATE).apply {
                setPackage(packageName)
                putExtra(EXTRA_SERVICE_RUNNING, true)
                putExtra(EXTRA_SPEAKER_CORRECTION_ATTACHED, speakerCorrectionAttached)
                putExtra(EXTRA_MBC_ACTIVE, snapshot.mbcActive)
            },
        )
    }

    private fun broadcastServiceStopped() {
        lastSnapshot = TuningStateSnapshot(
            serviceRunning = false,
            speakerCorrectionAttached = false,
            mbcActive = false,
        )
        sendBroadcast(
            Intent(ACTION_TUNING_STATE).apply {
                setPackage(packageName)
                putExtra(EXTRA_SERVICE_RUNNING, false)
                putExtra(EXTRA_SPEAKER_CORRECTION_ATTACHED, false)
                putExtra(EXTRA_MBC_ACTIVE, false)
            },
        )
    }

    private data class ProfileReloadResult(val ok: Boolean, val message: String)

    private suspend fun buildProfileReloadResult(dpAttached: Boolean): ProfileReloadResult {
        val profileId = AppSettingsStore(this).activeProfileId.first()
        if (!dpAttached) {
            return ProfileReloadResult(
                ok = false,
                message = "Could not re-attach EQ (DynamicsProcessing unavailable on this route).",
            )
        }
        if (profileId == null) {
            return ProfileReloadResult(
                ok = true,
                message = "EQ re-attached. No active profile — enable Sound Profile on the main screen.",
            )
        }
        if (profileJson == null || preqGainDb == null) {
            return ProfileReloadResult(
                ok = false,
                message = "Active profile could not be loaded. Try selecting it again on the main screen.",
            )
        }
        val title = profileTitle?.takeIf { it.isNotBlank() } ?: profileId
        return ProfileReloadResult(ok = true, message = "Reloaded \"$title\" and re-attached EQ.")
    }

    private fun sendProfileReloadBroadcast(result: ProfileReloadResult) {
        sendBroadcast(
            Intent(ACTION_PROFILE_RELOAD_RESULT).apply {
                setPackage(packageName)
                putExtra(EXTRA_RELOAD_OK, result.ok)
                putExtra(EXTRA_RELOAD_MESSAGE, result.message)
            },
        )
    }

    private fun sendMeasurementDspAppliedBroadcast(calibratingFlag: Boolean) {
        sendBroadcast(
            Intent(ACTION_MEASUREMENT_DSP_APPLIED).apply {
                setPackage(packageName)
                putExtra(EXTRA_CALIBRATING, calibratingFlag)
            },
        )
    }

    override fun onDestroy() {
        broadcastServiceStopped()
        scope.cancel()
        engine?.release()
        engine = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundWithTypes() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            startForeground(NOTIFICATION_ID, notification, type)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
            )
        } else {
            @Suppress("DEPRECATION")
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(): Notification {
        createChannel()
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val body = when {
            calibrating -> getString(R.string.tuning_notification_calibrating)
            !profileTitle.isNullOrBlank() -> profileTitle
            else -> getString(R.string.tuning_notification_text)
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(getString(R.string.tuning_notification_title))
            .setContentText(body)
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .build()
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.tuning_notification_title),
            NotificationManager.IMPORTANCE_LOW,
        )
        manager.createNotificationChannel(channel)
    }

    companion object {
        const val ACTION_STOP = "com.tfs.speakercalib.action.STOP"
        const val ACTION_SET_CALIBRATION_ENABLED = "com.tfs.speakercalib.action.SET_CALIBRATION"
        const val ACTION_RELOAD_PROFILE = "com.tfs.speakercalib.action.RELOAD_PROFILE"
        const val ACTION_PROFILE_RELOAD_RESULT = "com.tfs.speakercalib.action.PROFILE_RELOAD_RESULT"
        const val ACTION_TUNING_STATE = "com.tfs.speakercalib.action.TUNING_STATE"
        const val ACTION_QUERY_TUNING_STATE = "com.tfs.speakercalib.action.QUERY_TUNING_STATE"
        const val EXTRA_RELOAD_OK = "reload_ok"
        const val EXTRA_RELOAD_MESSAGE = "reload_message"
        const val EXTRA_SERVICE_RUNNING = "service_running"
        const val EXTRA_SPEAKER_CORRECTION_ATTACHED = "speaker_correction_attached"
        const val EXTRA_MBC_ACTIVE = "mbc_active"
        const val ACTION_SET_CALIBRATING = "com.tfs.speakercalib.action.SET_CALIBRATING"
        const val ACTION_MEASUREMENT_DSP_APPLIED =
            "com.tfs.speakercalib.action.MEASUREMENT_DSP_APPLIED"
        const val ACTION_APPLY_TUNING = "com.tfs.speakercalib.action.APPLY_TUNING"
        const val EXTRA_ENABLED = "enabled"
        const val EXTRA_CALIBRATING = "calibrating"
        const val EXTRA_CALIBRATION_ENABLED = "calibration_enabled"
        const val EXTRA_FULLER_BASS = "fuller_bass"
        const val EXTRA_DEEP_BASS = "deep_bass"
        const val EXTRA_LOUDNESS_COMP = "loudness_compensation"
        const val EXTRA_LOUDNESS_MAKEUP = "loudness_makeup"

        private const val TAG = "TuningForegroundService"
        private const val CHANNEL_ID = "tuning"
        private const val NOTIFICATION_ID = 1
        private const val MEASUREMENT_DSP_WAIT_MS = 3_000L

        @Volatile
        private var lastSnapshot: TuningStateSnapshot? = null

        fun peekCachedState(): TuningStateSnapshot? = lastSnapshot

        fun applySnapshotTo(intent: Intent): TuningStateSnapshot = TuningStateSnapshot(
            serviceRunning = intent.getBooleanExtra(EXTRA_SERVICE_RUNNING, false),
            speakerCorrectionAttached = intent.getBooleanExtra(EXTRA_SPEAKER_CORRECTION_ATTACHED, false),
            mbcActive = intent.getBooleanExtra(EXTRA_MBC_ACTIVE, false),
        )

        /** True when this app's FGS process is in the running-services list. */
        fun isForegroundRunning(context: Context): Boolean {
            val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            @Suppress("DEPRECATION")
            val services = manager.getRunningServices(Int.MAX_VALUE) ?: return false
            val name = TuningForegroundService::class.java.name
            return services.any { it.service.className == name }
        }

        fun requestTuningStateSync(context: Context) {
            if (!isForegroundRunning(context)) {
                lastSnapshot = TuningStateSnapshot(false, false, false)
                context.applicationContext.sendBroadcast(
                    Intent(ACTION_TUNING_STATE).apply {
                        setPackage(context.packageName)
                        putExtra(EXTRA_SERVICE_RUNNING, false)
                        putExtra(EXTRA_SPEAKER_CORRECTION_ATTACHED, false)
                        putExtra(EXTRA_MBC_ACTIVE, false)
                    },
                )
                return
            }
            send(context) { action = ACTION_QUERY_TUNING_STATE }
        }

        fun start(context: Context) {
            val intent = Intent(context, TuningForegroundService::class.java)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, TuningForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }

        fun applyTuning(context: Context, tuning: PlaybackTuning) {
            send(context) {
                action = ACTION_APPLY_TUNING
                putExtra(EXTRA_CALIBRATION_ENABLED, tuning.calibrationEnabled)
                putExtra(EXTRA_FULLER_BASS, tuning.fullerBass)
                putExtra(EXTRA_DEEP_BASS, tuning.deepBass)
                putExtra(EXTRA_LOUDNESS_COMP, tuning.loudnessCompensation)
                putExtra(EXTRA_LOUDNESS_MAKEUP, tuning.loudnessMakeup.toUpstreamKey())
            }
        }

        fun setCalibrationEnabled(context: Context, enabled: Boolean) {
            send(context) {
                action = ACTION_SET_CALIBRATION_ENABLED
                putExtra(EXTRA_ENABLED, enabled)
            }
        }

        fun reloadProfile(context: Context) {
            send(context) { action = ACTION_RELOAD_PROFILE }
        }

        fun setCalibrating(context: Context, calibrating: Boolean) {
            send(context) {
                action = ACTION_SET_CALIBRATING
                putExtra(EXTRA_CALIBRATING, calibrating)
            }
        }

        /**
         * Wait until session-0 DSP is in measurement mode (loudness contour off for checks/cals).
         * No-op with timeout if the tuning service is not running.
         */
        suspend fun setCalibratingAndWait(context: Context, calibrating: Boolean) {
            withTimeout(MEASUREMENT_DSP_WAIT_MS) {
                suspendCancellableCoroutine { cont ->
                    val app = context.applicationContext
                    val receiver = object : BroadcastReceiver() {
                        override fun onReceive(c: Context?, intent: Intent?) {
                            if (intent?.action != ACTION_MEASUREMENT_DSP_APPLIED) return
                            if (intent.getBooleanExtra(EXTRA_CALIBRATING, !calibrating) != calibrating) {
                                return
                            }
                            runCatching { app.unregisterReceiver(this) }
                            cont.resume(Unit)
                        }
                    }
                    ContextCompat.registerReceiver(
                        app,
                        receiver,
                        IntentFilter(ACTION_MEASUREMENT_DSP_APPLIED),
                        ContextCompat.RECEIVER_NOT_EXPORTED,
                    )
                    cont.invokeOnCancellation {
                        runCatching { app.unregisterReceiver(receiver) }
                    }
                    setCalibrating(context, calibrating)
                }
            }
        }

        private fun send(context: Context, block: Intent.() -> Unit) {
            val intent = Intent(context, TuningForegroundService::class.java).apply(block)
            context.startForegroundService(intent)
        }

        private fun makeupFromExtra(key: String?): LoudnessMakeup = when (key) {
            "balanced" -> LoudnessMakeup.Balanced
            "matched" -> LoudnessMakeup.Matched
            else -> LoudnessMakeup.Protected
        }
    }
}