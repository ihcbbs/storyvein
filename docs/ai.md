# AI 阅读助手

## 目标与边界

AI 阅读助手在 `legado-E` 的原生 Android 客户端内实现，不嵌入外部服务。模型请求由手机直接发往用户填写的 OpenAI Chat Completions 兼容接口。

当前版本包含：

- 章节摘要与长章节分段概括。
- 划词“AI 解释”和“AI 总结”。
- 按书保存的结构化阅读记忆：剧情概述、人物、人物关系、地点、关键事实。
- 按已读进度逐章整理的 AI 追赶任务，支持暂停、继续、失败重试和跳过无正文章节。
- 人物关系图谱和文字关系列表。
- 多轮自由对话；对话按书保存在本机。
- 阅读菜单底栏的 AI 快捷入口，点按打开结构化记忆，长按打开自由对话。
- 记忆页顶部固定的快速跳转目录，以及按字段分行的清晰展示格式。

所有自动整理和对话上下文都只涉及已读范围：AI 追赶的目标章是当前阅读章节，对话包含结构化记忆、当前已读章节节选和最近对话。应用不会主动把阅读进度之后的章节发给模型。模型输出可能错误或遗漏，记忆和回答都应视为辅助信息，不是原文。

## 数据库与数据模型

数据库版本为 91。`AppDatabase` 声明 `AutoMigration(from = 90, to = 91)`，并提交了 `app/schemas/io.legado.app.data.AppDatabase/91.json`。升级安装保留已有书籍、阅读进度和 `ai_cache` 数据。新增三张表：

- `ai_book_memory`（`AiBookMemory`）：每本书一行，保存 `memoryJson`、`processedChapterIndex`、`processedChapterTitle`、`updatedAt`、`model`。
- `ai_catchup_state`（`AiCatchupState`）：每本书一行，保存 `runId`、`status`（`idle/running/paused/completed/failed`）、起止章节、下一个待处理章节、完成数、总数、跳过数、`lastError`、`updatedAt`。
- `ai_chat_messages`（`AiChatEntity`）：按 `bookUrl` 索引的对话消息，包含 `role`、`content`、`createdAt`。

`memoryJson` 对应 `AiMemoryDocument`：

```text
summary
characters[]: name, aliases[], role, status, faction, location, description,
              firstChapter, lastChapter
relationships[]: from, to, type, description, status, firstChapter, lastChapter
locations[]: name, kind, parent, description, firstChapter, lastChapter
keyFacts[]
```

### 记忆编解码与合并

- `AiMemoryCodec` 用 Gson 解析模型 JSON，也接受少量常见字段别名（如关系端点的 `source/target`、`keyFacts/keyPoints`），并对字符串长度做上限控制。存储前用同一编解码器生成稳定的 JSON；关系端点缺失时直接丢弃对应条目。
- `AiMemoryCodec.parseModelPatch(raw)` 要求模型返回有效 JSON 且至少包含一项可用更新，否则抛出 `AiRequestException`，让任务进入可重试的失败状态。
- `AiMemoryMerger.merge(current, patch, chapterIndex)`：
  - 人物按姓名和别名匹配，保留已有 `firstChapter`，把 `lastChapter` 推进到当前章；合并别名；空字段不覆盖旧值。
  - 人物关系按无序端点对 + 关系类型去重，同一对人物可以保留不同类型的关系；关系端点找不到人物时补充只有姓名和章节的占位人物。
  - 地点按名称合并；关键事实按去掉首尾空白后的内容去重，最多保留 80 条；剧情概述优先采用模型的新概述，为空时保留旧概述。
  - 所有文本字段都有长度上限，避免记忆无限增长。

## 数据流

### 章节摘要与划词（第一阶段）

1. `AiSettingsActivity` 读取或保存模型配置。
2. 阅读器把当前章节或选中文字传给 `AiResultDialog`。
3. `AiRepository` 生成缓存键；命中时直接读取 Room 的 `ai_cache`。
4. 未命中时 `AiClient` 向完整接口地址发送 `POST` 请求，请求体包含 `model`、`messages` 和 `stream=false`。
5. `AiProtocol` 提取文本、解析章节摘要 JSON 或错误信息。
6. 成功结果写入 `ai_cache` 并显示。

### 阅读页 AI 入口与记忆页快速跳转

