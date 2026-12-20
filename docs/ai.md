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
- 阅读菜单底栏的 AI 快捷入口：点按总结本章，长按打开结构化记忆；自由对话从右上角菜单和记忆页进入。
- 记忆页顶部固定的快速跳转目录，以及按字段分行的清晰展示格式。
- 阅读检查点：把当前段冻结为历史分段，之后只整理最后一个检查点到当前位置的内容。
- 章节摘要和划词总结使用 `reasoning_effort: "none"`，结构化记忆追赶使用 `"low"`；兼容服务拒绝该字段时自动去掉重试。
- 读取 TXT/EPUB 正文时跳过封面、目录、卷名等空页，并从真实章节读取摘要所需正文；本地 TXT 支持 `===第一章 …===` 等包裹标题的兜底规则。

所有自动整理和对话上下文都只涉及已读范围：AI 追赶的目标章是当前阅读章节，对话包含结构化记忆、当前已读章节节选和最近对话。应用不会主动把阅读进度之后的章节发给模型。模型输出可能错误或遗漏，记忆和回答都应视为辅助信息，不是原文。

## 数据库与数据模型

数据库版本为 92。`AppDatabase` 声明 `AutoMigration(from = 90, to = 91)` 和 `AutoMigration(from = 91, to = 92)`，并提交了 `app/schemas/io.legado.app.data.AppDatabase/91.json`、`92.json`。升级安装保留已有书籍、阅读进度、`ai_cache` 和已有记忆数据。数据库 91 引入三张 AI 表：

- `ai_book_memory`（`AiBookMemory`）：每本书一行，保存当前活动分段的 `memoryJson`、`startChapterIndex`（92 新增，默认 0）、`processedChapterIndex`、`processedChapterTitle`、`updatedAt`、`model`。
- `ai_catchup_state`（`AiCatchupState`）：每本书一行，保存 `runId`、`status`（`idle/running/paused/completed/failed`）、起止章节、下一个待处理章节、完成数、总数、跳过数、`lastError`、`updatedAt`。
- `ai_chat_messages`（`AiChatEntity`）：按 `bookUrl` 索引的对话消息，包含 `role`、`content`、`createdAt`。

数据库 92 新增 `ai_memory_checkpoints`（`AiMemoryCheckpoint`），每一行是已冻结的历史分段：`id`、`bookUrl`、`startChapterIndex`、`endChapterIndex`、`endChapterTitle`、`memoryJson`、`createdAt`、`model`。`AiMemoryCheckpointDao` 按 `bookUrl` 读取，按结束章节倒序返回；`resetMemoryAndChat` 会删除本书的检查点。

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
4. 未命中时 `AiClient` 向完整接口地址发送 `POST` 请求，请求体包含 `model`、`messages` 和 `stream=false`；章节总结和划词总结额外发送 `reasoning_effort:"none"`，结构化追赶发送 `"low"`，其余请求不发送该字段。
5. `AiProtocol` 提取文本、解析章节摘要 JSON 或错误信息。
6. 成功结果写入 `ai_cache` 并显示。

### 章节正文读取、EPUB 与 TXT 兼容

- `ReadBookActivity.showAiChapterSummary()` 不再要求 `ReadBook.curTextChapter.getContent()` 非空。`AiChapterTextLoader.findReadableChapter(bookUrl, startIndex)` 会按章节序号读取 `BookHelp` 正文（在线书无缓存时回退 `WebBook`），再用 `ContentProcessor` 取出不含标题的展示文本。
- `AiMemoryRepository.loadChapterText` 会拒绝空白、只有图片、正文与章节标题完全相同的卷名页，以及标题为 `cover`、`目录`、`contents`、`版权` 等导航页的章节。当前页不可读时，摘要流程向后最多扫描 20 章，找到最近的可读章节后提示“已改为总结《…》”；因此 EPUB 封面页会落到《序》，卷名空页会落到《第一章 旧土》。
- `TxtTocSupport.wrappedChapterRule` 是 `===第一章 旧土===`、`===新篇 第1章 …===`、`===终篇 73章 …===`、`===番外…===` 一类标题的兜底规则，匹配 `===` 包裹的标题并排除“感谢大家”“请假”等作者话；替换脚本会去掉首尾 `=` 与空白。
- `TextFile.getTocRule` 把兜底规则放在候选规则列表最前。旧书已缓存的 `tocUrl` 若明显不如兜底规则，`TextFile.upgradeCachedWrappedToc` 会在刷新目录时替换；`ReadBookViewModel` 还会通过 `TextFile.shouldRefreshCachedToc` 在打开本地 TXT 时做一次轻量比较并自动重建，旧书不需要手动删除。
- `AiResultDialog.currentChapterText()` 只在当前 `TextChapter` 正好是目标章节且内容非空时复用它，否则按 `bookUrl + chapterIndex` 走上述直接读取，因此自动跳过的目标章节也能加载。

