# shengtu

**shengtu（生图）** 是面向 Legado with MD3 的 AI 阅读伴生应用/插件项目。

它不重复实现书架、章节管理或小说阅读器。阅读器继续由宿主项目负责；shengtu 聚焦 AI 能力与阅读上下文的连接。

## 项目定位

- **宿主阅读器**：[wslzwliao/legado-with-MD3](https://github.com/wslzwliao/legado-with-MD3)
- **能力来源**：[wslzwliao/yuedu](https://github.com/wslzwliao/yuedu)
- **本项目**：把 yuedu 中可复用的 AI 核心能力迁移为 Android 伴生应用，并逐步建立稳定的宿主集成协议。

## 目标能力

- 多模型供应商与协议适配（OpenAI Chat Completions、OpenAI Responses、Gemini、Anthropic）
- 请求构建、响应归一化、错误处理与可恢复输出
- 按书籍/角色组织的连续性记忆
- 角色资料提取、提示词辅助与任务历史
- 生图能力及生成结果与书籍/章节的关联
- 读取当前书籍、目录和章节正文等阅读上下文

## 当前阶段

本仓库刚初始化。当前优先完成宿主 API 核对、插件交互边界和数据协议设计，再实现 Android 端能力。**目前还没有可安装 APK，也没有宣称宿主已经提供完整的动态插件 API。**

## 文档

- [架构与迁移计划](docs/architecture.md)
- [宿主 API 现状与集成边界](docs/host-api.md)

## 基本原则

1. 阅读器 UI 与书籍数据仍以宿主为准，不复制第二套书架/阅读器。
2. 先复用 yuedu 中与 UI、Node.js 运行环境无关的核心逻辑。
3. Android 网络请求、密钥存储、文件访问和后台任务使用 Android 适配实现。
4. 不把未验证的宿主接口写成既定能力；新增集成点必须先在宿主仓库实现并测试。
5. 遵守模型供应商的使用政策，不实现绕过安全审核或规避内容政策的提示词变换。
