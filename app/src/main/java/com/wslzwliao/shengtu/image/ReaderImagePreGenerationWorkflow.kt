package com.wslzwliao.shengtu.image

import android.content.Context
import android.graphics.BitmapFactory
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import com.wslzwliao.shengtu.host.LegadoReaderClient
import com.wslzwliao.shengtu.host.ReaderImagePreGenerationPlanner
import com.wslzwliao.shengtu.host.ReaderPageGenerationInput
import java.util.UUID
import kotlinx.coroutines.delay

data class SavedImageGenerationSettings(
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val size: String,
)

class ImageGenerationSettingsStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        "image_generation", Context.MODE_PRIVATE,
    )

    fun load(): SavedImageGenerationSettings {
        val storedKey = preferences.getString("api_key", "") ?: ""
        val apiKey = if (storedKey.startsWith(ENCRYPTED_PREFIX)) {
            decrypt(storedKey.removePrefix(ENCRYPTED_PREFIX))
        } else {
            // Migrate keys saved by earlier builds from plaintext SharedPreferences to Keystore.
            if (storedKey.isNotBlank()) {
                preferences.edit().putString("api_key", encrypt(storedKey)).apply()
            }
            storedKey
        }
        return SavedImageGenerationSettings(
            baseUrl = preferences.getString("base_url", "") ?: "",
            apiKey = apiKey,
            model = preferences.getString("model", "") ?: "",
            size = preferences.getString("size", "1024x1024") ?: "1024x1024",
        )
    }

    fun save(settings: SavedImageGenerationSettings) {
        preferences.edit()
            .putString("base_url", settings.baseUrl.trim())
            .putString("api_key", encrypt(settings.apiKey))
            .putString("model", settings.model.trim())
            .putString("size", settings.size)
            .apply()
    }

    private fun encrypt(plainText: String): String {
        if (plainText.isBlank()) return ""
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val encrypted = cipher.iv + cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        return ENCRYPTED_PREFIX + Base64.encodeToString(encrypted, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String): String = runCatching {
        val encrypted = Base64.decode(encoded, Base64.NO_WRAP)
        require(encrypted.size > GCM_IV_LENGTH_BYTES) { "Invalid encrypted API key" }
        val iv = encrypted.copyOfRange(0, GCM_IV_LENGTH_BYTES)
        val payload = encrypted.copyOfRange(GCM_IV_LENGTH_BYTES, encrypted.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
        String(cipher.doFinal(payload), Charsets.UTF_8)
    }.getOrDefault("")

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val ANDROID_KEY_STORE = "AndroidKeyStore"
        const val KEY_ALIAS = "shengtu_image_api_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val ENCRYPTED_PREFIX = "enc:"
        const val GCM_IV_LENGTH_BYTES = 12
        const val GCM_TAG_LENGTH_BITS = 128
    }
}

data class GeneratedPageImageResult(
    val pageIndex: Int,
    val chapterPosition: Int,
    val imageId: String,
    val imageUri: String,
)

/**
 * Executes the end-to-end pre-generation path for a selected page range:
 * semantic chapter text -> host pagination snapshot -> image generation -> host registration.
 */