### 阅读页 AI 入口与记忆页快速跳转

- 阅读菜单底栏由 `view_read_menu.xml` 和 `ReadMenu.kt` 驱动，现在与目录、听书、界面、设置并列显示“AI”按钮。
- 单点底栏 AI 调用 `ReadMenu.CallBack.showAiChapterSummary()`，执行与右上角“AI 总结本章”相同的 `ReadBookActivity.showAiChapterSummary()`；长按调用 `openAiMemory()`，打开当前书的 `AiMemoryActivity`。底栏按钮的 `contentDescription` 为“AI 总结本章。长按打开结构化阅读记忆”。
- 原有的阅读页右上角“AI 总结本章”“AI 阅读记忆”“和 AI 聊这本书”继续保留；自由对话从右上角和记忆页进入，底栏单击不再直接打开记忆页。
- 记忆页标题下方放置 `HorizontalScrollView`，包含“进度、概述、事实、人物、关系、地点”六个固定按钮。点击按钮时，根据目标标题在滚动内容中的位置调用 `smoothScrollTo`，并扣除 8dp 的呼吸空间。

### AI 追赶

1. 长按阅读菜单底栏“AI”或从右上角菜单选择“AI 阅读记忆”打开 `AiMemoryActivity`。开始追赶前先确认模型已配置。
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

### 阅读检查点分段

- `ai_book_memory` 中的 `memoryJson` 表示**当前活动分段**，从 `startChapterIndex` 开始。`ai_memory_checkpoints` 中的每一行是一个冻结的历史分段，范围 `[startChapterIndex, endChapterIndex]`，保存创建当时的 `memoryJson`。
- `AiMemoryRepository.createCheckpoint(book, active, chapter)` 先校验 `active.processedChapterIndex == chapter.index` 且当前段至少处理过一章，然后在 `appDb.withTransaction` 中原子完成：插入历史分段（`endChapterIndex = chapter.index`）、把当前记忆 JSON 重置为空文档、`startChapterIndex = chapter.index + 1`、`processedChapterIndex = chapter.index`、清空 `processedChapterTitle`，并删除本书 `ai_catchup_state`。
- 因此检查点之后的活动分段从“检查点的下一章”开始；之后的追赶仍走同一 `processedChapterIndex + 1` 逻辑，只把新增章节并入当前分段，不会读写旧分段。历史分段不再重新分析。
- 记忆页的 `tv_segment_scope` 显示“当前段：第 X 章至第 Y 章”“当前段：从第 X 章开始，尚未整理”或“历史分段：第 X 章至第 Y 章”；`btn_segments` 打开单选列表（当前段 + 历史分段），选择历史分段后显示该分段的概述、人物、关系、地点和关键事实，隐藏追赶卡片并显示“返回当前段”。
- “添加检查点”要求当前段已追上 `book.durChapterIndex`。未追上时弹出“请先追赶已读章节”并提供“去追赶”；追赶进行中不允许添加；当前段尚无内容或已整理到更后面的章节时会分别提示，不在错误位置切分。

### 结构化记忆提示词与展示

`AiMemoryRepository` 的系统提示词要求模型在保持 JSON 增量输出的同时，优先保证记忆的可读性：

- `summary` 控制为 80～200 字、最多 3 句，按时间顺序写清起因、关键行动和结果，不逐句复述正文，不写“本章”“这一章”等元话语。
- 人物只列本章直接出场且对剧情有作用的人，或身份、状态、阵营、位置发生明确变化的人；只被提到但没有新信息的名字不单列。人物说明用一句话写清作用或变化，不重复身份、状态和别名。
- 人物关系只列本章明确发生、确认或改变的关系，关系类型使用 2～6 个字的稳定称谓；同一对人物、同一种关系不重复，不输出“两人认识”这类无信息量说明。
- 地点只列本章直接出现且对情节有作用的地点；`parent` 只在上级地点明确时填写。
- `keyFacts` 只写未被概述充分表达、今后值得记住的短事实，通常 0～4 条，不重复概述、人物简介或关系说明。
- 人名、地名和关系称谓保持前后一致，别名放进 `aliases`，关系端点和人物字段使用最常用的正式姓名。
- 没有变化的数据不要重复输出；没有内容的数组返回空数组，不为了凑数输出。`summary` 始终返回更新后的**当前分段**已读概述；提示词明确说明已有记忆只覆盖当前检查点分段内的已读章节，不得扩写成整本书的概述。

