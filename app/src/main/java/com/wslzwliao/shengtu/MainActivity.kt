package com.wslzwliao.shengtu

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.OutlinedTextField
import com.wslzwliao.shengtu.image.ImageGenerationSettingsStore
import com.wslzwliao.shengtu.image.ReaderImagePreGenerationWorkflow
import com.wslzwliao.shengtu.image.SavedImageGenerationSettings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.wslzwliao.shengtu.host.LegadoReaderClient
import com.wslzwliao.shengtu.host.ReaderBook
import com.wslzwliao.shengtu.host.ReaderChapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    ShengtuHome()
                }
            }
        }
    }
}

@Composable
private fun ShengtuHome() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val client = remember { LegadoReaderClient(context) }
    val scope = rememberCoroutineScope()

    var authority by remember { mutableStateOf(client.detectAuthority()) }
    var books by remember { mutableStateOf(emptyList<ReaderBook>()) }
    var chapters by remember { mutableStateOf(emptyList<ReaderChapter>()) }
    var selectedBook by remember { mutableStateOf<ReaderBook?>(null) }
    var selectedChapter by remember { mutableStateOf<ReaderChapter?>(null) }
    var content by remember { mutableStateOf("") }
    var status by remember {
        mutableStateOf(
            if (authority == null) "未发现阅读器 Provider" else "已发现阅读器 Provider"
        )
    }
    var loading by remember { mutableStateOf(false) }
    val settingsStore = remember { ImageGenerationSettingsStore(context) }
    val savedSettings = remember { settingsStore.load() }
    var imageBaseUrl by remember { mutableStateOf(savedSettings.baseUrl) }
    var imageApiKey by remember { mutableStateOf(savedSettings.apiKey) }
    var imageModel by remember { mutableStateOf(savedSettings.model) }
    var imageSize by remember { mutableStateOf(savedSettings.size) }
    var imagePrompt by remember { mutableStateOf("高质量日系轻小说插画，精致人物设计，电影感光影，保持角色外观一致") }
    var startPage by remember { mutableStateOf("0") }
    var pageCount by remember { mutableStateOf("1") }

    fun loadBooks() {
        val currentAuthority = authority
        if (currentAuthority == null) {
            status = "没有找到支持的阅读器版本。"
            return
        }
        scope.launch {
            loading = true
            status = "正在读取书架…"
            try {
                books = withContext(Dispatchers.IO) { client.getBooks(currentAuthority) }
                selectedBook = null
                selectedChapter = null
                chapters = emptyList()
                content = ""
                status = "书架读取完成：${books.size} 本书"
            } catch (e: Exception) {
                status = e.message ?: "读取书架失败"
            } finally {
                loading = false
            }
        }
    }

    fun openBook(book: ReaderBook) {
        val currentAuthority = authority ?: return
        scope.launch {
            loading = true
            status = "正在读取《${book.name}》目录…"
            try {
                chapters = withContext(Dispatchers.IO) {
                    client.getChapters(currentAuthority, book.bookUrl)
                }
                selectedBook = book
                selectedChapter = null
                content = ""
                status = "目录读取完成：${chapters.size} 章"
            } catch (e: Exception) {
                status = e.message ?: "读取目录失败"
            } finally {
                loading = false
            }
        }
    }

    fun openChapter(chapter: ReaderChapter) {
        val currentAuthority = authority ?: return
        val book = selectedBook ?: return
        scope.launch {
            loading = true
            status = "正在读取章节正文…"
            try {
                content = withContext(Dispatchers.IO) {
                    client.getChapterContent(currentAuthority, book.bookUrl, chapter.index)
                }
                selectedChapter = chapter
                status = "正文读取完成：${content.length} 个字符"
            } catch (e: Exception) {
                status = e.message ?: "读取正文失败"
            } finally {
                loading = false
            }
        }
    }

    fun preGenerateImages() {
        val currentAuthority = authority ?: run { status = "请先连接阅读器"; return }
        val book = selectedBook ?: run { status = "请先选择书籍"; return }
        val chapter = selectedChapter ?: run { status = "请先选择章节"; return }
        val settings = SavedImageGenerationSettings(imageBaseUrl, imageApiKey, imageModel, imageSize)
        settingsStore.save(settings)
        scope.launch {
            loading = true
            status = "正在读取真实分页并准备插图任务…"
            try {
                val results = withContext(Dispatchers.IO) {
                    ReaderImagePreGenerationWorkflow(client).generatePages(
                        authority = currentAuthority, bookUrl = book.bookUrl, chapterIndex = chapter.index,
                        startPageIndex = startPage.toIntOrNull()?.coerceAtLeast(0) ?: 0,
                        pageCount = pageCount.toIntOrNull()?.coerceIn(1, 30) ?: 1,
                        settings = settings, promptPrefix = imagePrompt,
                    )
                }
                status = "完成：已生成并注册 ${'
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("shengtu", style = MaterialTheme.typography.headlineMedium)
        Text("阅读器连接：${authority ?: "未连接"}")
        Text(status, style = MaterialTheme.typography.bodyMedium)

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { authority = client.detectAuthority(); loadBooks() }, enabled = !loading) {
                Text("连接并读取书架")
            }
            if (selectedBook != null) {
                Button(
                    onClick = {
                        selectedBook = null
                        selectedChapter = null
                        chapters = emptyList()
                        content = ""
                        status = "已返回书架"
                    },
                    enabled = !loading,
                ) {
                    Text("返回书架")
                }
            }
        }

        if (loading) {
            CircularProgressIndicator()
        }

        if (selectedBook == null) {
            Text("书架", style = MaterialTheme.typography.titleLarge)
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(books, key = { it.bookUrl }) { book ->
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable(enabled = !loading) {
                            openBook(book)
                        },
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(book.name, style = MaterialTheme.typography.titleMedium)
                            Text(book.author.ifBlank { "作者未知" })
                            if (book.durChapterTitle.isNotBlank()) {
                                Text("最近阅读：${book.durChapterTitle}")
                            }
                        }
                    }
                }
            }
        } else {
            Text("《${selectedBook?.name}》目录", style = MaterialTheme.typography.titleLarge)
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(chapters, key = { "${it.index}:${it.url}" }) { chapter ->
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable(enabled = !loading) {
                            openChapter(chapter)
                        },
                    ) {
                        Text(
                            text = chapter.title,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
            }
        }

        selectedChapter?.let { chapter ->
            Text("正文预览：${'$'}{chapter.title}", style = MaterialTheme.typography.titleMedium)
            Text(content.take(1200).ifBlank { "（正文为空）" }, style = MaterialTheme.typography.bodySmall)
            Text("页内插图预生成", style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(imageBaseUrl, { imageBaseUrl = it }, label = { Text("生图 API 地址") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(imageApiKey, { imageApiKey = it }, label = { Text("API Key") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(imageModel, { imageModel = it }, label = { Text("生图模型") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(imageSize, { imageSize = it }, label = { Text("图片尺寸，例如 1024x1024") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(imagePrompt, { imagePrompt = it }, label = { Text("插图风格 / 提示词前缀") }, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(startPage, { startPage = it.filter(Char::isDigit) }, label = { Text("起始页（从 0 开始）") }, modifier = Modifier.weight(1f), singleLine = true)
                OutlinedTextField(pageCount, { pageCount = it.filter(Char::isDigit) }, label = { Text("预生成页数") }, modifier = Modifier.weight(1f), singleLine = true)
            }
            Button(onClick = { preGenerateImages() }, enabled = !loading) { Text("生成并插入页内插图") }
        }
    }
}
