package com.tfs.speakercalib.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.tfs.speakercalib.audio.CompositeApplyEngine
import com.tfs.speakercalib.audio.MeasurementAudioIo
import com.tfs.speakercalib.audio.TuningForegroundService
import com.tfs.speakercalib.data.AppSettingsStore
import com.tfs.speakercalib.data.ProfileRepository
import com.tfs.speakercalib.dsp.CalibrationBridge
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import org.json.JSONObject

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiagnosticsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var lines by remember { mutableStateOf(listOf<String>()) }
    var reloadInProgress by remember { mutableStateOf(false) }
    var reloadMessage by remember { mutableStateOf<String?>(null) }
    var reloadOk by remember { mutableStateOf<Boolean?>(null) }

    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action != TuningForegroundService.ACTION_PROFILE_RELOAD_RESULT) return
                reloadInProgress = false
                reloadOk = intent.getBooleanExtra(TuningForegroundService.EXTRA_RELOAD_OK, false)
                reloadMessage = intent.getStringExtra(TuningForegroundService.EXTRA_RELOAD_MESSAGE)
            }
        }
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(TuningForegroundService.ACTION_PROFILE_RELOAD_RESULT),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        onDispose { context.unregisterReceiver(receiver) }
    }

    LaunchedEffect(reloadInProgress) {
        if (!reloadInProgress) return@LaunchedEffect
        delay(10_000)
        if (reloadInProgress) {
            reloadInProgress = false
            reloadOk = false
            reloadMessage =
                "No response from the sound profile service. Enable Sound Profile on the main screen and try again."
        }
    }

    LaunchedEffect(Unit) {
        val io = MeasurementAudioIo(context)
        val audioManager = context.getSystemService(AudioManager::class.java)
        val route = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .firstOrNull()?.type?.let { "output type $it" } ?: "unknown route"
        val python = runCatching {
            CalibrationBridge.init(context)
            CalibrationBridge.ping()
        }.getOrElse { "error: ${it.message}" }
        val dpProbe = CompositeApplyEngine(context).let { engine ->
            val ok = engine.attach()
            val mbc = engine.dynamicsMbcActive
            engine.release()
            ok to mbc
        }
        val profileIoLine = runCatching {
            CalibrationBridge.init(context)
            val settings = AppSettingsStore(context)
            val profiles = ProfileRepository(context)
            val activeId = settings.activeProfileId.first() ?: return@runCatching null
            val raw = profiles.loadProfile(activeId)?.rawJson ?: return@runCatching null
            val ioMeta = JSONObject(raw).optJSONObject("measurement")?.optJSONObject("io")
                ?: return@runCatching null
            val backend = ioMeta.optString("backend", "?")
            val unproc = ioMeta.optBoolean("unprocessed_requested", false)
            val warmup = ioMeta.optInt("warmup_ms", 0)
            buildString {
                append("Active profile measure: $backend, unprocessed=$unproc")
                if (warmup > 0) append(", warmup=${warmup}ms")
            }
        }.getOrNull()
        lines = buildList {
            add("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            add("Device ${Build.MANUFACTURER} ${Build.MODEL}")
            add("UNPROCESSED mic: ${io.unprocessedSupported}")
            add("Measurement IO: ${if (io.prefersAaudio) "AAudio (native)" else "Java AudioTrack/Record"}")
            profileIoLine?.let { add(it) }
            add("Audio route (first output): $route")
            add(
                "DynamicsProcessing attach: ${if (dpProbe.first) "OK" else "FAILED"}" +
                    if (dpProbe.first) " (MBC ${if (dpProbe.second) "on" else "off/fallback"})" else "",
            )
            add("Python: $python")
            add("FGS: enable from main screen before listening tests")
            add("")
            add("Turn off Dolby/DTS/sound enhancement in system settings for cleaner measure/apply.")
            add("Session-0 EQ applies to built-in speaker paths; Bluetooth may bypass effects.")
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Diagnostics") })
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            lines.forEach { line ->
                Text(line, style = MaterialTheme.typography.bodyMedium)
            }
            Text("Reload EQ", style = MaterialTheme.typography.titleSmall)
            Text(
                "Use this if music sounds flat or uncorrected after another app or system " +
                    "sound settings changed, or if you suspect session-0 effects dropped. " +
                    "Sound Profile should be enabled on the main screen first; this reloads " +
                    "the active profile from disk and re-attaches DynamicsProcessing. It does " +
                    "not fix Bluetooth or paths that bypass EQ.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
                onClick = {
                    reloadInProgress = true
                    reloadMessage = null
                    reloadOk = null
                    TuningForegroundService.reloadProfile(context.applicationContext)
                },
                enabled = !reloadInProgress,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    if (reloadInProgress) "Reloading…" else "Reload profile / re-attach EQ",
                )
            }
            reloadMessage?.let { message ->
                val color = when (reloadOk) {
                    true -> MaterialTheme.colorScheme.primary
                    false -> MaterialTheme.colorScheme.error
                    null -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                Text(message, style = MaterialTheme.typography.bodyMedium, color = color)
            }
            Button(onClick = onBack, modifier = Modifier.fillMaxWidth()) {
                Text("Back")
            }
        }
    }
}