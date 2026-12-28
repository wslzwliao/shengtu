# Legado with MD3 宿主接口核对

核对对象：[wslzwliao/legado-with-MD3](https://github.com/wslzwliao/legado-with-MD3)，分支 `main`。

本文件记录当前源码中已确认的接口，不把尚未实现的能力当作现有 API。

## 1. 已确认：ReaderProvider

源码位置：

`app/src/main/java/io/legado/app/api/ReaderProvider.kt`

Provider authority 按宿主实际包名动态生成：

```text
<宿主 applicationId>.readerProvider
```

宿主 API 文档说明外部应用需要声明：

```xml
<uses-permission android:name="io.legado.READ_WRITE" />
```

注意：debug/release 或不同 flavor 的 applicationId 可能不同，客户端不能把 authority 永久写死；需要按安装包信息或明确配置确定。

已在 ReaderProvider 源码中确认的查询路径：

| 用途 | URI path | 参数 |
|---|---|---|
| 获取书架 | `books/query` | 无 |
| 获取目录 | `book/chapter/query` | `url` |
| 获取章节正文 | `book/content/query` | `url`、`index` |
| 获取封面 | `book/cover/query` | `path` |
| 获取书源 | `bookSource/query` | `url` |
| 获取全部书源 | `bookSources/query` | 无 |

查询返回 Cursor，结果列名为 `result`，其内容是 JSON 字符串。调用方应处理空 Cursor、权限拒绝、宿主未安装、JSON 结构变化和查询异常。

已确认的写入路径包括书籍插入、书源插入/删除等。当前阶段只需要读取书架、目录和正文；不应为了插件功能擅自修改阅读器的书籍或阅读进度。

## 2. 不能据此推断的能力

当前核对到的 ReaderProvider 并不等同于完整插件 SDK。现有源码不能证明它支持：

- 获取“当前正在阅读”的书籍和章节（现有查询需要书籍 URL 和章节 index）。
- 获取用户当前选中的文本或阅读页可见上下文。
- 从阅读器内部直接启动 shengtu 并传递上下文。
- 把 shengtu 生成的图片自动插入正文或绑定到章节。
- 由 shengtu 注册阅读器菜单、工具栏按钮或扩展页面。

这些能力需要继续检查宿主 Activity/阅读界面/Manifest，或在宿主侧新增明确、最小化、可测试的集成接口。

## 3. 初期连接策略

第一版采用显式连接：
1. 用户在 shengtu 中连接已安装的 Legado with MD3。
2. 检查宿主包名和 Provider authority。
3. 通过 ContentResolver 读取书架。
4. 用户选择一本书，再读取目录。
5. 用户选择章节，再读取正文。
6. 用户明确触发 AI 操作后才发送所选上下文。

这种方式不依赖未经证实的“当前章节”接口，可以先验证端到端数据链路。

## 4. 需要进一步验证

- Manifest 中 Provider 的 exported、readPermission、writePermission 和 authority 配置。
- 权限名称在实际安装变体中的声明方式。
- ContentProvider 返回的 Book、Chapter 和正文 JSON 的准确结构。
- 正文分页、网络书籍缓存和超长章节的行为。
- 当前阅读位置与选中文本是否有现成 Intent/广播/接口。
- 插图的推荐保存路径、书籍关联字段及宿主展示入口。

## 5. 验收标准

宿主适配层至少通过以下测试：
- 宿主未安装时给出可理解提示。
- 无权限时给出授权提示，不崩溃。
- 能读取书架并解析书籍条目。
- 能按用户选择的书籍读取目录。
- 能读取指定章节正文，并正确处理空正文和异常。
- 正文只有在用户触发 AI 功能时才被加入请求。