class ReaderImagePreGenerationWorkflow(
    private val readerClient: LegadoReaderClient,
    private val imageGenerator: OpenAiCompatibleImageGenerator = OpenAiCompatibleImageGenerator(),
) {
    /** Generate illustrations for every real page in a chapter that the host has paginated. */
    suspend fun generateWholeChapter(
        authority: String,
        bookUrl: String,
        chapterIndex: Int,
        settings: SavedImageGenerationSettings,
        promptPrefix: String,
        onProgress: (completed: Int, total: Int) -> Unit = { _, _ -> },
    ): List<GeneratedPageImageResult> {
        // The host starts pagination asynchronously after this request. Poll its real
        // pagination snapshot instead of failing immediately on the initial "pending" response.
        var pagination = readerClient.getChapterPagination(
            authority, bookUrl, chapterIndex, requestIfMissing = true,
        )
        repeat(PAGINATION_POLL_ATTEMPTS) { attempt ->
            if (pagination.status == "ready" && pagination.pageStarts.isNotEmpty()) return@repeat
            if (attempt < PAGINATION_POLL_ATTEMPTS - 1) {
                delay(PAGINATION_POLL_INTERVAL_MS)
                pagination = readerClient.getChapterPagination(
                    authority, bookUrl, chapterIndex, requestIfMissing = false,
                )
            }
        }
        if (pagination.status != "ready" || pagination.pageStarts.isEmpty()) {
            throw IllegalStateException(
                "宿主未能在等待时间内完成下一章分页。请确认该章位于阅读器预加载范围内，或先在阅读器打开该章。",
            )
        }
        return generatePages(
            authority = authority,
            bookUrl = bookUrl,
            chapterIndex = chapterIndex,
            startPageIndex = 0,
            pageCount = pagination.pageCount,
            settings = settings,
            promptPrefix = promptPrefix,
            onProgress = onProgress,
        )
    }

    suspend fun generatePages(
        authority: String,
        bookUrl: String,
        chapterIndex: Int,
        startPageIndex: Int,
        pageCount: Int,
        settings: SavedImageGenerationSettings,
        promptPrefix: String,
        onProgress: (completed: Int, total: Int) -> Unit = { _, _ -> },
    ): List<GeneratedPageImageResult> {
        require(settings.baseUrl.isNotBlank()) { "请先配置生图 API 地址。" }
        require(settings.model.isNotBlank()) { "请先配置生图模型。" }
        require(promptPrefix.isNotBlank()) { "请填写插图风格或提示词。" }

        val pagination = readerClient.getChapterPagination(
            authority, bookUrl, chapterIndex, requestIfMissing = true,
        )
        if (pagination.pageStarts.isEmpty()) {
            throw IllegalStateException(
                "宿主尚未提供该章节的真实分页。请先在阅读器打开该章节，等待排版完成后重试。",
            )
        }

        val semanticText = readerClient.getChapterSemanticContent(authority, bookUrl, chapterIndex)
        val pageInputs = ReaderImagePreGenerationPlanner.plan(
            semanticContent = semanticText,
            pagination = pagination,
            startPageIndex = startPageIndex,
            pageCount = pageCount,
        )
        if (pageInputs.isEmpty()) {
            throw IllegalStateException("所选页码范围没有可用于生成插图的正文。")
        }

        val results = mutableListOf<GeneratedPageImageResult>()
        pageInputs.forEachIndexed { index, page ->
            val prompt = buildPrompt(promptPrefix, page)
            val asset = imageGenerator.generate(
                ImageGenerationConfig(
                    baseUrl = settings.baseUrl,
                    apiKey = settings.apiKey,
                    model = settings.model,
                    size = settings.size,
                ),
                prompt,
            )
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(asset.bytes, 0, asset.bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                throw IllegalStateException("第 ${page.pageIndex + 1} 页生成结果不是有效图片。")
            }

            val id = "reader-${UUID.randomUUID()}"
            val registered = readerClient.registerGeneratedImageBytes(
                authority = authority,
                id = id,
                bookUrl = bookUrl,
                chapterIndex = chapterIndex,
                chapterPosition = page.startPosition,
                extension = asset.extension,
                bytes = asset.bytes,
                width = bounds.outWidth,
                height = bounds.outHeight,
            )
            results += GeneratedPageImageResult(
                pageIndex = page.pageIndex,
                chapterPosition = page.startPosition,
                imageId = registered.id,
                imageUri = registered.imageUri,
            )
            onProgress(index + 1, pageInputs.size)
        }
        return results
    }

    private companion object {
        const val PAGINATION_POLL_ATTEMPTS = 60
        const val PAGINATION_POLL_INTERVAL_MS = 500L
    }

    private fun buildPrompt(prefix: String, page: ReaderPageGenerationInput): String =
        """
        $prefix

        根据以下小说正文内容创作一张适合插入小说阅读页面的插图。
        不要生成文字、字幕、页码、水印或边框。保持人物和场景与正文一致。
        只表现本页最重要的一个视觉瞬间，构图适合竖屏小说阅读。

        正文：
        ${page.text.take(5000)}
        """.trimIndent()
}
