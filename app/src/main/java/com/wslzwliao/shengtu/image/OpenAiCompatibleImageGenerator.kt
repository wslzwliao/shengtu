package com.wslzwliao.shengtu.image

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Minimal OpenAI Images API-compatible client.
 *
 * This is deliberately separate from chat-completion adapters: image generation
 * endpoints have a different request/response contract. Providers that expose
 * an OpenAI-compatible POST /v1/images/generations endpoint can use this client.
 */
data class ImageGenerationConfig(
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val size: String = "1024x1024",
)

data class GeneratedImageAsset(
    val bytes: ByteArray,
    val mimeType: String,
    val extension: String,
)

class ImageGenerationException(message: String, cause: Throwable? = null) :
    Exception(message, cause)

class OpenAiCompatibleImageGenerator(
    private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 120_000,
    private val maxImageBytes: Int = 50 * 1024 * 1024,
) {
    suspend fun generate(
        config: ImageGenerationConfig,
        prompt: String,
    ): GeneratedImageAsset = withContext(Dispatchers.IO) {
        require(config.baseUrl.isNotBlank()) { "请先填写生图 API 地址。" }
        require(config.model.isNotBlank()) { "请先填写生图模型名称。" }
        require(prompt.isNotBlank()) { "生图提示词不能为空。" }

        val endpoint = generationEndpoint(config.baseUrl)
        val request = JSONObject()
            .put("model", config.model)
            .put("prompt", prompt)
            .put("size", config.size)
            .put("n", 1)
            .put("response_format", "b64_json")

        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
            if (config.apiKey.isNotBlank()) {
                setRequestProperty(
                    "Authorization",
                    "Bearer ${config.apiKey.trim().removePrefix("Bearer ").trim()}",
                )
            }
        }

        try {
            connection.outputStream.use { output ->
                output.write(request.toString().toByteArray(Charsets.UTF_8))
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val responseText = stream?.use { readUtf8Limited(it, 2 * 1024 * 1024) }.orEmpty()
            if (status !in 200..299) {
                val message = runCatching {
                    val root = JSONObject(responseText)
                    root.optJSONObject("error")?.optString("message")
                        ?.takeIf { it.isNotBlank() }
                        ?: root.optString("message").takeIf { it.isNotBlank() }
                }.getOrNull()
                throw ImageGenerationException(
                    "生图服务返回 HTTP $status：${message ?: responseText.take(500)}",
                )
            }

            val item = runCatching {
                JSONObject(responseText).optJSONArray("data")?.optJSONObject(0)
            }.getOrNull() ?: throw ImageGenerationException("生图服务没有返回 data[0]。")

            val encoded = item.optString("b64_json").takeIf { it.isNotBlank() }
            if (encoded != null) {
                val bytes = runCatching { Base64.decode(encoded, Base64.DEFAULT) }
                    .getOrElse { throw ImageGenerationException("生图服务返回了无效的 Base64 图片。", it) }
                validateImage(bytes)
                return@withContext detectImageFormat(bytes).let { format ->
                    GeneratedImageAsset(bytes, format.first, format.second)
                }
            }

            val imageUrl = item.optString("url").takeIf { it.isNotBlank() }
                ?: throw ImageGenerationException("生图结果既没有 b64_json，也没有 url。")
            val downloaded = downloadImage(imageUrl)
            validateImage(downloaded.bytes)
            downloaded
        } catch (e: ImageGenerationException) {
            throw e
        } catch (e: Exception) {
            throw ImageGenerationException("调用生图服务失败：${e.message ?: e.javaClass.simpleName}", e)
        } finally {
            connection.disconnect()
        }
    }

    private fun generationEndpoint(baseUrl: String): String {
        val base = baseUrl.trim().trimEnd('/')
        return when {
            base.endsWith("/v1/images/generations") -> base
            base.endsWith("/images/generations") -> base
            base.endsWith("/v1") -> "$base/images/generations"
            else -> "$base/v1/images/generations"
        }
    }

    private fun downloadImage(imageUrl: String): GeneratedImageAsset {
        val connection = (URL(imageUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            setRequestProperty("Accept", "image/*")
        }
        try {
            val status = connection.responseCode
            if (status !in 200..299) {
                throw ImageGenerationException("下载生成图片失败：HTTP $status")
            }
            val bytes = connection.inputStream.use { readBytesLimited(it, maxImageBytes) }
            val mime = connection.contentType?.substringBefore(';')?.trim()
                ?.takeIf { it.startsWith("image/") }
                ?: mimeFromUrl(imageUrl)
            val extension = when (mime.lowercase()) {
                "image/jpeg", "image/jpg" -> "jpg"
                "image/webp" -> "webp"
                "image/gif" -> "gif"
                else -> "png"
            }
            return GeneratedImageAsset(bytes, mime, extension)
        } finally {
            connection.disconnect()
        }
    }

    private fun detectImageFormat(bytes: ByteArray): Pair<String, String> {
        fun startsWith(vararg values: Int): Boolean =
            bytes.size >= values.size && values.indices.all { (bytes[it].toInt() and 0xff) == values[it] }

        return when {
            startsWith(0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a) ->
                "image/png" to "png"
            startsWith(0xff, 0xd8, 0xff) -> "image/jpeg" to "jpg"
            bytes.size >= 6 && (
                bytes.copyOfRange(0, 6).toString(Charsets.US_ASCII) == "GIF87a" ||
                    bytes.copyOfRange(0, 6).toString(Charsets.US_ASCII) == "GIF89a"
                ) -> "image/gif" to "gif"
            bytes.size >= 12 &&
                bytes.copyOfRange(0, 4).toString(Charsets.US_ASCII) == "RIFF" &&
                bytes.copyOfRange(8, 12).toString(Charsets.US_ASCII) == "WEBP" ->
                "image/webp" to "webp"
            else -> throw ImageGenerationException("生图服务返回了无法识别的图片格式。")
        }
    }

    private fun validateImage(bytes: ByteArray) {
        if (bytes.isEmpty()) throw ImageGenerationException("生图服务返回了空图片。")
        if (bytes.size > maxImageBytes) {
            throw ImageGenerationException("生成图片超过 ${maxImageBytes / (1024 * 1024)} MiB 限制。")
        }
    }

    private fun mimeFromUrl(value: String): String {
        val path = runCatching { URL(value).path }.getOrDefault(value)
        return when (path.substringAfterLast('.', "").lowercase()) {
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            else -> "image/png"
        }
    }

    private fun readUtf8Limited(input: java.io.InputStream, limit: Int): String =
        readBytesLimited(input, limit).toString(Charsets.UTF_8)

    private fun readBytesLimited(input: java.io.InputStream, limit: Int): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        var total = 0
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            if (total > limit) throw ImageGenerationException("服务响应超过大小限制。")
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }
}
