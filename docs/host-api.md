# Legado with MD3 宿主接口核对

核对对象：[wslzwliao/legado-with-MD3](https://github.com/wslzwliao/legado-with-MD3)，分支 `main`。

本文只记录当前宿主源码中能够直接确认的能力。源码变更后需要重新核对，不把尚未实现的能力当作现有 API。

## 1. Provider 注册与 authority

源码位置：

- `app/src/main/AndroidManifest.xml`
- `app/src/main/java/io/legado/app/api/ReaderProvider.kt`

Manifest 当前注册：

```xml
<provider
    android:name=".api.ReaderProvider"
    android:authorities="${applicationId}.readerProvider"
    android:enabled="true"
    android:exported="true" />
```

当前 `app/build.gradle.kts` 中：

- namespace：`io.legado.app`
- release applicationId：`io.legato.kazusa`
- debug 变体追加 applicationIdSuffix：`.debug`
- minSdk：26
- Java/Kotlin toolchain：21

因此当前构建配置下的 authority 是：

- release：`io.legato.kazusa.readerProvider`
- debug：`io.legato.kazusa.debug.readerProvider`

注意：authority 必须以实际安装的构建变体为准，不能使用 namespace 推断，也不能固定写成上游旧包名。

### 权限核对结果（重要）

宿主的 `api.md` 写明调用方需要声明：

```xml
<uses-permission android:name="io.legado.READ_WRITE" />
```

但当前检查到的 `app/src/main/AndroidManifest.xml` 中，ReaderProvider 声明没有配置 `android:readPermission`、`android:writePermission` 或 `android:permission`。当前源码中也未在该 Provider 声明处看到权限绑定。

所以，**不能仅凭 api.md 就认定 Provider 已经实施了 READ_WRITE 权限保护**。实际调用前必须用目标 APK 的合并 Manifest 和真机 ContentResolver 测试确认。由于 Provider 当前为 `exported=true`，在确认访问控制之前，不应把它视为已受权限保护的接口；宿主维护者应评估是否需要增加明确的读取权限保护。

## 2. 已确认的读取接口

`ReaderProvider.query()` 当前只把 `url`、`index`、`path` 三个 URI 参数传给 Controller。

| 用途 | URI path | 参数 |
|---|---|---|
| 获取书架 | `books/query` | 无 |
| 获取目录 | `book/chapter/query` | `url` |
| 获取章节正文 | `book/content/query` | `url`、`index` |
| 获取封面 | `book/cover/query` | `path` |
| 获取指定书源 | `bookSource/query` | `url` |
| 获取全部书源 | `bookSources/query` | 无 |

示例（将 authority 替换为实际安装版本）：

```text
content://io.legato.kazusa.readerProvider/books/query
content://io.legato.kazusa.readerProvider/book/chapter/query?url=<bookUrl>
content://io.legato.kazusa.readerProvider/book/content/query?url=<bookUrl>&index=<chapterIndex>
```

查询返回 Cursor，列名为 `result`。读取方式为 `cursor.getString(cursor.getColumnIndexOrThrow("result"))`（文档示例也使用 `getString(0)`）。该字符串是 Gson 序列化后的 `ReturnData`：

- 成功：`isSuccess=true`，`errorMsg=""`，业务结果位于 `data`。
- 失败：`isSuccess=false`，错误原因位于 `errorMsg`。

调用方必须处理空 Cursor、Cursor 关闭、Provider 不存在、权限拒绝、JSON 解析失败和宿主返回业务错误。

## 3. 数据结构与正文行为

### 书架数据

`books/query` 调用 `BookController.getBookshelf()`，从宿主书籍数据库读取书籍列表。Book 中包含常用字段：

- 身份与元数据：`bookUrl`、`name`、`author`、`origin`、`originName`
- 封面与简介：`coverUrl`、`customCoverUrl`、`intro`、`customIntro`
- 目录信息：`tocUrl`、`totalChapterNum`、`latestChapterTitle`
- 最近阅读记录：`durChapterIndex`、`durChapterTitle`、`durChapterPos`、`durChapterTime`

这些字段可以帮助 shengtu 展示书架和“最近阅读位置”提示，但它们不等于阅读器当前打开页面的实时状态，也不能证明用户此刻正在阅读该书。

### 目录数据

目录条目类型为 `BookChapter`，常用字段包括：

- `bookUrl`、`url`、`index)、`title`
- `isVolume`、`tocLevel`、`isVip`、`isPay`
- `wordCount`、`tag`

正文查询的 `index` 是目录章节索引，不应擅自当作从 1 开始的显示序号。UI 可以单独格式化显示，但请求时应使用返回条目的原始 index。

### 正文数据

`book/content/query` 调用 `BookController.getBookContent()`：

- 正文从章节缓存读取；缓存不存在时，网络书籍可能触发书源取正文。
- 正文经过宿主的 `ContentProcessor` 处理。
- 默认返回 `data` 为字符串的正文内容。
- 本地漫画书籍通过此接口会返回错误，不应当作普通文本章节处理。
- 章节尚未进入数据库时，Controller 会短暂等待后再返回未找到错误。

Controller 内部虽有 `format=semantic` 分支，但当前 ReaderProvider 没有把 URI 的 `format` 参数传入 Controller，因此不能依赖 ContentProvider 暴露该语义化格式。第一版只按普通正文字符串处理。

正文可能很长。客户端应避免在主线程查询，限制并发，提供加载状态，并在发起 AI 请求前明确展示将发送的文本范围。

## 4. 写入接口与第一版边界

Provider 还注册了书籍插入、书源插入/删除等写入路径；Controller 也有保存阅读进度的实现，但当前 Provider 的 URI matcher 中没有注册对应的 `book/progress` 路径。

第一版只读，不调用书籍插入、书源修改或阅读进度写入接口。尤其不能为了保存 AI 任务状态而覆盖宿主阅读进度。

## 5. 当前无法确认的能力

当前源码不能证明 Provider 或阅读界面支持：

- 精确获取当前正在阅读的书籍、当前可见章节和实时阅读位置。
- 获取用户在阅读页选中的文本。
- 从阅读器内部直接启动 shengtu 并传递当前上下文。
- 注册阅读器菜单、工具栏按钮或扩展页面。
- 将 shengtu 生成的图片自动插入正文或绑定章节。

`Book.durChapterIndex` 等字段只是数据库中的阅读记录，可用于辅助展示最近阅读位置，不等价于实时阅读会话接口。

## 6. 第一版连接策略

1. 用户在 shengtu 中显式选择已安装的宿主构建版本。
2. 解析或配置对应 authority，并检查 Provider 是否可访问。
3. 读取书架，展示书名、作者和最近阅读位置。
4. 用户选择一本书后读取目录。
5. 用户选择章节后读取正文。
6. 用户明确触发 AI 操作，并确认发送的上下文范围后，才将正文交给模型服务商。

## 7. 下一步验证清单

- [ ] 获取目标 APK 的最终合并 Manifest，确认 Provider authority 与权限配置。
- [ ] 在真机安装 release/debug 目标变体，验证 ContentResolver 读取结果。
- [ ] 检查 Provider 的访问控制；若确实无权限保护，先与宿主侧确定修复方案。
- [ ] 保存脱敏后的书架、目录、正文 JSON 样例，建立解析测试。
- [ ] 验证本地书、网络书、空目录、未缓存章节、超长章节和漫画书籍的行为。
- [ ] 检查阅读器是否有现成的外部启动、当前章节或选中文本接口。

## 8. 验收标准

宿主适配层至少通过以下测试：

- 宿主未安装或 authority 不存在时给出可理解提示。
- Provider 访问失败或权限拒绝时不崩溃。
- 能读取书架并解析书籍条目。
- 能按用户选择的书籍读取目录。
- 能读取指定章节正文，并正确处理空正文和异常。
- 正文只有在用户明确触发 AI 功能后才加入请求。
- 不写入宿主书籍、书源或阅读进度。
