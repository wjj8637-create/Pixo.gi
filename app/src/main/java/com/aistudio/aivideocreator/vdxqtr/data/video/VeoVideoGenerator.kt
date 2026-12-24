package com.aistudio.aivideocreator.vdxqtr.data.video

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

class VeoVideoGenerator(private val context: Context) {
    suspend fun generate(
        apiKey: String,
        prompt: String,
        aspectRatio: String,
        resolution: String,
        onStatus: (String) -> Unit,
    ): File {
        require(apiKey.isNotBlank()) { "أدخل مفتاح Google Gemini أولاً." }
        require(prompt.isNotBlank()) { "اكتب وصف الفيديو المطلوب." }
        require(resolution in setOf("720p", "1080p")) {
            "يدعم Veo التوليد الأصلي بدقة 720p أو 1080p."
        }

        val operationName = withContext(Dispatchers.IO) {
            val parameters = JSONObject()
                .put("aspectRatio", aspectRatio)
                .put("resolution", resolution)
            val body = JSONObject()
                .put("instances", JSONArray().put(JSONObject().put("prompt", prompt.trim())))
                .put("parameters", parameters)
            val response = jsonRequest(
                "$BASE_URL/models/veo-3.1-generate-preview:predictLongRunning",
                apiKey,
                body.toString(),
            )
            response.optString("name").takeIf(String::isNotBlank)
                ?: throw IllegalStateException("لم يُرجع Gemini رقم عملية إنشاء الفيديو.")
        }

        onStatus("بدأ Veo إنشاء الفيديو. قد يستغرق ذلك عدة دقائق.")
        while (true) {
            delay(POLL_INTERVAL_MS)
            val operation = withContext(Dispatchers.IO) {
                jsonRequest("$BASE_URL/$operationName", apiKey)
            }
            if (operation.has("error")) {
                throw IllegalStateException(
                    operation.optJSONObject("error")?.optString("message")
                        ?: "فشل إنشاء الفيديو في Gemini.",
                )
            }
            if (operation.optBoolean("done")) {
                val videoUrl = operation
                    .optJSONObject("response")
                    ?.optJSONObject("generateVideoResponse")
                    ?.optJSONArray("generatedSamples")
                    ?.optJSONObject(0)
                    ?.optJSONObject("video")
                    ?.optString("uri")
                    ?.takeIf(String::isNotBlank)
                    ?: throw IllegalStateException("اكتمل التوليد دون رابط فيديو.")
                onStatus("اكتمل التوليد. جارٍ تنزيل الفيديو إلى المكتبة…")
                return withContext(Dispatchers.IO) { downloadVideo(videoUrl, apiKey) }
            }
            onStatus("لا يزال Veo ينشئ الفيديو…")
        }
    }

    private fun jsonRequest(url: String, apiKey: String, body: String? = null): JSONObject {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = if (body == null) "GET" else "POST"
            connectTimeout = 30_000
            readTimeout = 0
            setRequestProperty("x-goog-api-key", apiKey)
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
        }
        try {
            if (body != null) {
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val responseCode = connection.responseCode
            val stream = if (responseCode in 200..299) {
                connection.inputStream
            } else {
                connection.errorStream
            }
            val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (responseCode !in 200..299) {
                throw IllegalStateException("فشل Gemini (${responseCode}): $response")
            }
            return JSONObject(response)
        } finally {
            connection.disconnect()
        }
    }

    private fun downloadVideo(videoUrl: String, apiKey: String): File {
        val connection = (URL(videoUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 30_000
            readTimeout = 0
            setRequestProperty("x-goog-api-key", apiKey)
        }
        val output = File.createTempFile("pixo-veo-", ".mp4", context.cacheDir)
        try {
            if (connection.responseCode !in 200..299) {
                throw IllegalStateException("تعذر تنزيل الفيديو من Gemini.")
            }
            connection.inputStream.use { input ->
                output.outputStream().use { destination -> input.copyTo(destination) }
            }
            if (output.length() == 0L) throw IllegalStateException("ملف الفيديو الناتج فارغ.")
            return output
        } catch (exception: Exception) {
            output.delete()
            throw exception
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val BASE_URL = "https://generativelanguage.googleapis.com/v1beta"
        const val POLL_INTERVAL_MS = 10_000L
    }
}
