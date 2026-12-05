package com.example.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class GenerationMode(val label: String, val subtitle: String) {
    @SerialName("on_device")
    ON_DEVICE("On-Device (No PC)", "Builds real RW 0x1803FFFF DFF + TXD directly on phone"),
    @SerialName("remote_server")
    REMOTE_SERVER("Remote GPU Server", "Uses TripoSR + Headless Blender FastAPI server")
}

@Serializable
enum class VehicleType(val apiValue: String, val displayLabel: String) {
    @SerialName("car")
    CAR("car", "Car (GTA SA 4-Wheel)")
}

@Serializable
enum class CarPreset(val apiValue: String, val label: String, val dimensionsHint: String) {
    @SerialName("sedan")
    SEDAN("sedan", "Auto / Sedan", "1.96 × 4.55 × 1.44 m"),
    @SerialName("coupe")
    COUPE("coupe", "Coupe / Sports", "1.98 × 4.38 × 1.32 m"),
    @SerialName("suv")
    SUV("suv", "SUV / Utility", "2.08 × 4.72 × 1.78 m")
}

@Serializable
enum class PhotoAngleHint(val label: String, val subtitle: String) {
    AUTO("Auto", "Detect angle & facing direction from photo"),
    SIDE("Side View", "Best for exact roofline, hood & wheelbases"),
    THREE_QUARTER("3/4 Angle", "Unwarps perspective + samples front fascia"),
    FRONT_REAR("Front / Rear", "Symmetric height & wide fascia focus")
}

@Serializable
enum class VehicleLengthScale(val label: String, val meters: Float) {
    AUTO("Auto (Photo)", 4.48f),
    COMPACT("Compact ~3.9m", 3.90f),
    STANDARD("Standard ~4.5m", 4.50f),
    LONG("Long ~5.1m", 5.10f)
}

@Serializable
enum class TextureCompression(val apiValue: String, val label: String, val subtitle: String) {
    @SerialName("dxt")
    DXT("dxt", "DXT1 / DXT5", "Standard GTA SA mobile & PC S3TC"),
    @SerialName("pvr")
    PVR("pvr", "PVRTC4", "PowerVR mobile (falls back to DXT)"),
    @SerialName("rgba32")
    RGBA32("rgba32", "RGBA32", "Uncompressed fallback (larger TXD)")
}

@Serializable
enum class PipelineStage(val apiValue: String, val stepLabel: String, val orderIndex: Int) {
    @SerialName("queued")
    QUEUED("queued", "Job Queued", 0),
    @SerialName("triposr")
    TRIPOSR("triposr", "TripoSR Image → 3D Mesh", 1),
    @SerialName("blender_clean")
    BLENDER_CLEAN("blender_clean", "Blender Clean, Decimate (<12k) & UV", 2),
    @SerialName("part_split")
    PART_SPLIT("part_split", "Split Car Parts & Wheel Dummies", 3),
    @SerialName("texture_prep")
    TEXTURE_PREP("texture_prep", "Resize ≤512 POT & ≤5 Materials", 4),
    @SerialName("export_dff")
    EXPORT_DFF("export_dff", "Write RenderWare DFF (0x1803FFFF)", 5),
    @SerialName("export_txd")
    EXPORT_TXD("export_txd", "Write Mobile TXD Dictionary", 6),
    @SerialName("validate")
    VALIDATE("validate", "Validate Triangles, Frames & Pivots", 7),
    @SerialName("completed")
    COMPLETED("completed", "Completed", 8),
    @SerialName("failed")
    FAILED("failed", "Failed", -1)
}

@Serializable
data class StageLog(
    val stage: PipelineStage,
    val message: String,
    val progress: Int
)

@Serializable
data class WheelPivotInfo(
    val name: String,
    val x: Float,
    val y: Float,
    val z: Float
)

@Serializable
data class ValidationReport(
    val passed: Boolean,
    @SerialName("rw_version") val rwVersion: String = "0x1803FFFF",
    @SerialName("triangle_count") val triangleCount: Int = 0,
    @SerialName("max_triangles") val maxTriangles: Int = 12000,
    @SerialName("material_count") val materialCount: Int = 0,
    @SerialName("max_materials") val maxMaterials: Int = 5,
    @SerialName("texture_count") val textureCount: Int = 0,
    @SerialName("max_texture_dimension") val maxTextureDimension: Int = 0,
    @SerialName("texture_sizes") val textureSizes: Map<String, String> = emptyMap(),
    @SerialName("texture_formats") val textureFormats: Map<String, String> = emptyMap(),
    @SerialName("frame_names") val frameNames: List<String> = emptyList(),
    @SerialName("missing_frames") val missingFrames: List<String> = emptyList(),
    @SerialName("wheel_pivots") val wheelPivots: List<WheelPivotInfo> = emptyList(),
    @SerialName("dff_size_bytes") val dffSizeBytes: Long = 0,
    @SerialName("txd_size_bytes") val txdSizeBytes: Long = 0,
    val warnings: List<String> = emptyList(),
    val errors: List<String> = emptyList()
)

@Serializable
data class JobCreateResponse(
    @SerialName("job_id") val jobId: String,
    val status: PipelineStage,
    @SerialName("model_name") val modelName: String,
    @SerialName("vehicle_type") val vehicleType: VehicleType
)

@Serializable
data class JobStatusResponse(
    @SerialName("job_id") val jobId: String,
    val status: PipelineStage,
    val progress: Int,
    val message: String,
    @SerialName("model_name") val modelName: String,
    @SerialName("vehicle_type") val vehicleType: VehicleType = VehicleType.CAR,
    @SerialName("car_preset") val carPreset: CarPreset = CarPreset.SEDAN,
    val error: String? = null,
    val logs: List<StageLog> = emptyList(),
    val validation: ValidationReport? = null,
    @SerialName("dff_filename") val dffFilename: String? = null,
    @SerialName("txd_filename") val txdFilename: String? = null
)

@Serializable
data class HealthResponse(
    val status: String,
    @SerialName("blender_available") val blenderAvailable: Boolean,
    @SerialName("blender_path") val blenderPath: String,
    @SerialName("triposr_available") val triposrAvailable: Boolean,
    @SerialName("cuda_available") val cudaAvailable: Boolean,
    @SerialName("pvrtextool_available") val pvrtextoolAvailable: Boolean,
    @SerialName("template_dff_present") val templateDffPresent: Boolean
)

@Serializable
data class SavedExportRecord(
    val jobId: String,
    val modelName: String,
    val dffPath: String,
    val txdPath: String,
    val savedAtEpochMs: Long,
    val triangleCount: Int,
    val materialCount: Int,
    val maxTextureDimension: Int,
    val warningCount: Int,
    val warnings: List<String> = emptyList()
)
