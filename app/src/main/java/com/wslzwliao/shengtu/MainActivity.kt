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

    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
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
            Text("正文预览：${chapter.title}", style = MaterialTheme.typography.titleMedium)
            Text(
                text = content.take(1200).ifBlank { "（正文为空）" },
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
