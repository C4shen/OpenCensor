package com.opencensor.app

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.CreationExtras
import com.opencensor.app.core.DefaultDispatcherProvider
import com.opencensor.app.core.DispatcherProvider
import com.opencensor.app.core.HardwareDecoderCoordinator
import com.opencensor.app.data.repository.DataStorePresetRepository
import com.opencensor.app.data.repository.EditorDraftRepository
import com.opencensor.app.data.repository.FileEditorDraftRepository
import com.opencensor.app.data.repository.PresetRepository
import com.opencensor.app.domain.detector.VideoAnalysisManager
import com.opencensor.app.domain.render.VideoExportManager
import com.opencensor.app.service.ForegroundProcessingNotifier
import com.opencensor.app.service.ProcessingNotifier
import com.opencensor.app.ui.EditorViewModel

/**
 * Application-scoped manual dependency container keeping shared hardware decoder serialization,
 * dispatcher providers, foreground notification hooks, and repositories decoupled from UI.
 */
class AppContainer(
    val application: Application,
    val dispatchers: DispatcherProvider = DefaultDispatcherProvider,
    val hardwareDecoderCoordinator: HardwareDecoderCoordinator = HardwareDecoderCoordinator(),
    val processingNotifier: ProcessingNotifier = ForegroundProcessingNotifier(application),
    presetRepository: PresetRepository? = null,
    draftRepository: EditorDraftRepository? = null
) {
    val presetRepository: PresetRepository by lazy {
        presetRepository ?: DataStorePresetRepository(application)
    }
    val draftRepository: EditorDraftRepository by lazy {
        draftRepository ?: FileEditorDraftRepository(application, dispatchers)
    }

    fun createVideoAnalysisManager(): VideoAnalysisManager = VideoAnalysisManager(
        context = application,
        dispatchers = dispatchers,
        decoderCoordinator = hardwareDecoderCoordinator,
        processingNotifier = processingNotifier
    )

    fun createVideoExportManager(): VideoExportManager = VideoExportManager(
        context = application,
        dispatchers = dispatchers,
        decoderCoordinator = hardwareDecoderCoordinator,
        processingNotifier = processingNotifier
    )

    fun editorViewModelFactory(): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
            val savedStateHandle = extras.createSavedStateHandle()
            return EditorViewModel(
                application = application,
                savedStateHandle = savedStateHandle,
                container = this@AppContainer
            ) as T
        }
    }
}

class OpenCensorApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
