package com.tfs.speakercalib.audio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.tfs.speakercalib.MainActivity
import com.tfs.speakercalib.R
import com.tfs.speakercalib.data.AppSettingsStore
import com.tfs.speakercalib.data.ProfileRepository
import com.tfs.speakercalib.dsp.CalibrationBridge
import com.tfs.speakercalib.model.PlaybackTuning
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

class TuningForegroundService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var engine: DynamicsProcessingEngine? = null
    private var tuning = PlaybackTuning()
    private var bypassLevelMatchDb = 0f
    private var inputGainDb = 0f
    private var preqCutoffHz: FloatArray? = null
    private var preqGainDb: FloatArray? = null
    private var profileTitle: String? = null
    private var calibrating = false

    override fun onCreate() {
        super.onCreate()
        engine = DynamicsProcessingEngine(this).also { it.attach() }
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
            ACTION_RELOAD_PROFILE -> Unit
            ACTION_SET_CALIBRATING -> {
                calibrating = intent.getBooleanExtra(EXTRA_CALIBRATING, false)
            }
        }
        startForeground(NOTIFICATION_ID, buildNotification())
        if (intent?.action == ACTION_RELOAD_PROFILE || intent?.action == null) {
            scope.launch { reloadProfileAndApply() }
        } else {
            applyCurrent()
        }
        return START_STICKY
    }

    private suspend fun reloadProfileAndApply() {
        val settings = AppSettingsStore(this)
        val profiles = ProfileRepository(this)
        val profileId = settings.activeProfileId.first()
        if (profileId == null) {
            profileTitle = null
            bypassLevelMatchDb = 0f
            inputGainDb = 0f
            preqCutoffHz = null
            preqGainDb = null
            applyCurrent()
            return
        }
        val profile = profiles.loadProfile(profileId)
        val raw = profile?.rawJson
        if (raw == null) {
            Log.w(TAG, "Active profile $profileId missing on disk")
            applyCurrent()
            return
        }
        runCatching {
            withContext(Dispatchers.Default) {
                CalibrationBridge.init(applicationContext)
                val root = JSONObject(raw)
                profileTitle = root.optJSONObject("meta")?.optString("title")
                    ?: root.optString("created_at")
                val fit = root.optJSONObject("fit") ?: return@withContext
                val fitString = fit.toString()
                bypassLevelMatchDb = CalibrationBridge.bypassLevelMatchDb(fitString).toFloat()
                inputGainDb = fit.optDouble("net_input_gain_db", 0.0).toFloat()
                val gains = CalibrationBridge.dpPreqGains(
                    fitString,
                    DynamicsProcessingEngine.DEFAULT_BAND_COUNT,
                    root.optJSONObject("measurement")?.optInt("rate_hz", 48_000) ?: 48_000,
                )
                preqCutoffHz = gains.cutoffHz
                preqGainDb = gains.gainDb
            }
        }.onFailure { Log.e(TAG, "Failed to load profile coefficients", it) }
        applyCurrent()
    }

    private fun applyCurrent() {
        engine?.apply(
            tuning = tuning,
            bypassLevelMatchDb = bypassLevelMatchDb,
            preqCutoffHz = preqCutoffHz,
            preqGainDb = preqGainDb,
            inputGainDb = if (tuning.calibrationEnabled) inputGainDb else bypassLevelMatchDb,
        )
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification())
    }

    override fun onDestroy() {
        scope.cancel()
        engine?.release()
        engine = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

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
        const val ACTION_SET_CALIBRATING = "com.tfs.speakercalib.action.SET_CALIBRATING"
        const val EXTRA_ENABLED = "enabled"
        const val EXTRA_CALIBRATING = "calibrating"

        private const val TAG = "TuningForegroundService"
        private const val CHANNEL_ID = "tuning"
        private const val NOTIFICATION_ID = 1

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

        private fun send(context: Context, block: Intent.() -> Unit) {
            val intent = Intent(context, TuningForegroundService::class.java).apply(block)
            context.startForegroundService(intent)
        }
    }
}