- 阅读菜单底栏由 `view_read_menu.xml` 和 `ReadMenu.kt` 驱动，现在与目录、听书、界面、设置并列显示“AI”按钮。
- 点按底栏 AI 调用 `ReadMenu.CallBack.openAiMemory()`，打开当前书的 `AiMemoryActivity`；长按调用 `openAiChat()`，打开当前书的 `AiChatActivity`。底栏菜单先播放入场动画，事件触发时先收起菜单，再启动对应页面。
- 原有的阅读页右上角“AI 总结本章”“AI 阅读记忆”“和 AI 聊这本书”继续保留，底栏入口是补充入口，不替代原菜单。
- 记忆页标题下方放置 `HorizontalScrollView`，包含“进度、概述、事实、人物、关系、地点”六个固定按钮。点击按钮时，根据目标标题在滚动内容中的位置调用 `smoothScrollTo`，并扣除 8dp 的呼吸空间。

### AI 追赶

1. 点按阅读菜单底栏“AI”或从右上角菜单选择“AI 阅读记忆”打开 `AiMemoryActivity`。开始追赶前先确认模型已配置。
2. 用户确认后，`AiCatchupManager.start` 读取本书、章节目录和已有记忆。起点是 `processedChapterIndex + 1`，目标是 `book.durChapterIndex` 限制在目录最后一项之内；两者之间的章节数显示在确认对话框中。
3. 状态先写入 `ai_catchup_state`（`runId` 为本次启动时间），再用 `WorkManager` 的唯一工作名 `legado-ai-catchup-<hash(bookUrl)>` 入队 `AiCatchupWorker`。已有同书任务会被替换，旧 worker 的 `runId` 不再匹配，不能覆盖新状态。
4. Worker 尝试用 `setForeground` 显示“AI 追赶”通知，然后执行 `AiCatchupRunner.run`。应用清单为 WorkManager 的 `SystemForegroundService` 声明了 `dataSync` 前台服务类型，适配 Android 14+。
5. Runner 对每一章：
   - 用 `AiMemoryRepository.loadChapterText` 读取正文：先调用 `BookHelp.getContent`（本地书会读取本地文件，在线书优先读取缓存）；在线书没有缓存时再用书源通过 `WebBook.getContentAwait` 获取并保存。正文清理 HTML 标签后使用。
   - 卷名、空白章节或取不到正文的章节会被标记为已处理并跳过，计入 `skippedChapters`，不调用模型。
   - 可用章节发送“已有记忆 JSON + 新增章节正文”给模型。正文最多 18000 字；超过时在提示中说明只提供开头部分，不要求模型推测后文。
   - 模型返回 JSON 增量；解析、合并后写回 `ai_book_memory`，再按 `runId + status=running` 条件更新进度。
6. 全部章节结束后状态变为 `completed`，并显示“已追上当前进度”。模型/网络错误会保存为 `failed` 和 `lastError`，从失败章节继续；取消或暂停时状态变为 `paused`，已经完成的章节不会重做。
7. 用户在记忆页点“暂停追赶”会立即写入 `paused` 并取消该唯一工作。再次继续会从 `processedChapterIndex + 1` 重新入队；开始前仍会显示剩余章节数。

`AiCatchupManager` 没有为任务添加网络约束。模拟器中网络显示“已连接但未验证”时，WorkManager 的网络约束会把任务一直挂起；当前实现直接执行任务，由实际请求失败来呈现错误并允许重试。

### 结构化记忆提示词与展示

`AiMemoryRepository` 的系统提示词要求模型在保持 JSON 增量输出的同时，优先保证记忆的可读性：

- `summary` 控制为 80～200 字、最多 3 句，按时间顺序写清起因、关键行动和结果，不逐句复述正文，不写“本章”“这一章”等元话语。
- 人物只列本章直接出场且对剧情有作用的人，或身份、状态、阵营、位置发生明确变化的人；只被提到但没有新信息的名字不单列。人物说明用一句话写清作用或变化，不重复身份、状态和别名。
- 人物关系只列本章明确发生、确认或改变的关系，关系类型使用 2～6 个字的稳定称谓；同一对人物、同一种关系不重复，不输出“两人认识”这类无信息量说明。
- 地点只列本章直接出现且对情节有作用的地点；`parent` 只在上级地点明确时填写。
- `keyFacts` 只写未被概述充分表达、今后值得记住的短事实，通常 0～4 条，不重复概述、人物简介或关系说明。
- 人名、地名和关系称谓保持前后一致，别名放进 `aliases`，关系端点和人物字段使用最常用的正式姓名。
- 没有变化的数据不要重复输出；没有内容的数组返回空数组，不为了凑数输出。`summary` 始终返回更新后的整书已读概述。

`AiMemoryFormatter` 负责记忆页的展示格式：