`AiMemoryFormatter` 负责记忆页的展示格式：

- 剧情概述保持单段；关键事实使用简单项目符号。
- 人物以“姓名、身份、别名、状态、势力、位置、简介”为顺序，每个非空字段单独一行。
- 人物关系显示为“人物甲 与 人物乙：关系类型”，并在下面单独列出“说明”和“状态”。
- 地点按“名称、类型、上级地点、说明”分行显示。

这样，页面上的结构化内容与模型输出规则保持同一方向：先给概览，再按人物、关系、地点查看细节，避免把多个字段塞进一个长括号里。

### 自由对话

1. 对话页可从右上角菜单或记忆页进入，按 `bookUrl` 加载 `ai_chat_messages`。
2. 用户发送消息时，先把用户消息写入数据库并刷新界面，再构造系统上下文：
   - 书名、作者、当前阅读章节和阅读进度；
   - 当前活动分段的结构化阅读记忆 JSON（并标明已整理到第几章；历史分段不会自动带入对话）；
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
- `AiChapterTextLoader.kt`：按章节直接读取摘要正文、跳过导航/空页并向下一章查找。
- `AiMemoryModels.kt`、`AiMemoryCodec.kt`、`AiMemoryMerger.kt`、`AiMemoryFormatter.kt`、`AiTextSanitizer.kt`：记忆结构、JSON、合并规则、展示格式和正文净化。
- `AiMemoryRepository.kt`：章节正文读取、增量整理、标记跳过、检查点创建和重置数据。
- `AiCatchupManager.kt`、`AiCatchupRunner.kt`、`AiCatchupWorker.kt`、`AiCatchupNotifications.kt`：WorkManager 追赶、断点状态、前台通知与条件更新。
- `AiContextBuilder.kt`、`AiChatRepository.kt`：对话上下文、历史裁剪和请求。
- `ui/ai/AiSettingsActivity.kt`、`AiResultDialog.kt`：第一阶段设置和结果对话框。
- `ui/ai/AiMemoryActivity.kt`、`RelationshipGraphView.kt`、`AiChatActivity.kt`：记忆页、关系图和对话页。
- `ui/ai/AiUiDialogs.kt`：未配置时的统一提示。
- `model/localBook/TxtTocSupport.kt`、`TextFile.kt`：TXT 等号包裹标题规则、旧目录缓存自动比较与修复。
- `data/entities/AiCache.kt`、`AiBookMemory.kt`、`AiCatchupState.kt`、`AiChatEntity.kt`、`AiMemoryCheckpoint.kt` 及对应 DAO。
- `AppDatabase.kt`：数据库版本 92 和 90→91→92 迁移声明。
- `ReadBookActivity.kt`、`ReadMenu.kt`、`res/menu/book_read.xml`、`res/layout/view_read_menu.xml`：阅读页右上角菜单和底栏 AI 入口。

## 缓存与数据管理

- 章节摘要和划词结果使用 `ai_cache`；键由书籍地址、章节序号、模型名称、正文或选中文字决定。
- 当前活动记忆、检查点/历史分段、追赶状态和对话分别有独立表；重置本书记忆时删除 `ai_book_memory`、`ai_memory_checkpoints`、`ai_catchup_state`、`ai_chat_messages` 中本书数据并取消任务，但不清除 `ai_cache`。
- 清空对话只删除本书对话。设置页的“清除 AI 缓存”只清除章节摘要和划词缓存。
- 对话历史不参与模型缓存；每次发送都重新构造已读上下文。
- AI 数据目前只保存在本机应用数据库，不进入上游 WebDAV/云备份导出。

## 成本与控制

- 每个需要整理的章节调用一次模型；开始追赶前显示将处理的章节数，用户确认后才入队。
- 跳过章节不调用模型。没有自动追赶：阅读到新章节后需要用户再次在记忆页确认。
- 单章记忆整理正文最多 18000 字；对话当前章节节选最多 6000 字。更长文本会被截断并在提示词中说明。
- 对话最多携带最近 12 条历史，每条最多 6000 字；连续同角色消息会合并，以减少无效轮次。
- 不内置 API Key，不提供共享模型额度。模型超时、HTTP 错误和 JSON 解析失败都会显示为错误，不自动无限重试。`AiClient.defaultHttpClient()` 的连接/读取/写入/整次调用超时分别为 20/300/120/600 秒；因思考强度字段被 400/422 拒绝时只做一次“去掉字段”的兼容重试。
- 当前没有流式输出。

