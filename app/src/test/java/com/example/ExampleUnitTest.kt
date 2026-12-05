package com.example

import com.example.data.model.CarPreset
import com.example.data.model.JobStatusResponse
import com.example.data.model.PipelineStage
import com.example.engine.ProceduralCarMeshBuilder
import com.example.engine.RwBinaryWriter
import com.example.engine.TxdEntry
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `job status json deserializes validation report`() {
        val sampleJson = """
            {
              "job_id": "abc123",
              "status": "completed",
              "progress": 100,
              "message": "Ready",
              "model_name": "elegy",
              "vehicle_type": "car",
              "car_preset": "sedan",
              "validation": {
                "passed": true,
                "rw_version": "0x1803FFFF",
                "triangle_count": 9420,
                "max_triangles": 12000,
                "material_count": 2,
                "max_materials": 5,
                "texture_count": 1,
                "max_texture_dimension": 512,
                "warnings": ["High poly rear bumper"]
              }
            }
        """.trimIndent()
        val parsed = json.decodeFromString<JobStatusResponse>(sampleJson)
        assertEquals(PipelineStage.COMPLETED, parsed.status)
        assertTrue(parsed.validation?.passed == true)
        assertEquals(9420, parsed.validation?.triangleCount)
        assertEquals(512, parsed.validation?.maxTextureDimension)
    }

    @Test
    fun `on-device RenderWare DFF and TXD binary round-trip passes validation`() {
        val blueprint = com.example.engine.PhotoCarAnalyzer.buildDefaultBlueprint()
        val car = ProceduralCarMeshBuilder.build(blueprint)
        val dffBytes = RwBinaryWriter.writeDff(car.frames, car.parts, car.materials)
        val dxt1Mip512 = ByteArray(131072) // (512/4)*(512/4)*8 bytes
        val txdBytes = RwBinaryWriter.writeTxd(
            listOf(
                TxdEntry(
                    name = "car_body_diff",
                    width = 512,
                    height = 512,
                    compression = "DXT1",
                    mipmaps = listOf(dxt1Mip512)
                )
            )
        )

        val report = RwBinaryWriter.validateGeneratedPair(dffBytes, txdBytes)
        assertTrue("Expected valid DFF+TXD pair, errors=${report.errors}", report.passed)
        assertEquals("0x1803FFFF", report.rwVersion)
        assertTrue("Triangles ${report.triangleCount} must be under 12000", report.triangleCount in 100 until 12000)
        assertTrue("Materials ${report.materialCount} must be <= 5", report.materialCount <= 5)
        assertEquals(512, report.maxTextureDimension)
        assertEquals(4, report.wheelPivots.size)
        assertTrue(report.missingFrames.isEmpty())
    }
}
