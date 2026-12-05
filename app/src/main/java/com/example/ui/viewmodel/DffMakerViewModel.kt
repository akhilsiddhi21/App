package com.example.ui.viewmodel

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.PreferencesRepository
import com.example.data.model.CarPreset
import com.example.data.model.GenerationMode
import com.example.data.model.HealthResponse
import com.example.data.model.JobStatusResponse
import com.example.data.model.PhotoAngleHint
import com.example.data.model.PipelineStage
import com.example.data.model.SavedExportRecord
import com.example.data.model.TextureCompression
import com.example.data.model.VehicleLengthScale
import com.example.data.model.VehicleType
import com.example.data.network.DffMakerRepository
import com.example.data.storage.DownloadSaver
import com.example.engine.LocalDffTxdGenerator
import com.example.ui.components.PreviewModel3D
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface ServerHealthUiState {
    data object Idle : ServerHealthUiState
    data object Checking : ServerHealthUiState
    data class Online(val health: HealthResponse) : ServerHealthUiState
    data class Offline(val reason: String) : ServerHealthUiState
}

data class DffMakerUiState(
    val generationMode: GenerationMode = GenerationMode.ON_DEVICE,
    val serverUrl: String = "http://10.0.2.2:8000",
    val darkTheme: Boolean = true,
    val selectedImageUri: Uri? = null,
    val frontImageUri: Uri? = null,
    val rearImageUri: Uri? = null,
    val photoAngleHint: PhotoAngleHint = PhotoAngleHint.AUTO,
    val vehicleLengthScale: VehicleLengthScale = VehicleLengthScale.AUTO,
    val vehicleType: VehicleType = VehicleType.CAR,
    val carPreset: CarPreset = CarPreset.SEDAN,
    val modelName: String = "custom_car",
    val textureCompression: TextureCompression = TextureCompression.DXT,
    val healthState: ServerHealthUiState = ServerHealthUiState.Idle,
    val isUploading: Boolean = false,
    val uploadProgress: Float = 0f,
    val activeJob: JobStatusResponse? = null,
    val preview3D: PreviewModel3D? = null,
    val canShareLocalPair: Boolean = false,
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
    private var localGenerationJob: Job? = null
    private var lastLocalDffBytes: ByteArray? = null
    private var lastLocalTxdBytes: ByteArray? = null

    init {
        viewModelScope.launch {
            prefsRepo.prefsFlow.collect { prefs ->
                _uiState.update {
                    it.copy(
                        generationMode = prefs.generationMode,
                        serverUrl = prefs.serverUrl,
                        darkTheme = prefs.darkTheme,
                        exportHistory = prefs.exportHistory
                    )
                }
            }
        }
    }

    fun selectGenerationMode(mode: GenerationMode) {
        viewModelScope.launch {
            prefsRepo.setGenerationMode(mode)
            _uiState.update { it.copy(errorMessage = null) }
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

    fun selectFrontImage(uri: Uri?) {
        _uiState.update { it.copy(frontImageUri = uri, errorMessage = null) }
    }

    fun selectRearImage(uri: Uri?) {
        _uiState.update { it.copy(rearImageUri = uri, errorMessage = null) }
    }

    fun selectPhotoAngleHint(hint: PhotoAngleHint) {
        _uiState.update { it.copy(photoAngleHint = hint) }
    }

    fun selectVehicleLengthScale(scale: VehicleLengthScale) {
        _uiState.update { it.copy(vehicleLengthScale = scale) }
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
        localGenerationJob?.cancel()
        lastLocalDffBytes = null
        lastLocalTxdBytes = null

        if (state.generationMode == GenerationMode.ON_DEVICE) {
            runOnDeviceGeneration(
                uri = uri,
                frontUri = state.frontImageUri,
                rearUri = state.rearImageUri,
                angleHint = state.photoAngleHint,
                lengthScale = state.vehicleLengthScale,
                modelName = model,
                compression = state.textureCompression,
                onNavigateToPipeline = onNavigateToPipeline
            )
        } else {
            runRemoteServerGeneration(state.serverUrl, uri, state.vehicleType, state.carPreset, model, state.textureCompression, onNavigateToPipeline)
        }
    }

    private fun runOnDeviceGeneration(
        uri: Uri,
        frontUri: Uri?,
        rearUri: Uri?,
        angleHint: PhotoAngleHint,
        lengthScale: VehicleLengthScale,
        modelName: String,
        compression: TextureCompression,
        onNavigateToPipeline: () -> Unit
    ) {
        _uiState.update {
            it.copy(
                isUploading = false,
                uploadProgress = 0f,
                errorMessage = null,
                statusBannerMessage = null,
                lastSavedRecord = null,
                preview3D = null,
                canShareLocalPair = false,
                activeJob = JobStatusResponse(
                    jobId = "local_init",
                    status = PipelineStage.QUEUED,
                    progress = 5,
                    message = "Initializing photo-to-3D RenderWare engine...",
                    modelName = modelName,
                    vehicleType = VehicleType.CAR,
                    carPreset = CarPreset.SEDAN
                )
            )
        }
        onNavigateToPipeline()

        localGenerationJob = viewModelScope.launch {
            runCatching {
                LocalDffTxdGenerator.generateOnDevice(
                    context = getApplication(),
                    primaryImageUri = uri,
                    frontImageUri = frontUri,
                    rearImageUri = rearUri,
                    angleHint = angleHint,
                    lengthScale = lengthScale,
                    modelName = modelName,
                    textureCompression = compression,
                    onProgress = { progressJob ->
                        _uiState.update { it.copy(activeJob = progressJob) }
                    }
                )
            }.onSuccess { result ->
                lastLocalDffBytes = result.dffBytes
                lastLocalTxdBytes = result.txdBytes
                val saved = result.savedPaths
                val validation = result.finalStatus.validation
                val record = if (saved != null) {
                    SavedExportRecord(
                        jobId = result.finalStatus.jobId,
                        modelName = result.finalStatus.modelName,
                        dffPath = saved.dffPath,
                        txdPath = saved.txdPath,
                        savedAtEpochMs = System.currentTimeMillis(),
                        triangleCount = validation?.triangleCount ?: 0,
                        materialCount = validation?.materialCount ?: 0,
                        maxTextureDimension = validation?.maxTextureDimension ?: 0,
                        warningCount = validation?.warnings?.size ?: 0,
                        warnings = validation?.warnings ?: emptyList()
                    ).also { prefsRepo.addExportRecord(it) }
                } else null

                _uiState.update {
                    it.copy(
                        activeJob = result.finalStatus,
                        preview3D = result.preview3D,
                        canShareLocalPair = true,
                        lastSavedRecord = record,
                        statusBannerMessage = if (saved != null) {
                            "Saved ${result.finalStatus.modelName}.dff & ${result.finalStatus.modelName}.txd to /Download/DFFMaker/"
                        } else null
                    )
                }
            }.onFailure { err ->
                val msg = err.message ?: "On-device DFF generation failed."
                _uiState.update { state ->
                    state.copy(
                        errorMessage = msg,
                        activeJob = state.activeJob?.copy(
                            status = PipelineStage.FAILED,
                            error = msg,
                            message = msg
                        )
                    )
                }
            }
        }
    }

    private fun runRemoteServerGeneration(
        serverUrl: String,
        uri: Uri,
        vehicleType: VehicleType,
        carPreset: CarPreset,
        model: String,
        compression: TextureCompression,
        onNavigateToPipeline: () -> Unit
    ) {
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
                serverUrl = serverUrl,
                imageUri = uri,
                vehicleType = vehicleType,
                carPreset = carPreset,
                modelName = model,
                textureCompression = compression,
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
                    startPolling(serverUrl, created.jobId)
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isUploading = false,
                            uploadProgress = 0f,
                            errorMessage = "Upload failed: ${err.message ?: "Check backend URL or switch to On-Device mode."}"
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

            val localDff = lastLocalDffBytes
            val localTxd = lastLocalTxdBytes
            val saveResult = if (job.jobId.startsWith("local_") && localDff != null && localTxd != null) {
                withContext(Dispatchers.IO) {
                    runCatching {
                        DownloadSaver.saveRawDffAndTxdPair(
                            context = getApplication(),
                            modelName = job.modelName,
                            dffBytes = localDff,
                            txdBytes = localTxd
                        )
                    }
                }
            } else {
                apiRepo.downloadAndSaveBundle(state.serverUrl, job.jobId, job.modelName)
            }

            saveResult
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

    fun shareGeneratedPair(context: Context) {
        val job = _uiState.value.activeJob ?: return
        val dff = lastLocalDffBytes ?: return
        val txd = lastLocalTxdBytes ?: return
        val uris = DownloadSaver.prepareShareUris(context, job.modelName, dff, txd)
        val shareIntent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "application/octet-stream"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(shareIntent, "Share ${job.modelName}.dff + .txd"))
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
        localGenerationJob?.cancel()
    }
}
