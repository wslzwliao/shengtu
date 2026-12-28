package com.wslzwliao.shengtu.image

import android.content.Context
import android.graphics.BitmapFactory
import com.wslzwliao.shengtu.host.LegadoReaderClient
import com.wslzwliao.shengtu.host.ReaderImagePreGenerationPlanner
import com.wslzwliao.shengtu.host.ReaderPageGenerationInput
import java.util.UUID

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

    fun load(): SavedImageGenerationSettings = SavedImageGenerationSettings(
        baseUrl = preferences.getString("base_url", "") ?: "",
        apiKey = preferences.getString("api_key", "") ?: "",
        model = preferences.getString("model", "") ?: "",
        size = preferences.getString("size", "1024x1024") ?: "1024x1024",
    )

    fun save(settings: SavedImageGenerationSettings) {
        preferences.edit()
            .putString("base_url", settings.baseUrl.trim())
            .putString("api_key", settings.apiKey)
            .putString("model", settings.model.trim())
            .putString("size", settings.size)
            .apply()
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
