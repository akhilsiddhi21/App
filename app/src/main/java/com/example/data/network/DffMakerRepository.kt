package com.example.data.network

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.example.data.model.CarPreset
import com.example.data.model.HealthResponse
import com.example.data.model.JobCreateResponse
import com.example.data.model.JobStatusResponse
import com.example.data.model.TextureCompression
import com.example.data.model.VehicleType
import com.example.data.storage.DownloadSaver
import com.example.data.storage.SavedPairPaths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

private class ProgressBytesRequestBody(
    private val bytes: ByteArray,
    private val contentType: String,
    private val onProgress: (Float) -> Unit
) : RequestBody() {
    override fun contentType() = contentType.toMediaType()
    override fun contentLength(): Long = bytes.size.toLong()

    override fun writeTo(sink: BufferedSink) {
        val chunkSize = 8192
        var offset = 0
        val total = bytes.size.coerceAtLeast(1)
        while (offset < bytes.size) {
            val count = minOf(chunkSize, bytes.size - offset)
            sink.write(bytes, offset, count)
            offset += count
            onProgress((offset.toFloat() / total.toFloat()).coerceIn(0f, 1f))
        }
    }
}

class DffMakerRepository(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true }

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()

    suspend fun checkHealth(serverUrl: String): Result<HealthResponse> = withContext(Dispatchers.IO) {
        runCatching {
            val url = "${sanitizeBaseUrl(serverUrl)}/health"
            val req = Request.Builder().url(url).get().build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IOException(extractServerError(body, "Health check failed (HTTP ${resp.code})"))
                }
                json.decodeFromString<HealthResponse>(body)
            }
        }
    }

    suspend fun submitJob(
        serverUrl: String,
        imageUri: Uri,
        vehicleType: VehicleType,
        carPreset: CarPreset,
        modelName: String,
        textureCompression: TextureCompression,
        onUploadProgress: (Float) -> Unit
    ): Result<JobCreateResponse> = withContext(Dispatchers.IO) {
        runCatching {
            val mimeType = context.contentResolver.getType(imageUri) ?: "image/jpeg"
            val filename = resolveDisplayName(imageUri) ?: "reference_car.jpg"
            val imageBytes = context.contentResolver.openInputStream(imageUri)?.use { it.readBytes() }
                ?: throw IOException("Unable to read selected image from gallery.")

            val fileBody = ProgressBytesRequestBody(imageBytes, mimeType, onUploadProgress)
            val multipart = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("image", filename, fileBody)
                .addFormDataPart("vehicle_type", vehicleType.apiValue)
                .addFormDataPart("car_preset", carPreset.apiValue)
                .addFormDataPart("model_name", modelName)
                .addFormDataPart("texture_compression", textureCompression.apiValue)
                .build()

            val url = "${sanitizeBaseUrl(serverUrl)}/generate"
            val req = Request.Builder().url(url).post(multipart).build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IOException(extractServerError(body, "Upload rejected (HTTP ${resp.code})"))
                }
                json.decodeFromString<JobCreateResponse>(body)
            }
        }
    }

    suspend fun fetchStatus(serverUrl: String, jobId: String): Result<JobStatusResponse> =
        withContext(Dispatchers.IO) {
            runCatching {
                val url = "${sanitizeBaseUrl(serverUrl)}/status/$jobId"
                val req = Request.Builder().url(url).get().build()
                client.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        throw IOException(extractServerError(body, "Status poll failed (HTTP ${resp.code})"))
                    }
                    json.decodeFromString<JobStatusResponse>(body)
                }
            }
        }

    suspend fun downloadAndSaveBundle(
        serverUrl: String,
        jobId: String,
        modelName: String
    ): Result<SavedPairPaths> = withContext(Dispatchers.IO) {
        runCatching {
            val url = "${sanitizeBaseUrl(serverUrl)}/result/$jobId"
            val req = Request.Builder().url(url).get().build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val errText = resp.body?.string().orEmpty()
                    throw IOException(extractServerError(errText, "Download failed (HTTP ${resp.code})"))
                }
                val zipBytes = resp.body?.bytes() ?: throw IOException("Empty bundle returned by server.")
                DownloadSaver.extractAndSaveZipBundle(context, zipBytes, modelName)
            }
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
        }.getOrNull()
    }

    private fun sanitizeBaseUrl(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        require(trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            "Server URL must start with http:// or https://"
        }
        return trimmed
    }

    private fun extractServerError(body: String, fallback: String): String {
        if (body.isBlank()) return fallback
        return runCatching {
            val obj = JSONObject(body)
            obj.optString("detail").takeIf { it.isNotBlank() } ?: fallback
        }.getOrDefault(fallback)
    }
}
