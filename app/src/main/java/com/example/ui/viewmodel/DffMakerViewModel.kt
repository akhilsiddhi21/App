package com.example.ui.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.PreferencesRepository
import com.example.data.model.CarPreset
import com.example.data.model.HealthResponse
import com.example.data.model.JobStatusResponse
import com.example.data.model.PipelineStage
import com.example.data.model.SavedExportRecord
import com.example.data.model.TextureCompression
import com.example.data.model.VehicleType
import com.example.data.network.DffMakerRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

sealed interface ServerHealthUiState {
    data object Idle : ServerHealthUiState
    data object Checking : ServerHealthUiState
    data class Online(val health: HealthResponse) : ServerHealthUiState
    data class Offline(val reason: String) : ServerHealthUiState
}

data class DffMakerUiState(
    val serverUrl: String = "http://10.0.2.2:8000",
    val darkTheme: Boolean = true,
    val selectedImageUri: Uri? = null,
    val vehicleType: VehicleType = VehicleType.CAR,
    val carPreset: CarPreset = CarPreset.SEDAN,
    val modelName: String = "custom_car",
    val textureCompression: TextureCompression = TextureCompression.DXT,
    val healthState: ServerHealthUiState = ServerHealthUiState.Idle,
    val isUploading: Boolean = false,
    val uploadProgress: Float = 0f,
    val activeJob: JobStatusResponse? = null,
    val isDownloading: Boolean = false,
    val lastSavedRecord: SavedExportRecord? = null,
    val exportHistory: List<SavedExportRecord> = emptyList(),
    val errorMessage: String? = null,
    val statusBannerMessage: String? = null
)

class DffMakerViewModel(application: Application) : AndroidViewModel(application) {
    private val prefsRepo = PreferencesRepository(application)
    private val apiRepo = DffMakerRepository(application)

    private val _uiState = MutableStateFlow(DffMakerUiState())
    val uiState: StateFlow<DffMakerUiState> = _uiState.asStateFlow()

    private var pollingJob: Job? = null

    init {
        viewModelScope.launch {
            prefsRepo.prefsFlow.collect { prefs ->
                _uiState.update {
                    it.copy(
                        serverUrl = prefs.serverUrl,
                        darkTheme = prefs.darkTheme,
                        exportHistory = prefs.exportHistory
                    )
                }
            }
        }
    }

    fun selectImage(uri: Uri) {
        _uiState.update {
            it.copy(
                selectedImageUri = uri,
                errorMessage = null,
                statusBannerMessage = null
            )
        }
    }

    fun selectCarPreset(preset: CarPreset) {
        _uiState.update { it.copy(carPreset = preset) }
    }

    fun updateModelName(input: String) {
        val sanitized = input.lowercase().filter { it.isLetterOrDigit() || it == '_' }.take(24)
        _uiState.update { it.copy(modelName = sanitized) }
    }

    fun selectTextureCompression(comp: TextureCompression) {
        _uiState.update { it.copy(textureCompression = comp) }
    }

    fun toggleDarkTheme() {
        val next = !_uiState.value.darkTheme
        viewModelScope.launch { prefsRepo.setDarkTheme(next) }
    }

    fun updateAndTestServerUrl(newUrl: String) {
        val cleaned = newUrl.trim().trimEnd('/')
        if (!cleaned.startsWith("http://") && !cleaned.startsWith("https://")) {
            _uiState.update {
                it.copy(healthState = ServerHealthUiState.Offline("URL must start with http:// or https://"))
            }
            return
        }
        viewModelScope.launch {
            prefsRepo.setServerUrl(cleaned)
            testServerConnection(cleaned)
        }
    }

