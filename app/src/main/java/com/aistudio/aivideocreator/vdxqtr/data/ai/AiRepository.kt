package com.aistudio.aivideocreator.vdxqtr.data.ai

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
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
    private val preferences = EncryptedSharedPreferences.create(
        context,
        "pixo_ai",
        MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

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

    fun loadApiKey(provider: AiProvider): String =
        preferences.getString("api_key_${provider.name}", "") ?: ""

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
                    val url = URL(customEndpoint)
                    if (url.protocol != "https" && url.host !in setOf("localhost", "127.0.0.1")) {
                        throw IllegalArgumentException("يجب أن يستخدم عنوان API اتصال HTTPS آمناً.")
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

    private fun enhancedPrompt(prompt: String): String {
        val instruction = when {
            prompt.contains("بناء الشخصيات") ->
                "أنشئ ملف شخصية متكاملاً: الاسم والخلفية والدوافع والسمات والعيوب والقوس الدرامي والعلاقات والملابس والألوان وطريقة الكلام، مع وصف بصري ثابت قابل للاستخدام عبر المشاهد."
            prompt.contains("وثائقي") ->
                "أنشئ مخططاً وثائقياً موثق البنية: الفكرة، زاوية المعالجة، أسئلة البحث، تسلسل الفصول، المقابلات واللقطات المقترحة، مع التنبيه إلى التحقق من الحقائق وعدم اختلاق مصادر."
            prompt.contains("إعلان") ->
                "أنشئ فكرة إعلان عملية تشمل الجمهور المستهدف والرسالة والسيناريو واللقطات والدعوة إلى الإجراء."
            prompt.contains("بودكاست") ->
                "أنشئ خطة حلقة بودكاست تشمل العنوان والهدف والجمهور والافتتاحية والمحاور والأسئلة والانتقالات والخاتمة."
            prompt.contains("تعليم") ->
                "أنشئ درساً مصوراً مناسباً للمستوى المحدد: أهداف تعلم، شرح متدرج، أمثلة، مشاهد ووسائل بصرية، وأسئلة للتحقق من الفهم."
            prompt.contains("محتوى اجتماعي") ->
                "أنشئ محتوى قصيراً مناسباً للمنصات الاجتماعية مع خطاف افتتاحي ونص موجز وتسلسل لقطات ودعوة تفاعل."
            prompt.contains("كتابة السيناريو") ->
                "اكتب معالجة وسيناريو منظمين يتضمنان الفكرة والشخصيات والمشاهد والحوار والإيقاع ونهاية واضحة."
            else ->
                "أنشئ مشروعاً إبداعياً عربياً متكاملاً وواضحاً: السيناريو، اللقطات، الإيقاع، النص، والهوية البصرية."
        }
        return "$instruction الوصف المطلوب: $prompt"
    }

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
