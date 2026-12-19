# AI 阅读助手 MVP

## 目标与边界

AI 阅读助手在 `legado-E` 的原生 Android 客户端内实现，不把 Rust/Vue 服务嵌入 APK。它只处理阅读页当前章节和用户选中的文字，模型请求由手机直接发往用户填写的服务。

本轮不包含整书结构化记忆、AI 追赶、关系图谱、自由对话和图片模型。它也不读取或发送用户未在阅读页打开的章节。

## 数据流

1. `AiSettingsActivity` 读取或保存模型配置。
2. 读取器把当前章节正文或选中文字传给 `AiResultDialog`。
3. `AiRepository` 生成缓存键。缓存命中时直接读取 Room 的 `ai_cache` 表，不调用模型。
4. 未命中时，`AiClient` 向完整接口地址发送 `POST` 请求，请求体包含 `model`、`messages` 和 `stream=false`。
5. 文本模型返回兼容 Chat Completions 的响应。`AiProtocol` 提取文本、解析章节摘要 JSON 或提取服务错误信息。
6. 成功结果写入 `ai_cache`，并在对话框中显示模型来源、复制与重新生成入口。

## 关键文件

- `AiConfigStore.kt`：保存接口地址、模型名称和加密后的 API Key。
- `AiSecretStore.kt`：使用 AndroidKeyStore 的 AES-256-GCM 加密 API Key，密钥不可导出。
- `AiProtocol.kt`：请求体、响应文本、摘要 JSON 和 HTTP 错误的纯数据处理。
- `AiClient.kt`：OkHttp 请求、超时、协程取消和网络错误转换。
- `AiRepository.kt`：章节分段、提示词、缓存读写和业务错误处理。
- `AiCacheKeys.kt`：基于 SHA-256 的缓存键。
- `AiSettingsActivity.kt`：设置与测试连接界面。
- `AiResultDialog.kt`：加载、结果、复制与重新生成界面。
- `ReadBookActivity.kt`：阅读页菜单和划词菜单入口。
- `AppDatabase.kt`：数据库版本 90，新增 `ai_cache` 表。

## 缓存策略

- 章节摘要键由书籍地址、章节序号、模型名称和截取后的章节正文决定。
- 划词键由动作类型、书籍地址、章节序号、模型名称和选中文字决定。
- 切换模型、修改章节内容或更换选中文字会生成新的缓存记录。
- 点击“重新生成”会跳过缓存读取，并在成功后覆盖同一条缓存。
- 设置页可以清除全部 AI 缓存，操作前会显示确认提示。
- 缓存只保存在本机，不参与上游的 WebDAV 或云备份。

## 文本边界与成本控制

- 每次划词最多发送 12000 字。
- 每次章节摘要最多处理 72000 字；超过 12000 字时按 12000 字一段，最多六段，先概括每段，再合并。
- 如果章节超过 72000 字，只会处理开头部分，并在结果和界面中明确说明。
- 缓存可以避免重复调用模型；没有自动请求模型的后台任务。
- 不内置 API Key，不提供共享模型额度。

## 隐私

- API Key 在 Android 6.0 及以上使用 Android Keystore 加密后存入应用私有 SharedPreferences。
- 不记录请求正文、响应正文或 Authorization 请求头到应用日志。
- 移除上游原有的 Firebase Analytics 与 Firebase Performance 依赖。
- 用户选择的文本和当前章节正文会发送到用户配置的模型服务。其他设备上的数据流不受本项目控制，用户需要自行确认服务条款、数据留存和计费规则。

## 验证

- `AiProtocolTest` 覆盖请求体、响应文本提取、服务错误、摘要 JSON 和缓存键。
- `AiTextChunkerTest` 覆盖短文本、长文本分段和分段数量上限。
- `AiClientTest` 使用本机一次性 HTTP 服务，覆盖 Authorization 请求头、请求体、响应解析和 401 错误映射。
- 构建验证使用 JDK 17、Gradle 8.14.4、Android SDK 36。
- 2026-12-19 在 Android 16（API 36）x86_64 模拟器中完成：安装 APK、保存设置、测试连接、章节摘要、缓存命中、重新生成和划词 AI 解释。
- 模拟器验收使用经 `adb reverse` 连接到模拟器的本机模拟模型服务，没有调用真实第三方模型。运行中检查了应用偏好文件：其中没有明文 API Key，只有 `v1:` 开头的加密值。

## 后续路线

1. 增加整书结构化记忆，按已读进度增量更新，并对模型输出做结构校验。
2. 增加后台批量整理已读章节，带取消、断点、预算提示和失败重试。
3. 增加人物关系与地点视图。
4. 按需支持原生 Responses、Claude、Gemini 协议或图片模型，继续由用户自备配置。