- 剧情概述保持单段；关键事实使用简单项目符号。
- 人物以“姓名、身份、别名、状态、势力、位置、简介”为顺序，每个非空字段单独一行。
- 人物关系显示为“人物甲 与 人物乙：关系类型”，并在下面单独列出“说明”和“状态”。
- 地点按“名称、类型、上级地点、说明”分行显示。

这样，页面上的结构化内容与模型输出规则保持同一方向：先给概览，再按人物、关系、地点查看细节，避免把多个字段塞进一个长括号里。

### 自由对话

1. 对话页可从阅读菜单底栏长按 AI、右上角菜单或记忆页进入，按 `bookUrl` 加载 `ai_chat_messages`。
2. 用户发送消息时，先把用户消息写入数据库并刷新界面，再构造系统上下文：
   - 书名、作者、当前阅读章节和阅读进度；
   - 结构化阅读记忆的 JSON（并标明已整理到第几章）；
   - 当前已读章节节选，最多 6000 字。
3. `AiContextBuilder` 把对话历史限制为最近 12 条，每条最多 6000 字，并合并连续同角色消息。系统上下文始终作为第一条系统消息，不来自用户历史。
4. `AiChatRepository.sendMessage` 调用 `AiClient.chat`；成功后把助手消息写入数据库并刷新页面。失败时用户消息保留，界面显示错误，可再次提问。
5. 提示词要求只使用已读材料、不得推测未读章节、材料不足时明确说“根据已读内容无法确定”。当前章节正文来自 `AiMemoryRepository.loadChapterText`，同样只取当前已读章。
6. “清空对话”确认后删除本书 `ai_chat_messages`，不影响结构化记忆和章节摘要缓存。

### 人物关系图

`RelationshipGraphView` 是纯 Canvas 自绘 View，不依赖第三个图库。它从 `characters` 和 `relationships` 取出参与关系的角色，按关系数量排序后最多显示 10 个节点，节点均匀分布在圆周上，关系用线连接。节点内显示截断后的姓名，没有关系时显示空状态提示。图下方始终输出完整的文字关系列表，方便阅读和辅助功能。

## 关键文件

- `app/src/main/java/io/legado/app/ai/AiConfigStore.kt`、`AiSecretStore.kt`：模型配置与 AES-256-GCM 密钥存储。
- `AiProtocol.kt`、`AiClient.kt`、`AiRepository.kt`、`AiTextChunker.kt`：协议、请求、摘要缓存和分段。
- `AiMemoryModels.kt`、`AiMemoryCodec.kt`、`AiMemoryMerger.kt`、`AiMemoryFormatter.kt`、`AiTextSanitizer.kt`：记忆结构、JSON、合并规则、展示格式和正文净化。
- `AiMemoryRepository.kt`：章节正文读取、增量整理、标记跳过和重置数据。
- `AiCatchupManager.kt`、`AiCatchupRunner.kt`、`AiCatchupWorker.kt`、`AiCatchupNotifications.kt`：WorkManager 追赶、断点状态、前台通知与条件更新。
- `AiContextBuilder.kt`、`AiChatRepository.kt`：对话上下文、历史裁剪和请求。
- `ui/ai/AiSettingsActivity.kt`、`AiResultDialog.kt`：第一阶段设置和结果对话框。
- `ui/ai/AiMemoryActivity.kt`、`RelationshipGraphView.kt`、`AiChatActivity.kt`：记忆页、关系图和对话页。
- `ui/ai/AiUiDialogs.kt`：未配置时的统一提示。
- `data/entities/AiCache.kt`、`AiBookMemory.kt`、`AiCatchupState.kt`、`AiChatEntity.kt` 及对应 DAO。
- `AppDatabase.kt`：数据库版本 91 和迁移声明。
- `ReadBookActivity.kt`、`ReadMenu.kt`、`res/menu/book_read.xml`、`res/layout/view_read_menu.xml`：阅读页右上角菜单和底栏 AI 入口。

## 缓存与数据管理

- 章节摘要和划词结果使用 `ai_cache`；键由书籍地址、章节序号、模型名称、正文或选中文字决定。
- 结构化记忆、追赶状态和对话分别有独立表；重置本书记忆时删除三张表里的本书数据并取消任务，但不清除 `ai_cache`。
- 清空对话只删除本书对话。设置页的“清除 AI 缓存”只清除章节摘要和划词缓存。
- 对话历史不参与模型缓存；每次发送都重新构造已读上下文。
- AI 数据目前只保存在本机应用数据库，不进入上游 WebDAV/云备份导出。

## 成本与控制

