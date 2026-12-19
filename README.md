# 阅读 AI（Legado AI Reader）

阅读 AI 是基于 [Luoyacheng/legado-E](https://github.com/Luoyacheng/legado-E) 的 GPL-3.0 Android 阅读应用修改版。它保留上游的书源、书架、本地阅读和朗读等功能，并新增一个可选、原生、用户自备模型密钥的 AI 阅读助手。

当前版本在章节摘要 MVP 的基础上，加入了按书保存的结构化阅读记忆、AI 追赶已读章节、人物关系图谱和自由对话；仍是 debug 测试版。书源、书籍正文和模型服务均不由本项目提供。

<img src="docs/images/ai-memory.png" alt="AI 阅读记忆" width="220"> <img src="docs/images/ai-memory-graph.png" alt="人物关系图谱" width="220"> <img src="docs/images/ai-chat.png" alt="和 AI 聊这本书" width="220"> <img src="docs/images/read-overflow-ai.png" alt="阅读页 AI 菜单" width="220">

## 当前已实现

- 模型配置：兼容 OpenAI Chat Completions 的完整接口地址、模型名称和可选 API Key，支持连接测试。
- 章节摘要：阅读页右上角菜单“AI 总结本章”，摘要和要点显示在可滚动、可选择的对话框中；长章节自动分段概括，超过 72000 字时说明只分析开头部分。
- 划词解释与总结：选中文字后打开“更多”，选择“AI 解释”或“AI 总结”。
- 结构化阅读记忆：每本书独立保存剧情概述、人物（别名、身份、状态、阵营、位置、简介）、人物关系、地点和关键事实。模型只输出本章新增或变化的 JSON，应用负责校验、去重、合并别名、保留首次出现章节，并为关系端点补齐占位人物。
- AI 追赶：在“AI 阅读记忆”中把本书从上次整理位置逐章整理到当前阅读进度。开始前显示将处理的章节范围和次数，确认后才调用模型；支持暂停、继续、失败重试和跳过无正文的章节。后台使用 WorkManager，并在支持的系统上以前台服务显示通知。
- 人物关系图谱：用自绘的环形关系图展示角色和关系，同时在图下方给出完整的文字关系列表，避免只能依赖图形理解。
- 自由对话：在“和 AI 聊这本书”中多轮问答。模型上下文包含书名、作者、当前阅读进度、结构化记忆和当前已读章节节选，不带未读章节；对话按书保存在本机，进程重启后仍保留。
- 本机数据管理：章节摘要与划词结果有缓存；重置本书记忆会停止追赶并删除本书结构化记忆、追赶状态和对话记录，但不会删除章节摘要缓存；清空对话只删除对话。
- 隐私与密钥：Android 6.0 及以上使用 Android Keystore 的 AES-GCM 加密保存 API Key；已移除 Firebase 统计和性能依赖。模型请求由手机直接发往用户填写的服务。
- 错误提示：覆盖常见的 API Key 无效、额度或频率限制、接口地址或模型不存在、网络超时等情况；追赶失败会显示失败原因并保留已完成进度。

## 使用

1. 安装 debug APK，或在 Android Studio 中运行 `app` 配置。
2. 打开“我的”，点击“AI 阅读助手”。
3. 填写完整的接口地址，例如 `https://api.openai.com/v1/chat/completions`，再填写模型名称和 API Key。本地模型服务可留空 API Key。
4. 点击“测试连接”。成功后返回阅读页。
5. 在阅读页右上角菜单选择“AI 总结本章”，即可生成当前章节的摘要和要点。
6. 长按选中文字，打开“更多”，选择“AI 解释”或“AI 总结”。
7. 在阅读页右上角菜单选择“AI 阅读记忆”。第一次点击“追赶已读章节”时，会先确认将处理的章节范围；确认后逐章调用模型。可以暂停、继续或失败后重试。
8. 记忆页展示已读剧情概述、关键事实、人物、人物关系图谱与关系列表、地点。点击“和 AI 聊这本书”可进入对话。
9. 需要清空某本书的数据时，在记忆页使用“重置本书记忆”；它不会删除章节摘要缓存。对话页的“清空对话”只删除本书对话。
10. 如果接口没有配置，应用会提示先完成配置。

## 构建

需要 JDK 17、Android SDK Platform 36 和 Android SDK Build-Tools 36.0.0。

```powershell
$env:JAVA_HOME = "C:\path\to\jdk-17"
$env:ANDROID_HOME = "C:\path\to\android-sdk"
.\gradlew.bat :app:assembleDebug
```

debug APK 位于 `app/build/outputs/apk/app/debug/`，文件名形如 `legado_app_3.xx.xxxxxxxx.apk`。

单元测试：

```powershell
.\gradlew.bat :app:testDebugUnitTest
```

## 验证记录

2026-12-19 在本机完成以下验证：

- `:app:assembleDebug` 构建成功，APK 使用 Android Debug 证书签名。
- `apksigner verify --verbose` 通过，APK Signature Scheme v1 和 v2 均有效。
- `:app:testDebugUnitTest` 的 28 个单元测试全部通过，其中 20 个是 AI 测试（本轮新增 7 个：记忆编解码与合并、对话上下文与历史裁剪）。
- Room 数据库版本 91 的 schema 已生成并随源码提交；自动迁移 90→91，升级安装后原有书籍、阅读进度和 `ai_cache` 数据保留。
- 在 Android 16（API 36）x86_64 模拟器中升级安装 APK，并通过本机模拟模型服务完成以下实测：
  - AI 设置页、保存配置、连接测试，以及章节摘要、缓存命中、重新生成和划词解释的回归测试均通过。
  - 导入本地 TXT 后，“AI 阅读记忆”可以打开并提示尚未生成结构化记忆；确认追赶后页面显示完成状态、已整理章节和结构化内容。第一次三章长书追赶共发出 3 次模型请求。
  - 三章测试书追赶后，模型增量结果被合并：最终显示“已整理至：第 3 章”，剧情概述更新，关键事实合并去重，顾言显示别名“沈明远”，关系列表包含“林舟 · 邻居 · 周伯”和“顾言 · 合作请求 · 林舟”，关系图绘制出 3 个节点和 2 条连线。
  - 已验证暂停状态、继续追赶、完成状态，以及后台任务的前台通知服务；Android 16 下为 `SystemForegroundService` 声明了 `dataSync` 前台服务类型，修复版一次干净追赶没有崩溃。
  - 对话页第一轮请求携带系统提示和 1 条用户消息，第二轮请求携带之前的用户、助手消息，共 4 条消息；两轮回答都显示在界面上。强杀进程再打开对话页，历史仍在；“清空对话”确认后对话为空，结构化记忆不受影响。
  - 阅读页右上角菜单显示“AI 总结本章”“AI 阅读记忆”“和 AI 聊这本书”；从菜单进入后，记忆页和对话页打开的是当前这本书。
- 以上运行时验收使用 `adb reverse` 连接的本机模拟模型服务，没有调用真实第三方模型。

## 项目结构

- `app/src/main/java/io/legado/app/ai/`：模型配置、密钥存储、协议处理、网络客户端、缓存键、结构化记忆（`AiMemoryModels/Codec/Merger`）、追赶任务（`AiCatchupManager/Worker/Runner/Notifications`）、对话上下文与对话仓库。
- `app/src/main/java/io/legado/app/ui/ai/`：AI 设置页、章节结果对话框、阅读记忆页、关系图视图、自由对话页。
- `app/src/main/java/io/legado/app/data/entities/`：`AiCache`、`AiBookMemory`、`AiCatchupState`、`AiChatEntity` 及对应 DAO。
- `app/schemas/io.legado.app.data.AppDatabase/91.json`：Room 91 schema。
- `docs/ai.md`：架构、数据边界、成本控制与验证说明。
- `docs/images/`：模拟器验收截图。
- `docs/upstream-legado-E-README.md`：上游 legado-E 的 README 原文。

## 限制

- AI 功能需要 Android 6.0 或更高版本。Android 5.x 仍可使用上游的阅读功能，但不能在应用内保存加密的模型密钥。
- 当前只实现 OpenAI Chat Completions 兼容协议的文本模型，不支持流式输出、原生 Claude/Gemini 协议或图片模型。
- 结构化记忆只覆盖实际处理过的章节。在线章节没有缓存且书源取正文失败时，该章会被跳过并在界面提示，记忆可能因此不完整。
- 每次追赶一章节都会调用一次模型；应用不会自动追赶，必须由用户确认开始。模型费用由用户与服务商结算。
- 对话只把结构化记忆、当前已读章节节选和最近若干轮对话发给模型，不会主动带入未读章节；仍可能存在模型误读、遗漏或编造。
- 关系图为简单的环形布局，最多展示 10 个参与关系的主要角色；完整关系以图下方文字列表为准。
- 当前 AI 数据只保存在本机，不进入上游的 WebDAV/云备份导出。
- 本次运行时验收使用本地模拟模型服务验证接口、界面、持久化和任务链路；真实模型的输出质量与费用取决于用户选择的服务。

## 许可证与归属

本项目按 GPL-3.0 分发，详见 [LICENSE](LICENSE)。它继承自 Luoyacheng/legado-E，后者继承自 gedoor/legado；上游版权和许可声明保持不变。本项目相对上游的修改记录保存在 Git 提交历史和本文档中。

AI 功能范围参考了公开项目 [Maple0517/reader-next](https://github.com/Maple0517/reader-next) 所描述的能力方向，但没有复制该仓库的代码；该仓库没有许可证。本仓库中的 AI 实现和提示词均为独立编写。
