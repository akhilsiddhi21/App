package com.example

import com.example.data.model.JobStatusResponse
import com.example.data.model.PipelineStage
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
}