## 隐私

- API Key 在 Android 6.0 及以上使用 Android Keystore 加密后存入应用私有 SharedPreferences。
- 不把请求正文、响应正文或 Authorization 请求头写入应用日志。
- 已移除上游原有的 Firebase Analytics 与 Firebase Performance 依赖。
- 用户选择的文字、当前章节、已读章节记忆和对话会发送到用户配置的模型服务。其他设备上的数据流不受本项目控制，用户需要自行确认服务条款、数据留存和计费规则。
- WorkManager 通知只显示书名和“正在整理已读章节”等任务信息；通知渠道默认重要性较低。

## 测试与验证

单元测试共 33 个，其中 AI 测试 24 个。本轮新增 3 个：协议层 `reasoning_effort` 字段、`AiClient` 请求体实际携带该字段、TXT 等号包裹标题的匹配与作者话排除。主要测试类：

- `AiProtocolTest`：请求体、思考强度、响应文本、服务错误、摘要 JSON、划词 JSON、缓存键。
- `AiTextChunkerTest`：短文本、长文本分段和分段上限。
- `AiClientTest`：本机一次性 HTTP 服务，覆盖 Authorization、请求体、思考强度、响应和 401 映射。
- `AiMemoryTest`：JSON 往返、非法/空更新、人物别名与首次章节、关系合并、未知关系端点补齐、概述保留、事实去重、HTML 清理、提示词要点的简洁性与范围、人物关系地点的分项排版。
- `AiContextBuilderTest`：已读上下文、当前章节省略标记、历史裁剪和连续用户消息合并。
- `TxtTocSupportTest`：`===第一章 …===`、`新篇/终篇/番外` 等标题能识别，作者话不会误匹配。

2026-12-20 在 Android 16（API 36）x86_64 模拟器中的实测：

- 从数据库 91 升级安装到 92，原有书籍、阅读进度、`ai_cache` 与已有记忆保留；新表 `ai_memory_checkpoints` 和 `ai_book_memory.startChapterIndex` 自动出现。
- 真实 TXT《深空彼岸》原先缓存错误规则、拆成 1616 章；升级后打开旧书自动重建为 1429 章，前几章标题为“前言、第一章 旧土、第二章 韶华易逝”。真实 EPUB《深空彼岸》从封面页执行摘要，模型回显标题“序”；从卷名空页执行摘要，回显标题“第一章 旧土”，不再提示章节为空。
- 模拟模型服务日志确认摘要请求的 `reasoningEffort` 为 `"none"`，结构化追赶请求为 `"low"`。
- 六章测试书：进度第 3 章追赶 1～3 章后创建检查点，界面显示当前段从第 4 章开始尚未整理；进度到第 6 章后仅追赶 4～6 章，再创建检查点，分段列表显示当前段第 7 章起、历史 4～6 章、历史 1～3 章；选择历史 1～3 章显示该段记忆并隐藏追赶卡片。数据库中当前段 `start=6, processed=5` 为空文档，历史范围为 0～2 与 3～5，记忆 JSON 独立。
- 阅读页底栏 AI 单击摘要、长按打开记忆页均通过测试，按钮描述和单击行为已更新。
- 此前阶段已验证的 AI 设置、连接测试、章节摘要缓存/重新生成、划词处理、记忆快速跳转、分项排版、人物关系图、对话上下文与持久化、暂停/继续/失败重试、WorkManager 前台通知继续保留。
- 模拟器运行时通过 `adb reverse` 连接本机模拟模型服务，未调用真实第三方模型。真实模型的输出质量和费用取决于用户配置的服务。

构建验证使用 JDK 17、Gradle 8.14.4、Android SDK 36。最终 APK 使用 Android Debug 证书，签名校验通过。

## 后续路线

1. 为记忆检索和长章节截断增加更细的分段/增量策略，降低单次请求的提示词长度。
2. 支持流式输出和更多模型协议，继续由用户自备配置。
3. 为在线书源正文获取失败提供更明确的手动重试与单章状态。
4. 增加记忆导出/备份能力，并评估与上游 WebDAV 备份的隔离方式。
