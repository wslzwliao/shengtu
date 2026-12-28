# shengtu

**shengtu（生图）** 是面向 Legado with MD3 的 AI 阅读伴生应用。

它不重复实现书架、章节管理或小说阅读器。阅读器继续由宿主项目负责；shengtu 聚焦 AI 能力与阅读上下文的连接。

## 项目定位

- **宿主阅读器**：[wslzwliao/legado-with-MD3](https://github.com/wslzwliao/legado-with-MD3)
- **能力来源**：[wslzwliao/yuedu](https://github.com/wslzwliao/yuedu)
- **本项目**：把 yuedu 中可复用的 AI 核心能力迁移为 Android 伴生应用，并逐步建立稳定的宿主集成协议。

## 当前实现

当前仓库已经包含 Android 工程初始骨架和只读宿主连接原型：

- 检测当前宿主 release/debug Provider authority。
- 读取书架。
- 选择书籍并读取目录。
- 选择章节并读取正文预览。
- 对 Provider 不可用、权限异常和宿主业务错误进行基本提示。
- GitHub Actions 自动构建 debug APK。

**当前还没有接入 AI 模型请求、生图、角色记忆或正式插件入口。** 目前也没有经过真机验证的 APK 发布包。

## 技术要求

当前构建配置：

- Android Gradle Plugin：9.4.1
- Gradle：9.6.0
- Kotlin：2.5.0（Compose Compiler plugin）
- JDK：17
- Android SDK：37.2
- minSdk：26

## 文档

- [架构与迁移计划](docs/architecture.md)
- [宿主 API 现状与集成边界](docs/host-api.md)

## 基本原则

1. 阅读器 UI 与书籍数据仍以宿主为准，不复制第二套书架/阅读器。
2. 先复用 yuedu 中与 UI、Node.js 运行环境无关的核心逻辑。
3. Android 网络请求、密钥存储、文件访问和后台任务使用 Android 适配实现。
4. 不把未验证的宿主接口写成既定能力；新增集成点必须先在宿主仓库实现并测试。
5. 阅读正文只有在用户明确触发 AI 操作后才发送给模型服务商。
6. 不实现绕过模型供应商安全机制的提示词改写或输出还原。
