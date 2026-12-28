package com.wslzwliao.shengtu.host

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Intent
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

data class ReaderBook(
    val bookUrl: String,
    val name: String,
    val author: String,
    val durChapterIndex: Int,
    val durChapterTitle: String,
    val durChapterPos: Int,
)

data class ReaderChapter(
    val bookUrl: String,
    val url: String,
    val index: Int,
    val title: String,
    val isVolume: Boolean,
)

data class GeneratedReaderImage(
    val id: String,
    val bookUrl: String,
    val chapterIndex: Int,
    val chapterPosition: Int,
    val imageUri: String,
    val width: Int,
    val height: Int,
    val promptVersion: Int = 1,
    val createdAt: Long = 0L,
)

data class ReaderHostApiInfo(
    val apiVersion: Int,
    val features: List<String>,
)

data class ReaderChapterPagination(
    val status: String,
    val chapterIndex: Int,
    val pageStarts: List<Int>,
    val contentEnd: Int,
    val generation: Long,
) {
    val pageCount: Int get() = pageStarts.size

    /** Half-open UTF-16 range covered by one page in this pagination snapshot. */
    fun pageRange(pageIndex: Int): IntRange? {
        val start = pageStarts.getOrNull(pageIndex) ?: return null
        val end = pageStarts.getOrNull(pageIndex + 1) ?: contentEnd
        return start until end.coerceAtLeast(start)
    }
}

class ReaderHostException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Read-only adapter for the ContentProvider documented by Legado with MD3.
 *
 * The authority values below are based on the current host build.gradle.kts.
 * A different host build or package rename requires updating this list.
 */
class LegadoReaderClient(context: Context) {
    private val appContext = context.applicationContext
    private val resolver: ContentResolver = appContext.contentResolver

    private val candidateAuthorities = listOf(
        "io.legato.kazusa.readerProvider",
        "io.legato.kazusa.debug.readerProvider",
    )

    fun detectAuthority(): String? {
        return candidateAuthorities.firstOrNull { authority ->
            try {
                appContext.packageManager.resolveContentProvider(authority, 0) != null
            } catch (_: SecurityException) {
                false
            }
        }
    }

