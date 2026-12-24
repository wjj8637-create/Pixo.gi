package com.aistudio.aivideocreator.vdxqtr.data.ai

import android.content.Context
import java.io.BufferedReader
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

enum class AiProvider(val label: String) {
    GEMINI("Google Gemini"),
    OPENAI("OpenAI"),
    CUSTOM("واجهة مخصصة"),
}

data class AiResult(
    val text: String,
    val provider: AiProvider,
)

class AiRepository(context: Context) {
    private val preferences = context.getSharedPreferences("pixo_ai", Context.MODE_PRIVATE)

    fun saveConfig(provider: AiProvider, apiKey: String, customEndpoint: String) {
        preferences.edit()
            .putString("provider", provider.name)
            .putString("api_key_${provider.name}", apiKey.trim())
            .putString("custom_endpoint", customEndpoint.trim())
            .apply()
    }

    fun loadConfig(): Triple<AiProvider, String, String> {
        val provider = try {
            AiProvider.valueOf(preferences.getString("provider", AiProvider.GEMINI.name)!!)
        } catch (_: Exception) {
            AiProvider.GEMINI
        }
        val apiKey = preferences.getString("api_key_${provider.name}", "") ?: ""
        val endpoint = preferences.getString("custom_endpoint", "") ?: ""
        return Triple(provider, apiKey, endpoint)
    }

    suspend fun generate(
        prompt: String,
        provider: AiProvider,
        apiKey: String,
        customEndpoint: String,
        tier: String = "Fast",
    ): AiResult =
        withContext(Dispatchers.IO) {
            if (prompt.isBlank()) throw IllegalArgumentException("أدخل وصفاً للإبداع.")
            if (provider != AiProvider.CUSTOM && apiKey.isBlank()) {
                throw IllegalArgumentException("أدخل مفتاح API للمزود المحدد.")
            }

            val (endpoint, method, body, headers) = when (provider) {
                AiProvider.GEMINI -> AiRequest(
                    "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:generateContent?key=$apiKey",
                    "POST",
                    JSONObject().put(
                        "contents",
                        JSONArray().put(
                            JSONObject().put(
                                "parts",
                                JSONArray().put(JSONObject().put("text", enhancedPrompt(prompt))),
                            ),
                        ),
                    ).toString(),
                    emptyMap(),
                )
                AiProvider.OPENAI -> AiRequest(
                    "https://api.openai.com/v1/chat/completions",
                    "POST",
                    JSONObject()
                        .put("model", "gpt-4o-mini")
                        .put(
                            "messages",
                            JSONArray()
                                .put(JSONObject().put("role", "system").put("content", "أنت مخرج إبداعي محترف لتطبيق فيديو عربي. أنشئ وصفاً محتوياً قابلاً للتنفيذ."))
                                .put(JSONObject().put("role", "user").put("content", enhancedPrompt(prompt))),
                        )
                        .toString(),
                    mapOf("Authorization" to "Bearer $apiKey"),
                )
                AiProvider.CUSTOM -> {
                    if (customEndpoint.isBlank()) {
                        throw IllegalArgumentException("أدخل عنوان واجهة API المخصصة.")
                    }
                    AiRequest(
                        customEndpoint,
                        "POST",
                        JSONObject()
                            .put("prompt", enhancedPrompt(prompt))
                            .put("provider", "pixo-g-i")
                            .toString(),
                        if (apiKey.isBlank()) emptyMap() else mapOf("Authorization" to "Bearer $apiKey"),
                    )
                }
            }

            val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 30_000
                readTimeout = 0
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                headers.forEach { (key, value) -> setRequestProperty(key, value) }
            }
            try {
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val response = stream?.bufferedReader()?.use(BufferedReader::readText) ?: ""
                if (code !in 200..299) throw IllegalStateException("فشل مزود AI (${code}): $response")
                AiResult(parseResponse(provider, response), provider)
            } finally {
                connection.disconnect()
            }
        }

    private fun enhancedPrompt(prompt: String): String =
        "أنشئ مشروعا إبداعياً عربياً متكاملاً وواضحاً: السيناريو، اللقطات، الإيقاع، النص، والهوية البصرية. الوصف المطلوب: $prompt"

    private fun parseResponse(provider: AiProvider, response: String): String {
        val json = JSONObject(response)
        val text = when (provider) {
            AiProvider.GEMINI -> json.optJSONArray("candidates")
                ?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts")
                ?.optJSONObject(0)
                ?.optString("text")
                ?: ""
            AiProvider.OPENAI -> json.optJSONArray("choices")
                ?.optJSONObject(0)
                ?.optJSONObject("message")
                ?.optString("content")
                ?: ""
            AiProvider.CUSTOM -> json.optString("text").ifBlank {
                json.optString("output").ifBlank {
                    json.optString("response")
                }
            }
        }
        if (text.isBlank()) throw IllegalStateException("استجاب المزود من دون نص قابل للاستخدام.")
        return text.trim()
    }
}

private data class AiRequest(
    val endpoint: String,
    val method: String,
    val body: String,
    val headers: Map<String, String>,
)
