package com.example.engine

import android.content.Context
import android.net.Uri
import com.example.data.model.CarPreset
import com.example.data.model.JobStatusResponse
import com.example.data.model.PipelineStage
import com.example.data.model.StageLog
import com.example.data.model.TextureCompression
import com.example.data.model.VehicleType
import com.example.data.storage.DownloadSaver
import com.example.data.storage.SavedPairPaths
import com.example.ui.components.PreviewModel3D
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

data class LocalGenerationResult(
    val finalStatus: JobStatusResponse,
    val dffBytes: ByteArray,
    val txdBytes: ByteArray,
    val preview3D: PreviewModel3D,
    val savedPaths: SavedPairPaths? = null
)

/**
 * Generates game-ready RenderWare 0x1803FFFF DFF + TXD pairs completely on-device
 * without requiring a PC or external GPU server.
 */
object LocalDffTxdGenerator {

    suspend fun generateOnDevice(
        context: Context,
        imageUri: Uri,
        carPreset: CarPreset,
        modelName: String,
        textureCompression: TextureCompression,
        onProgress: (JobStatusResponse) -> Unit
    ): LocalGenerationResult = withContext(Dispatchers.Default) {
        val jobId = "local_${UUID.randomUUID().toString().take(8)}"
        val safeModel = modelName.lowercase().filter { it.isLetterOrDigit() || it == '_' }.ifBlank { "custom_car" }
        val logs = mutableListOf<StageLog>()

        fun emit(stage: PipelineStage, progress: Int, message: String) {
            logs.add(StageLog(stage, message, progress))
            onProgress(
                JobStatusResponse(
                    jobId = jobId,
                    status = stage,
                    progress = progress,
                    message = message,
                    modelName = safeModel,
                    vehicleType = VehicleType.CAR,
                    carPreset = carPreset,
                    logs = logs.toList()
                )
            )
        }

        emit(PipelineStage.QUEUED, 8, "Starting on-device RenderWare pipeline...")

        // 1. Analyze photo foreground silhouette & paint + build 512x512 UV texture atlas
        emit(PipelineStage.TRIPOSR, 22, "Analyzing car silhouette, paint palette & textures...")
        val photoStyle = PhotoCarAnalyzer.analyzeAndBuildAtlas(context, imageUri)

        // 2. Build sculpted GTA SA car geometry oriented to Y+ forward, Z+ up
        emit(PipelineStage.BLENDER_CLEAN, 42, "Sculpting <12k triangle ${carPreset.label} body & wheel arches...")
        val carModel = ProceduralCarMeshBuilder.build(carPreset, photoStyle.silhouetteHeightScale)

        // 3. Split parts & wheel pivots
        emit(PipelineStage.PART_SPLIT, 58, "Mapping chassis, 4 wheel dummies & ok/dam variants...")

        // 4. Mipmaps & Mobile Texture Encoding
        emit(PipelineStage.TEXTURE_PREP, 72, "Building 512x512 mipmaps & compressing (${textureCompression.label})...")
        val mips = DxtEncoder.buildMipmapChain(photoStyle.textureAtlas, maxDim = 512)
        val useRgba = textureCompression == TextureCompression.RGBA32
        val compTag = if (useRgba) "RGBA32" else "DXT1"
        val encodedMips = mips.map { bmp ->
            if (useRgba) DxtEncoder.encodeBitmapToBgra32(bmp) else DxtEncoder.encodeBitmapToDxt1(bmp)
        }
        mips.forEach { if (!it.isRecycled) it.recycle() }

        // 5. Write DFF (0x1803FFFF)
        emit(PipelineStage.EXPORT_DFF, 84, "Writing RenderWare 0x1803FFFF DFF binary...")
        val dffBytes = RwBinaryWriter.writeDff(carModel.frames, carModel.parts, carModel.materials)

        // 6. Write TXD (0x1803FFFF)
        emit(PipelineStage.EXPORT_TXD, 91, "Writing mobile-compatible RenderWare TXD...")
        val txdBytes = RwBinaryWriter.writeTxd(
            listOf(
                TxdEntry(
                    name = "car_body_diff",
                    width = 512,
                    height = 512,
                    compression = compTag,
                    mipmaps = encodedMips
                )
            )
        )

        // 7. Validate round-trip
        emit(PipelineStage.VALIDATE, 96, "Validating RenderWare triangles, frames, pivots & TXD...")
        val extraWarnings = buildList {
            if (textureCompression == TextureCompression.PVR) {
                add("Encoded as GTA SA compatible DXT1 for universal Android GPU support.")
            }
            if (useRgba) {
                add("Uncompressed RGBA32 selected; DXT1 is recommended for lower mobile VRAM usage.")
            }
        }
        val report = RwBinaryWriter.validateGeneratedPair(dffBytes, txdBytes, extraWarnings = extraWarnings)
        if (!report.passed) {
            error("Validation failed: ${report.errors.joinToString("; ")}")
        }

        // Auto-save right away to /Download/DFFMaker/
        val savedPaths = DownloadSaver.saveRawDffAndTxdPair(
            context = context,
            modelName = safeModel,
            dffBytes = dffBytes,
            txdBytes = txdBytes
        )

        logs.add(
            StageLog(
                PipelineStage.COMPLETED,
                "Saved ${safeModel}.dff & ${safeModel}.txd to /Download/DFFMaker/",
                100
            )
        )
        val completedStatus = JobStatusResponse(
            jobId = jobId,
            status = PipelineStage.COMPLETED,
            progress = 100,
            message = "Saved ${safeModel}.dff + ${safeModel}.txd to /Download/DFFMaker/",
            modelName = safeModel,
            vehicleType = VehicleType.CAR,
            carPreset = carPreset,
            logs = logs.toList(),
            validation = report,
            dffFilename = "$safeModel.dff",
            txdFilename = "$safeModel.txd"
        )
        onProgress(completedStatus)

        LocalGenerationResult(
            finalStatus = completedStatus,
            dffBytes = dffBytes,
            txdBytes = txdBytes,
            preview3D = PreviewModel3D(
                frames = carModel.frames,
                parts = carModel.parts,
                bodyColorArgb = photoStyle.bodyColor
            ),
            savedPaths = savedPaths
        )
    }
}