- 每个需要整理的章节调用一次模型；开始追赶前显示将处理的章节数，用户确认后才入队。
- 跳过章节不调用模型。没有自动追赶：阅读到新章节后需要用户再次在记忆页确认。
- 单章记忆整理正文最多 18000 字；对话当前章节节选最多 6000 字。更长文本会被截断并在提示词中说明。
- 对话最多携带最近 12 条历史，每条最多 6000 字；连续同角色消息会合并，以减少无效轮次。
- 不内置 API Key，不提供共享模型额度。模型超时、HTTP 错误和 JSON 解析失败都会显示为错误，不自动无限重试。
- 当前没有流式输出。

## 隐私

- API Key 在 Android 6.0 及以上使用 Android Keystore 加密后存入应用私有 SharedPreferences。
- 不把请求正文、响应正文或 Authorization 请求头写入应用日志。
- 已移除上游原有的 Firebase Analytics 与 Firebase Performance 依赖。
- 用户选择的文字、当前章节、已读章节记忆和对话会发送到用户配置的模型服务。其他设备上的数据流不受本项目控制，用户需要自行确认服务条款、数据留存和计费规则。
- WorkManager 通知只显示书名和“正在整理已读章节”等任务信息；通知渠道默认重要性较低。

## 测试与验证

单元测试共 30 个，其中 AI 测试 22 个。第二阶段新增 7 个 AI 测试（`AiMemoryTest` 5 个、`AiContextBuilderTest` 2 个）；本轮第三阶段再新增 2 个，分别验证新的提示词要点和记忆展示格式：

- `AiProtocolTest`：请求体、响应文本、服务错误、摘要 JSON、缓存键。
- `AiTextChunkerTest`：短文本、长文本分段和分段上限。
- `AiClientTest`：本机一次性 HTTP 服务，覆盖 Authorization、请求体、响应和 401 映射。
- `AiMemoryTest`：JSON 往返、非法/空更新、人物别名与首次章节、关系合并、未知关系端点补齐、概述保留、事实去重、HTML 清理、提示词要点的简洁性与范围、人物关系地点的分项排版。
- `AiContextBuilderTest`：已读上下文、当前章节省略标记、历史裁剪和连续用户消息合并。

2026-12-19 在 Android 16（API 36）x86_64 模拟器中的实测：

- 从上一版本升级安装，数据库自动迁移 90→91，原有书籍、阅读进度、AI 缓存和加密配置保留。
- 导入单章 TXT 和三章长 TXT。三章书进度到第 3 章后发起追赶，确认框显示 1–3 章共 3 章；完成后 UI 显示“已整理至：第 3 章”，3 次模型请求，合并后的总结、事实、人物别名、关系与地点正确显示。
- 关系图绘制出 3 个节点和 2 条连线；图下方有对应的文字关系列表。
- 已测暂停、继续、完成状态；修复 Android 16 前台服务类型声明后，干净追赶未崩溃。
- 两轮对话分别发送 2 条和 4 条消息给模型（含系统消息），界面显示两轮问答；强杀进程后记录仍在；清空对话后为空，结构化记忆仍在。
- 阅读页溢出菜单显示“AI 总结本章”“AI 阅读记忆”“和 AI 聊这本书”，从菜单能打开正确书籍的记忆页和对话页。
- 第三阶段安装新包后，阅读页底栏同时显示目录、AI、听书、界面、设置五个入口。点按 AI 打开三章测试书的阅读记忆页，长按 AI 打开该书的对话页，两个行为均通过模拟器实测。
- 记忆页顶部六个快速跳转按钮均能滚动到对应区块；“人物”页按身份、别名、状态、简介分行显示，“人物关系”页按关系和说明分行显示，“地点”页按类型、上级地点、说明分行显示。
- 重置并重新追赶三章测试书时，模拟模型服务收到 3 次新的整理请求，返回结果正常合并并显示。提示词的新规则已由单元测试检查，运行时也确认未破坏三章追赶链路。
- 模拟器运行时通过 `adb reverse` 连接本机模拟模型服务，未调用真实第三方模型。真实模型的输出质量和费用取决于用户配置的服务。

构建验证使用 JDK 17、Gradle 8.14.4、Android SDK 36。`apksigner verify --verbose` 通过，APK 使用 Android Debug 证书，v1/v2 签名有效。

## 后续路线

1. 为记忆检索和长章节截断增加更细的分段/增量策略，降低单次请求的提示词长度。
2. 支持流式输出和更多模型协议，继续由用户自备配置。
3. 为在线书源正文获取失败提供更明确的手动重试与单章状态。
4. 增加记忆导出/备份能力，并评估与上游 WebDAV 备份的隔离方式。
