package com.example.engine

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.example.data.model.CarPreset
import com.example.data.model.JobStatusResponse
import com.example.data.model.PhotoAngleHint
import com.example.data.model.PipelineStage
import com.example.data.model.StageLog
import com.example.data.model.TextureCompression
import com.example.data.model.VehicleLengthScale
import com.example.data.model.VehicleType
import com.example.data.storage.DownloadSaver
import com.example.data.storage.SavedPairPaths
import com.example.ui.components.PreviewModel3D
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID

data class LocalGenerationResult(
    val finalStatus: JobStatusResponse,
    val dffBytes: ByteArray,
    val txdBytes: ByteArray,
    val preview3D: PreviewModel3D,
    val savedPaths: SavedPairPaths? = null
)

/**
 * Generates photo-faithful RenderWare 0x1803FFFF DFF + TXD pairs completely on-device
 * by extracting silhouette contours, wheel circles, multi-angle width carving, and
 * projective 512x512 photo textures directly from the user's photo(s).
 */
object LocalDffTxdGenerator {

    suspend fun generateOnDevice(
        context: Context,
        primaryImageUri: Uri,
        frontImageUri: Uri? = null,
        rearImageUri: Uri? = null,
        angleHint: PhotoAngleHint = PhotoAngleHint.AUTO,
        lengthScale: VehicleLengthScale = VehicleLengthScale.AUTO,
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
                    carPreset = CarPreset.SEDAN,
                    logs = logs.toList()
                )
            )
        }

        emit(PipelineStage.QUEUED, 8, "Starting photo-to-3D RenderWare reconstruction...")

        // 1. Extract silhouette contour, wheel circles & projective photo UV atlas
        val viewCount = 1 + (if (frontImageUri != null) 1 else 0) + (if (rearImageUri != null) 1 else 0)
        emit(
            PipelineStage.TRIPOSR,
            24,
            "Extracting silhouette & projective textures from $viewCount photo${if (viewCount > 1) "s" else ""}..."
        )
        val analyzed = PhotoCarAnalyzer.analyzeAndBuildBlueprint(
            context = context,
            primaryImageUri = primaryImageUri,
            frontImageUri = frontImageUri,
            rearImageUri = rearImageUri,
            angleHint = angleHint,
            lengthScale = lengthScale
        )
        val bp = analyzed.blueprint

        // Create lightweight 128x128 preview pixel buffer from the baked 512x512 photo atlas
        val previewSize = 128
        val previewBmp = Bitmap.createScaledBitmap(analyzed.textureAtlas, previewSize, previewSize, true)
        val previewPixels = IntArray(previewSize * previewSize)
        previewBmp.getPixels(previewPixels, 0, previewSize, 0, 0, previewSize, previewSize)
        previewBmp.recycle()

        // 2. Carve 24-station 3D body mesh directly from the photo silhouette
        val dimTag = String.format(
            Locale.US,
            "%.2fm × %.2fm × %.2fm",
            bp.halfWidthMeters * 2f,
            bp.totalLengthMeters,
            bp.totalHeightMeters
        )
        emit(
            PipelineStage.BLENDER_CLEAN,
            44,
            "Carving 24-slice 3D silhouette ($dimTag • ${bp.detectedAngleLabel})..."
        )
        val carModel = ProceduralCarMeshBuilder.build(bp)

        // 3. Split GTA SA hierarchy parts & wheel axle pivots
        emit(PipelineStage.PART_SPLIT, 60, "Splitting chassis, 4 detected wheel pivots & ok/dam panels...")

        // 4. Mipmaps & Mobile Texture Encoding
        emit(PipelineStage.TEXTURE_PREP, 74, "Baking 512x512 projective photo atlas (${textureCompression.label})...")
        val mips = DxtEncoder.buildMipmapChain(analyzed.textureAtlas, maxDim = 512)
        val useRgba = textureCompression == TextureCompression.RGBA32
        val compTag = if (useRgba) "RGBA32" else "DXT1"
        val encodedMips = mips.map { bmp ->
            if (useRgba) DxtEncoder.encodeBitmapToBgra32(bmp) else DxtEncoder.encodeBitmapToDxt1(bmp)
        }
        mips.forEach { if (!it.isRecycled) it.recycle() }
        if (!analyzed.textureAtlas.isRecycled) analyzed.textureAtlas.recycle()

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
            if (frontImageUri == null || rearImageUri == null) {
                add("Tip: Add optional Front/Rear photos in Studio for real photo grille & taillights.")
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
            message = "Saved ${safeModel}.dff + ${safeModel}.txd ($dimTag) to /Download/DFFMaker/",
            modelName = safeModel,
            vehicleType = VehicleType.CAR,
            carPreset = CarPreset.SEDAN,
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
                bodyColorArgb = bp.bodyColor,
                texturePreviewPixels = previewPixels,
                texturePreviewSize = previewSize,
                subtitle = "$dimTag • ${bp.detectedAngleLabel} • Drag to orbit 360°"
            ),
            savedPaths = savedPaths
        )
    }
}
