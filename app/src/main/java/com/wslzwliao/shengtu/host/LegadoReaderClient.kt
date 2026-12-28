package com.wslzwliao.shengtu.host

import android.content.ContentResolver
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
