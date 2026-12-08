package com.opencensor.app.data.repository

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import com.opencensor.app.core.DefaultDispatcherProvider
import com.opencensor.app.core.DispatcherProvider
import com.opencensor.app.core.cancellableRunCatching
import com.opencensor.app.data.model.CensorConfig
import com.opencensor.app.data.model.PersonTrack
import com.opencensor.app.data.model.SampleRatePreset
import java.io.File
import java.util.UUID
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Serializable snapshot of active editor work (tracks, per-track configs, selections, counters,
 * and current step) persisted atomically to internal storage so background process death never
 * loses user edits.
 */
@Serializable
data class EditorDraftSnapshot(
    val schemaVersion: Int = 1,
    val videoUriString: String,
    val resolvedLocalUriString: String? = null,
    val isImage: Boolean = false,
    val positionMs: Long = 0L,
    val currentPageName: String = "DETECTION",
    val hasAnalyzed: Boolean = false,
    val detectionSensitivity: Float = PersonTrack.DEFAULT_DETECTION_SENSITIVITY,
    val sampleRatePresetName: String = SampleRatePreset.MAX.name,
    val sampleFrameStep: Int = 1,
    val followSampleRatePresetName: String = SampleRatePreset.MAX.name,
    val followSampleFrameStep: Int = 1,
    val rawPersonTracks: List<PersonTrack> = emptyList(),
    val personConfigMap: Map<Int, CensorConfig> = emptyMap(),
    val selectedDetectionPersonId: Int? = null,
    val selectedPersonIds: Set<Int> = emptySet(),
    val activePresetId: String? = null,
    val nextManualIdCounter: Int = 10_000,
    val nextBrushRevisionCounter: Long = 1L
)

interface EditorDraftRepository {
    suspend fun saveDraft(snapshot: EditorDraftSnapshot)
    suspend fun loadDraft(): EditorDraftSnapshot?
    suspend fun clearDraft()
    suspend fun ensureDurableMediaUri(sourceUri: Uri): Uri
}

/**
 * File-backed [EditorDraftRepository] persisting editor drafts via atomic `.tmp` rename writes inside
 * `filesDir/drafts/` and caching transient shared `ACTION_SEND` media streams in `filesDir/draft_media/`
 * so temporary URI read grants do not expire with process death.
 */
class FileEditorDraftRepository internal constructor(
    private val appContext: Context?,
    private val draftsDir: File,
    private val mediaCacheDir: File,
    private val dispatchers: DispatcherProvider = DefaultDispatcherProvider
) : EditorDraftRepository {

    constructor(
        context: Context,
        dispatchers: DispatcherProvider = DefaultDispatcherProvider
    ) : this(
        appContext = context.applicationContext,
        draftsDir = File(context.applicationContext.filesDir, DRAFTS_DIR),
        mediaCacheDir = File(context.applicationContext.filesDir, DRAFT_MEDIA_DIR),
        dispatchers = dispatchers
    )

    private val fileMutex = Mutex()
    private val draftFile: File get() = File(draftsDir, DRAFT_FILE_NAME)

    override suspend fun saveDraft(snapshot: EditorDraftSnapshot) = withContext(dispatchers.io) {
        fileMutex.withLock {
            cancellableRunCatching {
                draftsDir.mkdirs()
                val encoded = DraftJson.encodeToString(snapshot)
                val tmpFile = File(draftsDir, "$DRAFT_FILE_NAME.tmp")
                tmpFile.writeText(encoded, Charsets.UTF_8)
                if (!tmpFile.renameTo(draftFile)) {
                    tmpFile.copyTo(draftFile, overwrite = true)
                    tmpFile.delete()
                }
                Unit
            }.onFailure { err ->
                logWarning("Failed to persist editor draft", err)
            }
            Unit
        }
    }

    override suspend fun loadDraft(): EditorDraftSnapshot? = withContext(dispatchers.io) {
        fileMutex.withLock {
            cancellableRunCatching {
                val file = draftFile
                if (!file.exists() || !file.isFile || file.length() == 0L) return@cancellableRunCatching null
                val raw = file.readText(Charsets.UTF_8)
                DraftJson.decodeFromString<EditorDraftSnapshot>(raw)
            }.onFailure { err ->
                logWarning("Failed to load editor draft", err)
            }.getOrNull()
        }
    }

    override suspend fun clearDraft() = withContext(dispatchers.io) {
        fileMutex.withLock {
            runCatching { draftFile.delete() }
            pruneOldCachedMedia(keepAbsolutePath = null)
        }
    }

    override suspend fun ensureDurableMediaUri(sourceUri: Uri): Uri = withContext(dispatchers.io) {
        val ctx = appContext ?: return@withContext sourceUri
        if (sourceUri.scheme == "file" && sourceUri.path?.startsWith(mediaCacheDir.absolutePath) == true) {
            return@withContext sourceUri
        }
        // Try taking persistable read permission first; only copy to private cache if transient.
        val hasPersistableGrant = runCatching {
            ctx.contentResolver.takePersistableUriPermission(
                sourceUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
            true
        }.getOrDefault(false)
        if (hasPersistableGrant) {
            pruneOldCachedMedia(keepAbsolutePath = null)
            return@withContext sourceUri
        }

        val mimeExt = ctx.contentResolver.getType(sourceUri)
            ?.substringAfterLast('/')
            ?.substringBefore(';')
            ?.takeIf { it.isNotBlank() && it.length <= 8 }
            ?: "bin"
        mediaCacheDir.mkdirs()
        val destFile = File(mediaCacheDir, "media_${UUID.randomUUID()}.$mimeExt")
        val copied = cancellableRunCatching {
            ctx.contentResolver.openInputStream(sourceUri)?.use { input ->
                destFile.outputStream().use { output ->
                    input.copyTo(output, bufferSize = 65_536)
                }
            } ?: 0L
        }.getOrDefault(0L)

        if (copied <= 0L) {
            runCatching { destFile.delete() }
            return@withContext sourceUri
        }
        val localUri = Uri.fromFile(destFile)
        pruneOldCachedMedia(keepAbsolutePath = destFile.absolutePath)
        localUri
    }

    private fun pruneOldCachedMedia(keepAbsolutePath: String?) {
        if (!mediaCacheDir.exists()) return
        mediaCacheDir.listFiles()?.forEach { file ->
            if (file.isFile && file.absolutePath != keepAbsolutePath) {
                runCatching { file.delete() }
            }
        }
    }

    private fun logWarning(message: String, err: Throwable) {
        if (appContext != null) {
            Log.w(TAG, message, err)
        }
    }

    private companion object {
        const val TAG = "EditorDraftRepo"
        const val DRAFTS_DIR = "drafts"
        const val DRAFT_MEDIA_DIR = "draft_media"
        const val DRAFT_FILE_NAME = "active_draft.json"
        val DraftJson = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
            encodeDefaults = true
        }
    }
}