    fun testServerConnection(overrideUrl: String? = null) {
        val url = overrideUrl ?: _uiState.value.serverUrl
        viewModelScope.launch {
            _uiState.update { it.copy(healthState = ServerHealthUiState.Checking) }
            apiRepo.checkHealth(url)
                .onSuccess { health ->
                    _uiState.update { it.copy(healthState = ServerHealthUiState.Online(health)) }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            healthState = ServerHealthUiState.Offline(
                                err.message ?: "Unable to reach DFF Maker server"
                            )
                        )
                    }
                }
        }
    }

    fun startGeneration(onNavigateToPipeline: () -> Unit) {
        val state = _uiState.value
        val uri = state.selectedImageUri
        if (uri == null) {
            _uiState.update { it.copy(errorMessage = "Select a reference car photo from your gallery first.") }
            return
        }
        val model = state.modelName.ifBlank { "custom_car" }

        pollingJob?.cancel()
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isUploading = true,
                    uploadProgress = 0f,
                    errorMessage = null,
                    statusBannerMessage = null,
                    lastSavedRecord = null,
                    activeJob = null
                )
            }

            val submitResult = apiRepo.submitJob(
                serverUrl = state.serverUrl,
                imageUri = uri,
                vehicleType = state.vehicleType,
                carPreset = state.carPreset,
                modelName = model,
                textureCompression = state.textureCompression,
                onUploadProgress = { fraction ->
                    _uiState.update { it.copy(uploadProgress = fraction) }
                }
            )

            submitResult
                .onSuccess { created ->
                    _uiState.update {
                        it.copy(
                            isUploading = false,
                            uploadProgress = 1f,
                            activeJob = JobStatusResponse(
                                jobId = created.jobId,
                                status = created.status,
                                progress = 5,
                                message = "Queued on server...",
                                modelName = created.modelName,
                                vehicleType = created.vehicleType
                            )
                        )
                    }
                    onNavigateToPipeline()
                    startPolling(state.serverUrl, created.jobId)
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isUploading = false,
                            uploadProgress = 0f,
                            errorMessage = "Upload failed: ${err.message ?: "Check backend URL and server status."}"
                        )
                    }
                }
        }
    }

    private fun startPolling(serverUrl: String, jobId: String) {
        pollingJob?.cancel()
        pollingJob = viewModelScope.launch {
            var consecutiveFailures = 0
            while (isActive) {
                val res = apiRepo.fetchStatus(serverUrl, jobId)
                res.onSuccess { status ->
                    consecutiveFailures = 0
                    _uiState.update { it.copy(activeJob = status, errorMessage = status.error) }
                    if (status.status == PipelineStage.COMPLETED || status.status == PipelineStage.FAILED) {
                        return@launch
                    }
                }.onFailure { err ->
                    consecutiveFailures++
                    if (consecutiveFailures >= 5) {
                        _uiState.update {
                            it.copy(errorMessage = "Lost connection while polling job: ${err.message}")
                        }
                        return@launch
                    }
                }
                delay(1200L)
            }
        }
    }

    fun downloadAndSaveToDownloads() {
        val state = _uiState.value
        val job = state.activeJob ?: return
        if (job.status != PipelineStage.COMPLETED || state.isDownloading) return

        viewModelScope.launch {
            _uiState.update { it.copy(isDownloading = true, errorMessage = null, statusBannerMessage = null) }
            apiRepo.downloadAndSaveBundle(state.serverUrl, job.jobId, job.modelName)
                .onSuccess { paths ->
                    val validation = job.validation
                    val record = SavedExportRecord(
                        jobId = job.jobId,
                        modelName = job.modelName,
                        dffPath = paths.dffPath,
                        txdPath = paths.txdPath,
                        savedAtEpochMs = System.currentTimeMillis(),
                        triangleCount = validation?.triangleCount ?: 0,
                        materialCount = validation?.materialCount ?: 0,
                        maxTextureDimension = validation?.maxTextureDimension ?: 0,
                        warningCount = validation?.warnings?.size ?: 0,
                        warnings = validation?.warnings ?: emptyList()
                    )
                    prefsRepo.addExportRecord(record)
                    _uiState.update {
                        it.copy(
                            isDownloading = false,
                            lastSavedRecord = record,
                            statusBannerMessage = "Saved ${job.modelName}.dff & ${job.modelName}.txd to /Download/DFFMaker/"
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isDownloading = false,
                            errorMessage = "Save failed: ${err.message ?: "Unable to write files to Downloads."}"
                        )
                    }
                }
        }
    }

    fun deleteHistoryItem(jobId: String) {
        viewModelScope.launch { prefsRepo.removeExportRecord(jobId) }
    }

    fun dismissError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    override fun onCleared() {
        super.onCleared()
        pollingJob?.cancel()
    }
}