    fun getBooks(authority: String): List<ReaderBook> {
        val array = queryArray(authority, "books/query")
        return buildList(array.length()) {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                add(
                    ReaderBook(
                        bookUrl = item.optString("bookUrl"),
                        name = item.optString("name", "未命名"),
                        author = item.optString("author"),
                        durChapterIndex = item.optInt("durChapterIndex", 0),
                        durChapterTitle = item.optString("durChapterTitle"),
                        durChapterPos = item.optInt("durChapterPos", 0),
                    )
                )
            }
        }
    }

    fun getChapters(authority: String, bookUrl: String): List<ReaderChapter> {
        val array = queryArray(
            authority = authority,
            path = "book/chapter/query",
            parameters = mapOf("url" to bookUrl),
        )
        return buildList(array.length()) {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                add(
                    ReaderChapter(
                        bookUrl = item.optString("bookUrl", bookUrl),
                        url = item.optString("url"),
                        index = item.optInt("index", -1),
                        title = item.optString("title", "未命名章节"),
                        isVolume = item.optBoolean("isVolume", false),
                    )
                )
            }
        }
    }

    fun getApiInfo(authority: String): ReaderHostApiInfo {
        val data = queryEnvelope(authority, "api/info").optJSONObject("data")
            ?: throw ReaderHostException("宿主未返回 API 能力信息。")
        val features = data.optJSONArray("features")?.let { array ->
            buildList(array.length()) { for (i in 0 until array.length()) add(array.optString(i)) }
        }.orEmpty()
        return ReaderHostApiInfo(data.optInt("apiVersion", 0), features)
    }

    fun registerGeneratedImage(authority: String, image: GeneratedReaderImage) {
        val json = JSONObject().apply {
            put("id", image.id)
            put("bookUrl", image.bookUrl)
            put("chapterIndex", image.chapterIndex)
            put("chapterPosition", image.chapterPosition)
            put("imageUri", image.imageUri)
            put("width", image.width)
            put("height", image.height)
            put("promptVersion", image.promptVersion)
            if (image.createdAt > 0L) put("createdAt", image.createdAt)
        }
        val values = ContentValues().apply { put("json", json.toString()) }
        try {
            val imageUri = Uri.parse(image.imageUri)
            val expectedImageAuthority = "${appContext.packageName}.generatedImages"
            if (imageUri.scheme != "content" || imageUri.authority != expectedImageAuthority) {
                throw ReaderHostException("图片 URI 必须来自 shengtu 的生成图片 Provider。")
            }
            val hostProvider = appContext.packageManager.resolveContentProvider(authority, 0)
                ?: throw ReaderHostException("无法解析阅读器 Provider 所属应用。")
            appContext.grantUriPermission(
                hostProvider.packageName,
                imageUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
            resolver.insert(Uri.parse("content://$authority/generatedImage/insert"), values)
                ?: throw ReaderHostException("宿主未确认生成图片注册结果。")
            // The host synchronously copies the bytes into its private storage during registration.
            appContext.revokeUriPermission(imageUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: ReaderHostException) {
            throw e
        } catch (e: Exception) {
            throw ReaderHostException("注册生成图片失败：${e.message}", e)
        }
    }

    /** Persist generated bytes locally, expose a grantable URI, then register the anchor with the host. */
    fun registerGeneratedImageBytes(
        authority: String,
        id: String,
        bookUrl: String,
        chapterIndex: Int,
        chapterPosition: Int,
        extension: String,
        bytes: ByteArray,
        width: Int,
        height: Int,
        promptVersion: Int = 1,
    ): GeneratedReaderImage {
        val imageUri = GeneratedImageContentProvider.writeImage(
            appContext, id, extension, bytes,
        )
        val image = GeneratedReaderImage(
            id = id,
            bookUrl = bookUrl,
            chapterIndex = chapterIndex,
            chapterPosition = chapterPosition,
            imageUri = imageUri.toString(),
            width = width,
            height = height,
            promptVersion = promptVersion,
        )
        registerGeneratedImage(authority, image)
        return image
    }

    fun getGeneratedImages(
        authority: String,
        bookUrl: String,
        chapterIndex: Int? = null,
    ): List<GeneratedReaderImage> {
        val parameters = buildMap {
            put("bookUrl", bookUrl)
            chapterIndex?.let { put("chapterIndex", it.toString()) }
        }
        val array = queryArray(authority, "generatedImages/query", parameters)
        return buildList(array.length()) {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                add(
                    GeneratedReaderImage(
                        id = item.optString("id"),
                        bookUrl = item.optString("bookUrl"),
                        chapterIndex = item.optInt("chapterIndex", -1),
                        chapterPosition = item.optInt("chapterPosition", -1),
                        imageUri = item.optString("imageUri"),
                        width = item.optInt("width", 0),
                        height = item.optInt("height", 0),
                        promptVersion = item.optInt("promptVersion", 1),
                        createdAt = item.optLong("createdAt", 0L),
                    )
                )
            }
        }
    }

    fun deleteGeneratedImage(authority: String, id: String): Boolean {
        val uri = Uri.parse("content://$authority/generatedImage/delete")
            .buildUpon().appendQueryParameter("id", id).build()
        return try {
            resolver.delete(uri, null, null) == 1
        } catch (e: Exception) {
            throw ReaderHostException("删除生成图片失败：${e.message}", e)
        }
    }

    /**
     * Canonical UTF-16 text used by the host reader's selection, bookmark, and generated-image anchors.
     * Request this before calculating chapterPosition; raw source markup may use different offsets.
     */
    /**
     * Read the active reader session's real pagination. Set requestIfMissing to ask the host
     * to prepare this chapter when it is inside the reader's current prefetch window.
     */
    fun getChapterPagination(
        authority: String,
        bookUrl: String,
        index: Int,
        requestIfMissing: Boolean = false,
    ): ReaderChapterPagination {
        val envelope = queryEnvelope(
            authority = authority,
            path = "book/pagination/query",
            parameters = buildMap {
                put("url", bookUrl)
                put("index", index.toString())
                if (requestIfMissing) put("request", "true")
            },
        )
        val data = envelope.optJSONObject("data")
            ?: throw ReaderHostException("宿主未返回分页信息。")
        val starts = data.optJSONArray("pageStarts")?.let { array ->
            buildList(array.length()) { for (i in 0 until array.length()) add(array.optInt(i)) }
        }.orEmpty()
        return ReaderChapterPagination(
            status = data.optString("status", "unavailable"),
            chapterIndex = data.optInt("chapterIndex", index),
            pageStarts = starts,
            contentEnd = data.optInt("contentEnd", 0),
            generation = data.optLong("generation", 0L),
        )
    }

    fun getChapterSemanticContent(authority: String, bookUrl: String, index: Int): String {
        val envelope = queryEnvelope(
            authority = authority,
            path = "book/content/query",
            parameters = mapOf(
                "url" to bookUrl,
                "index" to index.toString(),
                "format" to "semantic",
            ),
        )
        val data = envelope.optJSONObject("data")
            ?: throw ReaderHostException("宿主未返回语义化章节数据。")
        return data.optString("semanticContent")
    }

    fun getChapterContent(authority: String, bookUrl: String, index: Int): String {
        val envelope = queryEnvelope(
            authority = authority,
            path = "book/content/query",
            parameters = mapOf("url" to bookUrl, "index" to index.toString()),
        )
        return envelope.optString("data")
    }

    private fun queryArray(
        authority: String,
        path: String,
        parameters: Map<String, String> = emptyMap(),
    ): JSONArray {
        val envelope = queryEnvelope(authority, path, parameters)
        return envelope.optJSONArray("data")
            ?: throw ReaderHostException("宿主返回的数据不是数组：$path")
    }

    private fun queryEnvelope(
        authority: String,
        path: String,
        parameters: Map<String, String> = emptyMap(),
    ): JSONObject {
        val builder = Uri.parse("content://$authority/$path").buildUpon()
        parameters.forEach { (key, value) -> builder.appendQueryParameter(key, value) }

        val cursor = try {
            resolver.query(builder.build(), null, null, null, null)
        } catch (e: SecurityException) {
            throw ReaderHostException("读取阅读器数据被拒绝，请检查宿主权限设置。", e)
        } catch (e: Exception) {
            throw ReaderHostException("无法连接阅读器数据接口：${e.message}", e)
        } ?: throw ReaderHostException("阅读器没有返回数据，请确认宿主已安装且 Provider 可用。")

        cursor.use {
            if (!it.moveToFirst()) {
                throw ReaderHostException("阅读器返回了空结果。")
            }
            val column = it.getColumnIndex("result").let { index ->
                if (index >= 0) index else 0
            }
            val raw = it.getString(column)
                ?: throw ReaderHostException("阅读器返回的数据为空。")
            val envelope = try {
                JSONObject(raw)
            } catch (e: Exception) {
                throw ReaderHostException("无法解析阅读器返回的 JSON。", e)
            }

            if (!envelope.optBoolean("isSuccess", false)) {
                throw ReaderHostException(
                    envelope.optString("errorMsg").ifBlank { "阅读器接口返回失败。" }
                )
            }
            return envelope
        }
    }
}
