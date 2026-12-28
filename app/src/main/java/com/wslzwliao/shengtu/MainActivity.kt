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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.wslzwliao.shengtu.host.LegadoReaderClient
import com.wslzwliao.shengtu.host.ReaderBook
import com.wslzwliao.shengtu.host.ReaderChapter
import com.wslzwliao.shengtu.image.ImageGenerationSettingsStore
import com.wslzwliao.shengtu.image.ReaderImagePreGenerationWorkflow
import com.wslzwliao.shengtu.image.SavedImageGenerationSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { Surface(Modifier.fillMaxSize()) { ShengtuHome() } } }
    }
}

@Composable
private fun ShengtuHome() {
    val context = LocalContext.current
    val client = remember { LegadoReaderClient(context) }
    val scope = rememberCoroutineScope()
    val settingsStore = remember { ImageGenerationSettingsStore(context) }
    val savedSettings = remember { settingsStore.load() }
    var authority by remember { mutableStateOf(client.detectAuthority()) }
    var books by remember { mutableStateOf(emptyList<ReaderBook>()) }
    var chapters by remember { mutableStateOf(emptyList<ReaderChapter>()) }
    var selectedBook by remember { mutableStateOf<ReaderBook?>(null) }
    var selectedChapter by remember { mutableStateOf<ReaderChapter?>(null) }
    var content by remember { mutableStateOf("") }
    var status by remember { mutableStateOf(if (authority == null) "未发现阅读器 Provider" else "已发现阅读器 Provider") }
    var loading by remember { mutableStateOf(false) }
    var baseUrl by remember { mutableStateOf(savedSettings.baseUrl) }
    var apiKey by remember { mutableStateOf(savedSettings.apiKey) }
    var model by remember { mutableStateOf(savedSettings.model) }
    var size by remember { mutableStateOf(savedSettings.size) }
    var prompt by remember { mutableStateOf("高质量日系轻小说插画，精致人物设计，电影感光影，保持角色外观一致") }
    var startPage by remember { mutableStateOf("0") }
    var pageCount by remember { mutableStateOf("1") }

    fun loadBooks() {
        val current = authority ?: run { status = "没有找到支持的阅读器版本。"; return }
        scope.launch {
            loading = true; status = "正在读取书架…"
            try {
                books = withContext(Dispatchers.IO) { client.getBooks(current) }
                selectedBook = null; selectedChapter = null; chapters = emptyList(); content = ""
                status = "书架读取完成：" + books.size + " 本书"
            } catch (e: Exception) { status = e.message ?: "读取书架失败" }
            finally { loading = false }
        }
    }

    fun openBook(book: ReaderBook) {
        val current = authority ?: return
        scope.launch {
            loading = true; status = "正在读取《" + book.name + "》目录…"
            try {
                chapters = withContext(Dispatchers.IO) { client.getChapters(current, book.bookUrl) }
                selectedBook = book; selectedChapter = null; content = ""
                status = "目录读取完成：" + chapters.size + " 章"
            } catch (e: Exception) { status = e.message ?: "读取目录失败" }
            finally { loading = false }
        }
    }

    fun openChapter(chapter: ReaderChapter) {
        val current = authority ?: return
        val book = selectedBook ?: return
        scope.launch {
            loading = true; status = "正在读取章节正文…"
            try {
                content = withContext(Dispatchers.IO) { client.getChapterContent(current, book.bookUrl, chapter.index) }
                selectedChapter = chapter
                status = "正文读取完成：" + content.length + " 个字符"
            } catch (e: Exception) { status = e.message ?: "读取正文失败" }
            finally { loading = false }
        }
    }

    fun preGenerateImages() {
        val current = authority ?: run { status = "请先连接阅读器"; return }
        val book = selectedBook ?: run { status = "请先选择书籍"; return }
        val chapter = selectedChapter ?: run { status = "请先选择章节"; return }
        val settings = SavedImageGenerationSettings(baseUrl, apiKey, model, size)
        settingsStore.save(settings)
        scope.launch {
            loading = true; status = "正在读取真实分页并准备插图任务…"
            try {
                val result = withContext(Dispatchers.IO) {
                    ReaderImagePreGenerationWorkflow(client).generatePages(
                        authority = current, bookUrl = book.bookUrl, chapterIndex = chapter.index,
                        startPageIndex = startPage.toIntOrNull()?.coerceAtLeast(0) ?: 0,
                        pageCount = pageCount.toIntOrNull()?.coerceIn(1, 30) ?: 1,
                        settings = settings, promptPrefix = prompt,
                        onProgress = { completed, total -> scope.launch(Dispatchers.Main.immediate) { status = "正在生成插图：$completed/$total" } },
                    )
                }
                status = "完成：已生成并注册 " + result.size + " 张插图。请返回阅读器查看。"
            } catch (e: Exception) { status = e.message ?: "插图预生成失败" }
            finally { loading = false }
        }
    }

    fun preGenerateNextChapterImages() {
        val current = authority ?: run { status = "请先连接阅读器"; return }
        val book = selectedBook ?: run { status = "请先选择书籍"; return }
        val chapter = selectedChapter ?: run { status = "请先选择当前章节"; return }
        val nextChapter = chapters.filter { !it.isVolume && it.index > chapter.index }
            .minByOrNull { it.index }
            ?: run { status = "目录中没有下一章"; return }
        val settings = SavedImageGenerationSettings(baseUrl, apiKey, model, size)
        settingsStore.save(settings)
        scope.launch {
            loading = true
            status = "正在准备下一章《" + nextChapter.title + "》的全部分页…"
            try {
                val result = withContext(Dispatchers.IO) {
                    ReaderImagePreGenerationWorkflow(client).generateWholeChapter(
                        authority = current,
                        bookUrl = book.bookUrl,
                        chapterIndex = nextChapter.index,
                        settings = settings,
                        promptPrefix = prompt,
                        onProgress = { completed, total -> scope.launch(Dispatchers.Main.immediate) { status = "下一章插图生成进度：$completed/$total" } },
                    )
                }
                status = "完成：下一章《" + nextChapter.title + "》已生成并注册 " + result.size + " 张页内插图。"
            } catch (e: Exception) {
                status = e.message ?: "下一章插图预生成失败"
            } finally {
                loading = false
            }
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("shengtu", style = MaterialTheme.typography.headlineMedium)
        Text("阅读器连接：" + (authority ?: "未连接"))
        Text(status, style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { authority = client.detectAuthority(); loadBooks() }, enabled = !loading) { Text("连接并读取书架") }
            if (selectedBook != null) Button(onClick = { selectedBook = null; selectedChapter = null; chapters = emptyList(); content = ""; status = "已返回书架" }, enabled = !loading) { Text("返回书架") }
        }
        if (loading) CircularProgressIndicator()
        if (selectedBook == null) {
            Text("书架", style = MaterialTheme.typography.titleLarge)
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 280.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(books, key = { it.bookUrl }) { book ->
                    Card(Modifier.fillMaxWidth().clickable(enabled = !loading) { openBook(book) }) {
                        Column(Modifier.padding(12.dp)) {
                            Text(book.name, style = MaterialTheme.typography.titleMedium)
                            Text(book.author.ifBlank { "作者未知" })
                            if (book.durChapterTitle.isNotBlank()) Text("最近阅读：" + book.durChapterTitle)
                        }
                    }
                }
            }
        } else {
            Text("《" + selectedBook!!.name + "》目录", style = MaterialTheme.typography.titleLarge)
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 280.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(chapters, key = { it.index.toString() + ":" + it.url }) { chapter ->
                    Card(Modifier.fillMaxWidth().clickable(enabled = !loading) { openChapter(chapter) }) {
                        Text(chapter.title, Modifier.padding(12.dp))
                    }
                }
            }
        }
        selectedChapter?.let { chapter ->
            Text("正文预览：" + chapter.title, style = MaterialTheme.typography.titleMedium)
            Text(content.take(1200).ifBlank { "（正文为空）" }, style = MaterialTheme.typography.bodySmall)
            Text("页内插图预生成", style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(baseUrl, { baseUrl = it }, label = { Text("生图 API 地址") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(apiKey, { apiKey = it }, label = { Text("API Key") }, modifier = Modifier.fillMaxWidth(), singleLine = true, visualTransformation = PasswordVisualTransformation())
            OutlinedTextField(model, { model = it }, label = { Text("生图模型") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(size, { size = it }, label = { Text("图片尺寸，例如 1024x1024") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(prompt, { prompt = it }, label = { Text("插图风格 / 提示词前缀") }, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(startPage, { startPage = it.filter(Char::isDigit) }, label = { Text("起始页（从 0 开始）") }, modifier = Modifier.weight(1f), singleLine = true)
                OutlinedTextField(pageCount, { pageCount = it.filter(Char::isDigit) }, label = { Text("预生成页数") }, modifier = Modifier.weight(1f), singleLine = true)
            }
            Button(onClick = { preGenerateImages() }, enabled = !loading) { Text("生成并插入页内插图") }
            Button(onClick = { preGenerateNextChapterImages() }, enabled = !loading) { Text("提前生成下一章全部插图") }
        }
    }
}
