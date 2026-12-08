package com.opencensor.app.data.repository

import com.opencensor.app.core.DispatcherProvider
import com.opencensor.app.data.model.CensorConfig
import com.opencensor.app.data.model.CensorType
import com.opencensor.app.data.model.NormalizedRect
import com.opencensor.app.data.model.PersonFrameDetection
import com.opencensor.app.data.model.PersonTrack
import com.opencensor.app.data.model.SampleRatePreset
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EditorDraftStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val testDispatchers = object : DispatcherProvider {
        override val main: CoroutineDispatcher get() = Dispatchers.Unconfined
        override val default: CoroutineDispatcher get() = Dispatchers.Unconfined
        override val io: CoroutineDispatcher get() = Dispatchers.IO
    }

    private fun sampleSnapshot(positionMs: Long = 1_200L): EditorDraftSnapshot = EditorDraftSnapshot(
        videoUriString = "content://media/video/1",
        isImage = false,
        positionMs = positionMs,
        currentPageName = "CENSORING",
        hasAnalyzed = true,
        sampleRatePresetName = SampleRatePreset.MEDIUM.name,
        sampleFrameStep = 4,
        rawPersonTracks = listOf(
            PersonTrack(
                personId = 1,
                label = "Person 1",
                detections = listOf(
                    PersonFrameDetection(0L, NormalizedRect(0.2f, 0.2f, 0.4f, 0.5f), confidence = 0.9f)
                ),
                config = CensorConfig(isCensored = true, censorType = CensorType.MOSAIC, mosaicSize = 20)
            )
        ),
        selectedPersonIds = setOf(1)
    )

    @Test
    fun saveLoadAndClearDraft_roundTripsAndCleansFiles() = runTest {
        val draftsDir = tempFolder.newFolder("drafts")
        val mediaDir = tempFolder.newFolder("draft_media")
        val staleMedia = File(mediaDir, "media_old.bin").apply { writeText("old") }
        val repo = FileEditorDraftRepository(
            appContext = null,
            draftsDir = draftsDir,
            mediaCacheDir = mediaDir,
            dispatchers = testDispatchers
        )

        assertNull(repo.loadDraft())

        val snapshot = sampleSnapshot()
        repo.saveDraft(snapshot)
        val loaded = repo.loadDraft()
        assertNotNull(loaded)
        assertEquals(snapshot, loaded)

        repo.clearDraft()
        assertNull(repo.loadDraft())
        assertFalse(staleMedia.exists())
    }

    @Test
    fun loadDraft_returnsNullOnCorruptJsonInsteadOfCrashing() = runTest {
        val draftsDir = tempFolder.newFolder("drafts_corrupt")
        val mediaDir = tempFolder.newFolder("media_corrupt")
        File(draftsDir, "active_draft.json").writeText("{broken json")
        val repo = FileEditorDraftRepository(
            appContext = null,
            draftsDir = draftsDir,
            mediaCacheDir = mediaDir,
            dispatchers = testDispatchers
        )

        assertNull(repo.loadDraft())
    }

    @Test
    fun saveDraft_concurrentSavesStayValidAndNeverCorruptJson() = runTest {
        val draftsDir = tempFolder.newFolder("drafts_concurrent")
        val mediaDir = tempFolder.newFolder("media_concurrent")
        val repo = FileEditorDraftRepository(
            appContext = null,
            draftsDir = draftsDir,
            mediaCacheDir = mediaDir,
            dispatchers = testDispatchers
        )

        val jobs = (1..12).map { idx ->
            async { repo.saveDraft(sampleSnapshot(positionMs = idx * 100L)) }
        }
        jobs.awaitAll()

        val loaded = repo.loadDraft()
        assertNotNull("Concurrent saves must always leave a readable JSON draft", loaded)
    }
}
