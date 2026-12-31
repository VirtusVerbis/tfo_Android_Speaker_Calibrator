package com.tfs.speakercalib.data

import android.content.Context
import com.tfs.speakercalib.model.SpeakerProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.util.UUID

class ProfileRepository(context: Context) {
    private val root = File(context.filesDir, "profiles").apply { mkdirs() }

    suspend fun listProfiles(): List<SpeakerProfile> = withContext(Dispatchers.IO) {
        root.listFiles()?.filter { it.extension == "json" }?.mapNotNull { file ->
            loadFromFile(file)
        }?.sortedByDescending { it.createdAt } ?: emptyList()
    }

    suspend fun loadProfile(id: String): SpeakerProfile? = withContext(Dispatchers.IO) {
        val file = File(root, "$id.json")
        if (!file.exists()) return@withContext null
        loadFromFile(file)
    }

    suspend fun updateProfile(id: String, rawJson: String): SpeakerProfile? = withContext(Dispatchers.IO) {
        val file = File(root, "$id.json")
        if (!file.exists()) return@withContext null
        file.writeText(rawJson)
        loadFromFile(file)
    }

    suspend fun deleteProfile(id: String): Boolean = withContext(Dispatchers.IO) {
        File(root, "$id.json").delete()
    }

    suspend fun saveProfile(
        title: String,
        rawJson: String,
        layoutKey: String,
    ): SpeakerProfile = withContext(Dispatchers.IO) {
        val id = UUID.randomUUID().toString().replace("-", "").take(12)
        val stored = JSONObject(rawJson).apply {
            put("created_at", Instant.now().toString())
        }
        File(root, "$id.json").writeText(stored.toString())
        val profile = SpeakerProfile(
            id = id,
            title = title,
            layout = layoutKey.toLayoutEnum(),
            createdAt = Instant.now(),
            rawJson = stored.toString(),
        )
        profile
    }

    private fun loadFromFile(file: File): SpeakerProfile? {
        return runCatching {
            val raw = file.readText()
            val json = JSONObject(raw)
            val layout = json.optString("speaker_layout", "stereo_lr")
            SpeakerProfile(
                id = file.nameWithoutExtension,
                title = json.optJSONObject("meta")?.optString("title")
                    ?: json.optString("created_at", file.nameWithoutExtension),
                layout = layout.toLayoutEnum(),
                createdAt = runCatching {
                    Instant.parse(json.optString("created_at"))
                }.getOrDefault(Instant.now()),
                rawJson = raw,
            )
        }.getOrNull()
    }

    private fun String.toLayoutEnum() = when (lowercase()) {
        "mono", "single" -> com.tfs.speakercalib.model.SpeakerLayout.Mono
        "stereo_hybrid" -> com.tfs.speakercalib.model.SpeakerLayout.StereoHybrid
        else -> com.tfs.speakercalib.model.SpeakerLayout.StereoLr
    }
}