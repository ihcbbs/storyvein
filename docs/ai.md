# AI 阅读助手

## 目标与边界

AI 阅读助手在续卷（Story Continuum）的原生 Android 客户端内实现，不嵌入外部服务。模型请求由手机直接发往用户填写的 OpenAI Chat Completions 兼容接口。

当前版本包含：

- 章节摘要与长章节分段概括；总结窗口扩大到约 97% 屏宽、90% 屏高，正文区可滚动、可选择和复制。
- 划词“AI 解释”和“AI 总结”。
- 按书保存的结构化阅读记忆（schemaVersion 2）：本段概述、跨章节整合的剧情阶段（arcs）、逐章事件证据、线索与悬念、人物、人物关系、地点；旧版无顺序事实只读降级为“早期补充事实”。
- 按已读进度整理的并行 AI 追赶任务（每批最多 4 章并发生成增量，按章号顺序合并），支持暂停、继续、失败重试和跳过无正文章节。
- 人物关系图谱和文字关系列表。
- 多轮自由对话；对话按书保存在本机。
- 阅读菜单底栏的 AI 快捷入口：点按总结本章，长按打开结构化记忆；自由对话从右上角菜单和记忆页进入。
- 记忆页顶部固定的快速跳转目录（进度、概述、脉络、人物、关系、地点、悬念），以及按字段分行、按章节组织的展示格式。
- 阅读检查点：把当前段冻结为历史分段，之后只整理最后一个检查点到当前位置的内容。
- 当前段重新生成与历史检查点删除：重新生成会清空当前段并按原处理章节范围重跑章节分析与剧情阶段梳理；删除检查点只删除选中的历史分段，两者都有不可撤销确认。若起点没有对应检查点，重新生成会自动扩展为从上一个有效分段之后或第 1 章补齐。
- 章节摘要和划词总结使用 `reasoning_effort: "none"`，结构化记忆追赶使用 `"low"`；兼容服务拒绝该字段时自动去掉重试。
- 读取 TXT/EPUB 正文时跳过封面、目录、卷名等空页，并从真实章节读取摘要所需正文；本地 TXT 支持 `===第一章 …===` 等包裹标题的兜底规则。

所有自动整理和对话上下文都只涉及已读范围：AI 追赶的目标章是当前阅读章节，对话包含结构化记忆、当前已读章节节选和最近对话。应用不会主动把阅读进度之后的章节发给模型。模型输出可能错误或遗漏，记忆和回答都应视为辅助信息，不是原文。

## 数据库与数据模型

数据库版本为 92。`AppDatabase` 声明 `AutoMigration(from = 90, to = 91)` 和 `AutoMigration(from = 91, to = 92)`，并提交了 `app/schemas/io.legado.app.data.AppDatabase/91.json`、`92.json`。升级安装保留已有书籍、阅读进度、`ai_cache` 和已有记忆数据。数据库 91 引入三张 AI 表：

- `ai_book_memory`（`AiBookMemory`）：每本书一行，保存当前活动分段的 `memoryJson`、`startChapterIndex`（92 新增，默认 0）、`processedChapterIndex`、`processedChapterTitle`、`updatedAt`、`model`。
- `ai_catchup_state`（`AiCatchupState`）：每本书一行，保存 `runId`、`status`（`idle/running/paused/completed/failed`）、起止章节、下一个待处理章节、完成数、总数、跳过数、`lastError`、`updatedAt`。
- `ai_chat_messages`（`AiChatEntity`）：按 `bookUrl` 索引的对话消息，包含 `role`、`content`、`createdAt`。

数据库 92 新增 `ai_memory_checkpoints`（`AiMemoryCheckpoint`），每一行是已冻结的历史分段：`id`、`bookUrl`、`startChapterIndex`、`endChapterIndex`、`endChapterTitle`、`memoryJson`、`createdAt`、`model`。`AiMemoryCheckpointDao` 按 `bookUrl` 读取，按结束章节倒序返回；`resetMemoryAndChat` 会删除本书的检查点。

`memoryJson` 对应 `AiMemoryDocument`（`schemaVersion` 为 1 时视为旧数据，2 为新结构）：

```text
schemaVersion
summary
events[]: chapterIndex, order, title, description, cause, result,
          characters[], location, importance(1-3)
questions[]: id, question, description, status(open/resolved),
             openedChapter, lastChapter, resolvedChapter, characters[]
arcs[]: title, startChapter, endChapter, summary, keyTurn, characters[]
characters[]: name, aliases[], role, status, faction, location, description,
              firstChapter, lastChapter
relationships[]: from, to, type, description, status, firstChapter, lastChapter
locations[]: name, kind, parent, description, firstChapter, lastChapter
keyFacts[]   // v1 遗留，只读保留，不再由新提示词追加
```

### 记忆编解码与合并

- `AiMemoryCodec` 用 Gson 解析模型 JSON，也接受少量常见字段别名（如关系端点的 `source/target`、`keyFacts/keyPoints`），并对字符串长度做上限控制。旧 JSON 没有 `schemaVersion` 时按 1 处理；新数据写出 `schemaVersion=2`、events 与 questions。存储前用同一编解码器生成稳定的 JSON；关系端点缺失时直接丢弃对应条目。
- 新追赶使用 `AiMemoryCodec.parseChapterPatch(raw)`：JSON 必须至少包含 `events`、`characters`、`relationships`、`locations`、`questions` 之一，数组可以为空；它忽略模型误输出的 summary、keyFacts、firstChapter 和 lastChapter。旧的 `parseModelPatch` 保留用于兼容测试和旧格式解析。
- `AiMemoryMerger.merge(current, patch, chapterIndex)`：
  - 事件以当前章号覆盖 `chapterIndex`，`order` 取该章 `events` 数组的下标；用“章号 + 标题 + 描述”去重，按 `(chapterIndex, order)` 升序排序；最多保留 2000 条，超过时优先保留高重要度事件和最近事件。214 章（每章最多 4 条）不会在整理前被裁掉。
  - 线索与悬念优先按 id 匹配，再按规范化的 question 文本匹配；已回收的问题不会因后续模型误判重新打开；新问题在缺少 id 时生成 `q<章号>-<序号>`，记录 `openedChapter`、`lastChapter` 和 `resolvedChapter`。
  - `arcs` 是经过模型整合的连续剧情部分，章节增量不修改它；普通章节合并会原样保留已有阶段和 `synthesisCoveredThrough`，等待整段梳理或“梳理已有事件”继续追加。
- `AiMemoryCodec.parseArcSynthesis(raw)` 解析“记忆编辑”模型返回的 `{"summary":...,"arcs":[...]}`。模型按第几章填写 `startChapter` 和 `endChapter`，解析后统一减 1 转成与其它记忆字段一致的 0 基 `chapterIndex`；存储 JSON 里的 `arcs` 也使用 0 基。`AiMemoryFormatter.formatArcs` 只展示经过整合的阶段，不把内部 `events` 当主列表。
- `AiMemoryRepository.synthesizeMemory` 不再用 `arcs.max(endChapter)` 推断覆盖进度。`AiMemoryDocument.synthesisCoveredThrough` 是“已完整写入剧情部分的最高章号”，只有当前部分成功写回后才推进。每部分由 `planNextSynthesisPart` 从进度下一章开始规划：最多 30 章，或按 `BookChapter.wordCount` 累加达到约 100000 字时提前结束（先到者截断；缺少字数时仍按 30 章）。每次只把一个连续部分、旧概述、最近 3 个部分交给 `SEGMENT_INTEGRATION_SYSTEM_PROMPT`，模型只输出一个阶段；`normalizePartArc` 会忽略模型缩窄或拆分的章号范围，把范围固定为该部分起止章，并综合标题、摘要、关键转折和人物。成功后写回 `arcs/summary/synthesisCoveredThrough`，再进入下一部分，最多循环 100 部分；没有事件的章节也写入“本部分无新增事件”的占位阶段并推进覆盖进度。旧版没有 `synthesisCoveredThrough` 的文档会清除可能缺漏的旧 `arcs`，从当前段最早事件章开始重建；旧阶段因此可能重新调用模型，但章节模型不重跑。
  - 人物按姓名和别名匹配，保留已有 `firstChapter`，把 `lastChapter` 推进到当前章；合并别名；空字段不覆盖旧值。
  - 人物关系按无序端点对 + 关系类型去重，同一对人物可以保留不同类型的关系；关系端点找不到人物时补充只有姓名和章节的占位人物。
  - 地点按名称合并；旧 `keyFacts` 只保留已有内容，不再接收新条目；章节增量不携带 summary，因此合并时保留旧的本段概述，等整段追赶结束再统一刷新。
  - 所有文本字段都有长度上限，避免记忆无限增长。

## 数据流

### 章节摘要与划词（第一阶段）

1. `AiSettingsActivity` 读取或保存模型配置。
2. 阅读器把当前章节或选中文字传给 `AiResultDialog`。
3. `AiRepository` 生成缓存键；命中时直接读取 Room 的 `ai_cache`。
4. 未命中时 `AiClient` 向完整接口地址发送 `POST` 请求，请求体包含 `model`、`messages` 和 `stream=false`；章节总结和划词总结额外发送 `reasoning_effort:"none"`，结构化追赶发送 `"low"`，其余请求不发送该字段。
5. `AiProtocol` 提取文本、解析章节摘要 JSON 或错误信息。
6. 成功结果写入 `ai_cache` 并显示。

`AiResultDialog.onStart` 按任务类型设置窗口：章节总结为 `setLayout(0.97f, 0.9f)`，划词为 `setLayout(0.97f, 0.72f)`；`dialog_ai_result.xml` 根布局 `match_parent`，中间 `ScrollView` 使用 `layout_height=0dp + layout_weight=1`，因此正文区域占满窗口剩余高度，而底部“复制、重新生成、关闭”始终固定可见。模拟器实测章节总结的 ScrollView 高度从旧的固定约 220dp（约 577px）增加到约 1055px。

### 章节正文读取、EPUB 与 TXT 兼容

- `ReadBookActivity.showAiChapterSummary()` 不再要求 `ReadBook.curTextChapter.getContent()` 非空。`AiChapterTextLoader.findReadableChapter(bookUrl, startIndex)` 会按章节序号读取 `BookHelp` 正文（在线书无缓存时回退 `WebBook`），再用 `ContentProcessor` 取出不含标题的展示文本。
- `AiMemoryRepository.loadChapterText` 会拒绝空白、只有图片、正文与章节标题完全相同的卷名页，以及标题为 `cover`、`目录`、`contents`、`版权` 等导航页的章节。当前页不可读时，摘要流程向后最多扫描 20 章，找到最近的可读章节后提示“已改为总结《…》”；因此 EPUB 封面页会落到《序》，卷名空页会落到《第一章 旧土》。
- `TxtTocSupport.wrappedChapterRule` 是 `===第一章 旧土===`、`===新篇 第1章 …===`、`===终篇 73章 …===`、`===番外…===` 一类标题的兜底规则，匹配 `===` 包裹的标题并排除“感谢大家”“请假”等作者话；替换脚本会去掉首尾 `=` 与空白。
- `TextFile.getTocRule` 把兜底规则放在候选规则列表最前。旧书已缓存的 `tocUrl` 若明显不如兜底规则，`TextFile.upgradeCachedWrappedToc` 会在刷新目录时替换；`ReadBookViewModel` 还会通过 `TextFile.shouldRefreshCachedToc` 在打开本地 TXT 时做一次轻量比较并自动重建，旧书不需要手动删除。
- `AiResultDialog.currentChapterText()` 只在当前 `TextChapter` 正好是目标章节且内容非空时复用它，否则按 `bookUrl + chapterIndex` 走上述直接读取，因此自动跳过的目标章节也能加载。
- 单章总结的前后章切换由 `AiResultDialog` 自身维护 `currentChapterIndex/currentChapterTitle`。进入窗口时读取本书章节目录，章节目录就绪且当前不在加载时，只有存在前一章才启用“上一章”，只有存在后一章才启用“下一章”；首末章或加载期间按钮禁用。点击“下一章”调用 `AiChapterTextLoader.findReadableChapter(bookUrl, current + 1)`，点击“上一章”调用新增的 `findPreviousReadableChapter(bookUrl, current - 1)`，两者都向后或向前最多扫描 20 章并跳过卷名、空正文；找到目标后更新标题、`arguments` 中的章号和章标题，再调用 `load(force=false)`，已有缓存直接显示，没有缓存时按目标章生成摘要。窗口正文每次加载前回到顶部。`AiResultDialog` 还通过 `AiChapterNavigationHost.onAiSummaryChapterChanged(target.index)` 通知宿主；`ReadBookActivity` 实现该接口，并在章号不同的时候调用 `viewModel.openChapter(chapterIndex)`，所以阅读正文、阅读进度与总结同时跳到同一章。划词解释和划词总结任务不显示这组按钮。

### 阅读页 AI 入口与记忆页快速跳转

- 阅读菜单底栏由 `view_read_menu.xml` 和 `ReadMenu.kt` 驱动，现在与目录、听书、界面、设置并列显示“AI”按钮。
- 单点底栏 AI 调用 `ReadMenu.CallBack.showAiChapterSummary()`，执行与右上角“AI 总结本章”相同的 `ReadBookActivity.showAiChapterSummary()`；长按调用 `openAiMemory()`，打开当前书的 `AiMemoryActivity`。底栏按钮的 `contentDescription` 为“AI 总结本章。长按打开结构化阅读记忆”。
- 原有的阅读页右上角“AI 总结本章”“AI 阅读记忆”“和 AI 聊这本书”继续保留；自由对话从右上角和记忆页进入，底栏单击不再直接打开记忆页。
- 记忆页标题下方放置 `HorizontalScrollView`，包含“进度、概述、脉络、人物、关系、地点、悬念”七个固定按钮。点击按钮时，根据目标标题在滚动内容中的位置调用 `smoothScrollTo`，并扣除 8dp 的呼吸空间；旧的“事实”主区块被降级到页尾，不再占据导航入口。

### AI 追赶

1. 长按阅读菜单底栏“AI”或从右上角菜单选择“AI 阅读记忆”打开 `AiMemoryActivity`。开始追赶前先确认模型已配置。
2. 用户确认后，`AiCatchupManager.start` 读取本书、章节目录和已有记忆。起点是 `processedChapterIndex + 1`，目标是 `book.durChapterIndex` 限制在目录最后一项之内；两者之间的章节数显示在确认对话框中。
3. 状态先写入 `ai_catchup_state`（`runId` 为本次启动时间），再用 `WorkManager` 的唯一工作名 `legado-ai-catchup-<hash(bookUrl)>` 入队 `AiCatchupWorker`。已有同书任务会被替换，旧 worker 的 `runId` 不再匹配，不能覆盖新状态。
4. Worker 尝试用 `setForeground` 显示“AI 追赶”通知，然后执行 `AiCatchupRunner.run`。应用清单为 WorkManager 的 `SystemForegroundService` 声明了 `dataSync` 前台服务类型，适配 Android 14+。
5. Runner 按批次生成、按章序提交：
   - 每批最多 `BATCH_SIZE = 4` 章。批次开始时读取一次 `memoryJson` 作为所有章节共享的记忆快照；每章在 `Dispatchers.IO` 的独立协程中并发读取正文并调用 `AiMemoryRepository.generateChapterPatch`，彼此不读写数据库。
   - 正文读取仍用 `loadChapterText`：先 `BookHelp.getContent`，在线书无缓存时再用 `WebBook.getContentAwait` 并保存；卷名、空白和取不到正文的章节记为 Skipped，不计模型调用。
   - 可用章节的输入是“记忆快照 + 本章正文”；正文最多 18000 字，超过时明确说明只提供开头部分。模型输出只包含 `events/characters/relationships/locations/questions` 增量，调用 `reasoning_effort="low"`。
   - 等本批所有结果返回后，Runner 再检查 `runId` 和 `status=running`，然后在主流程里按章号升序处理：成功章调用 `applyChapterPatch`（重新读取当前 `memoryJson` → `AiMemoryMerger.merge` → 写回），跳过章调用 `markChapterProcessed`，每章完成后按 `runId + status=running` 条件更新进度和 `skippedChapters`。
   - 合并按章节顺序进行，因此模型的返回先后不会改变时间线、人物当前状态或问题回收；同一批共享旧快照，跨批次会看到前一批已合并的结果。某章失败时，它之前的成功章已经按序写入，失败章和后面的结果留待重试；暂停或换 runId 时不再写入剩余批次结果。
6. 全部章节处理完后，如果本次至少成功合并过一章，调用 `AiMemoryRepository.synthesizeMemory`：从 `synthesisCoveredThrough + 1` 开始，每部分最多 30 章或约 100000 字，把该部分事件交给“记忆编辑”提示词生成恰好 1 个完整覆盖该部分的剧情阶段和新的本段概述。它调用 `reasoning_effort="low"`；每部分成功后立即写回并推进覆盖进度，仍有未覆盖章节则继续下一部分。模型只返回阶段内容时，应用固定其起止章为当前部分范围；返回空内容才停止该部分。中断时已经写入的部分保留，下次从覆盖进度之后继续，不会因为旧 `arcs` 的最大章号或模型跳章而遗漏。该步骤不改 `processedChapterIndex`；失败时不会丢掉已合并的逐章事件，只在 `lastError` 记录“剧情梳理暂未完成”，之后可在记忆页点“梳理已有事件”继续。
7. 随后状态变为 `completed`，并显示“已追上当前进度”。模型/网络错误会保存为 `failed` 和 `lastError`，从失败章节继续；取消或暂停时状态变为 `paused`，已经完成的章节不会重做。
8. 用户在记忆页点“暂停追赶”会立即写入 `paused` 并取消该唯一工作。再次继续会从 `processedChapterIndex + 1` 重新入队；开始前仍会显示剩余章节数。

`AiCatchupManager` 没有为任务添加网络约束。模拟器中网络显示“已连接但未验证”时，WorkManager 的网络约束会把任务一直挂起；当前实现直接执行任务，由实际请求失败来呈现错误并允许重试。

### 阅读检查点分段

- `ai_book_memory` 中的 `memoryJson` 表示**当前活动分段**，从 `startChapterIndex` 开始。`ai_memory_checkpoints` 中的每一行是一个冻结的历史分段，范围 `[startChapterIndex, endChapterIndex]`，保存创建当时的 `memoryJson`。
- `AiMemoryRepository.createCheckpoint(book, active, chapter)` 先校验 `active.processedChapterIndex == chapter.index` 且当前段至少处理过一章，然后在 `appDb.withTransaction` 中原子完成：插入历史分段（`endChapterIndex = chapter.index`）、把当前记忆 JSON 重置为空文档、`startChapterIndex = chapter.index + 1`、`processedChapterIndex = chapter.index`、清空 `processedChapterTitle`，并删除本书 `ai_catchup_state`。
- 因此检查点之后的活动分段从“检查点的下一章”开始；之后的追赶仍走同一 `processedChapterIndex + 1` 逻辑，只把新增章节并入当前分段，不会读写旧分段。历史分段不再重新分析。
- 记忆页的 `tv_segment_scope` 显示“当前段：第 X 章至第 Y 章”“当前段：从第 X 章开始，尚未整理”或“历史分段：第 X 章至第 Y 章”；`btn_segments` 打开单选列表（当前段 + 历史分段），选择历史分段后显示该分段的概述、剧情阶段、人物、关系、地点和悬念，隐藏追赶卡片并显示“返回当前段”。
- “添加检查点”要求当前段已追上 `book.durChapterIndex`。未追上时弹出“请先追赶已读章节”并提供“去追赶”；追赶进行中不允许添加；当前段尚无内容或已整理到更后面的章节时会分别提示，不在错误位置切分。
- 当前段底部“重新生成”仅在存在已整理章节且当前没有追赶任务时可用。`AiCatchupManager.regenerate` 读取当前段的 `startChapterIndex` 和原来的 `processedChapterIndex` 作为重跑范围，先把当前 `memoryJson` 重置为空文档、把 `processedChapterIndex` 设为 `startChapterIndex - 1`，再以新的 `runId` 写入 running 状态并复用同一个 WorkManager 唯一任务。它不会删除或改写任何 `ai_memory_checkpoints` 行。重跑完成后仍按并行章节增量、按章号合并、剧情阶段梳理的流程生成新的当前段结果；若失败，状态进入 `failed`，可以重试。
- 查看历史分段时显示“删除检查点”。`AiMemoryCheckpointDao.deleteById` 只删除这一行，随后清空选中状态并回到当前段；当前段的 `memoryJson`、进度和追赶状态不受影响，后续检查点的范围与 id 也不变。删除操作需要确认，确认文案明确说明删除的章节范围和不可撤销。
- 起点一致性检查：`AiCatchupManager.effectiveSegmentStart` 要求当前段 `startChapterIndex` 大于 0 时存在一个 `endChapterIndex == startChapterIndex - 1` 的检查点；找不到说明是孤立边界（旧数据或删除边界检查点造成），此时取比 `startChapterIndex` 小的最大检查点结束章再加 1，没有这样的检查点就取 0。记忆页显示“未找到衔接的检查点，记忆可能不完整”的警告；“重新生成”用这个有效起点清空并重建，完成后写回修正后的 `startChapterIndex`。`AiCatchupManager.start` 在孤立边界未修复前拒绝继续追加以免扩大缺口；`resolveEffectiveStart` 有单元测试覆盖无检查点、合法边界和删除后的更早边界三种情况。

### 结构化记忆提示词与展示

`AiMemoryRepository` 现在使用两套提示词。`MEMORY_SYSTEM_PROMPT` 只生成单章增量：

- `events` 按正文发生顺序输出 0～4 条推动剧情的事件；`title` 6～20 字，`description` 30～90 字且必须有明确主语和动作，`cause`/`result` 只在正文明确给出时填写，`characters` 和 `location` 给出关联，`importance` 取 1～3（1 一般推进、2 关键转折、3 核心揭示或高潮）。
- `characters` 只写身份、状态、阵营、位置或处境发生明确变化的人物，或首次出场且重要的人物；`description` 写本章做了什么，不写静态简历。
- `relationships` 只写新建、确认、改变或结束的关系，使用 2～6 字关系称谓；`locations` 只写本章直接出现且有用的地点。应用用别名表、首尾章节和关系端点补齐维持连续。
- `questions` 记录明确留下的疑问、目标或伏笔，或已有问题的进展/回收；已有问题在快照中带 id，关闭时沿用 id 并输出 `status="resolved"`；新问题 id 留空，由应用生成稳定 id。没有变化可返回空数组，不制造悬念。
- 明确禁止输出全局 summary、keyFacts、schemaVersion、firstChapter 和 lastChapter，避免每章重写全局长文；同时禁止把同一件事拆成多条事件。

`SEGMENT_INTEGRATION_SYSTEM_PROMPT` 是第二层“记忆编辑”：输入旧概述、最近 3 个已完成的剧情部分和当前部分的事件，输出一个 JSON，其中 `summary` 是综合概述，`arcs` 必须恰好包含 1 个完整覆盖当前部分的剧情阶段。提示词明确要求不要把事件按章复述或简单拼接，而是把本部分事件按目标、因果、冲突和人物关系整合成一个有主题的叙述；`title` 要是主题性标题，`summary` 用 90～240 字，并给出 `keyTurn` 与 `characters`。输出只使用提供的材料，不编造因果；应用会强制固定阶段起止章并校验非空。

`AiMemoryFormatter` 负责把有结构的数据排成读者可以顺着看的内容：

- 本段概述保持单段；剧情梳理标题注明“每部分最多 30 章或约 10 万字”，显示 `arcs` 时按 `startChapter` 排序，每条以“第 N 部分｜标题”开头并显示覆盖章段、综合摘要、关键转折和涉及人物。逐章 `events` 不再作为主界面列表显示。只要 `synthesisCoveredThrough` 小于当前已处理章号或仍有事件超过覆盖进度，页面就显示“已收集 N 条章节事件，等待按连续部分梳理”和“梳理已有事件”按钮；旧版只有 arcs 没有覆盖标记的文档也按待重建处理。历史检查点保留旧阶段展示用于阅读，不在历史视图内重建。
- 线索与悬念按“未解在前、已解在后”和章节顺序展示，显示提出章节、最近更新/回收章节、状态、说明和相关人物。
- 人物以“姓名、身份、别名、状态、势力、位置、简介、涉及章节”为顺序，并按首次出现章节排序；人物关系与地点同样显示首尾章节。
- 旧 `keyFacts` 只在存在时显示，标题为“早期补充事实（旧版记录）”，放在页尾，不再作为新的主信息区。

并行生成的提示词还明确：记忆快照是本批处理开始前的版本，可能不包含同批次其他章节；模型只输出本章增量。应用按章号串行合并，确保事件证据和最终状态可复现，再由 `arcs` 阶段层把事件整合成读者能顺读的主线。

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
- `AiMemoryModels.kt`、`AiMemoryCodec.kt`、`AiMemoryMerger.kt`、`AiMemoryFormatter.kt`、`AiTextSanitizer.kt`：schemaVersion 2 记忆结构、事件与悬念编解码、排序合并、展示格式和正文净化。
- `AiMemoryRepository.kt`：章节正文读取、并行章节增量生成、按章应用补丁、按块跨章节剧情阶段梳理、标记跳过、检查点创建和重置数据。
- `AiCatchupManager.kt`、`AiCatchupRunner.kt`、`AiCatchupWorker.kt`、`AiCatchupNotifications.kt`：WorkManager 追赶、4 章一批并行生成/串行合并、断点状态、前台通知与条件更新。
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

- 每个需要整理的章节调用一次模型生成章节增量；整段结束后，每部分最多 30 章或约 100000 字调用一次“记忆编辑”，直到覆盖到 `processedChapterIndex`，最多 100 部分。开始追赶前显示将处理的章节数，用户确认后才入队。
- “重新生成”不是只重排版：它会清空当前段并按原有已处理章节范围重新调用每章模型和剧情阶段梳理，费用按同样的章节数重新产生；“删除检查点”不调用模型，只删除本机历史分段行。
- 每批最多 4 章同时生成增量（共享批次开始前的记忆快照），再按章号顺序合并。并发降低的是等待时间，不保证服务端费用降低；服务端限流时单章失败会保留此前成功章节并可重试。
- 跳过章节不调用模型。没有自动追赶：阅读到新章节后需要用户再次在记忆页确认。
- 单章记忆整理正文最多 18000 字；提示词快照只带最近 24 条事件、40 个人物/关系/地点、20 个未解问题和 20 条旧事实；对话当前章节节选最多 6000 字。更长文本会被截断并在提示词中说明。
- 每段最多保留 2000 条事件、40 条未解问题和 20 条已解问题；事件超限时优先保留重要度高的事件和最近事件。完整旧事实只在 `keyFacts` 遗留区保留，不再由新模型追加。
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

单元测试共 39 个，其中 AI 测试 30 个。本轮新增 2 个 AI 测试：30 章或 10 万字的部分规划、章数上限与字数边界（含恰好 10 万字）、把有缺口的阶段强制归一为完整部分、覆盖进度序列化与合并保留；提示词和阶段排版断言同步更新。此前还覆盖孤立起点判定、剧情阶段章号转换与格式化。主要测试类：

- `AiProtocolTest`：请求体、思考强度、响应文本、服务错误、摘要 JSON、划词 JSON、缓存键。
- `AiTextChunkerTest`：短文本、长文本分段和分段上限。
- `AiClientTest`：本机一次性 HTTP 服务，覆盖 Authorization、请求体、思考强度、响应和 401 映射。
- `AiMemoryTest`：schemaVersion 2 的 events/questions/arcs/覆盖进度 JSON 往返、章节增量解析与空字段拒绝、事件按章节和章内顺序合并、问题按 id/文本更新并在后续章回收、arcs 从 1 基章号转 0 基、30 章与 10 万字部分规划、章节字数字符串解析、阶段范围强制覆盖、覆盖进度跨合并保留、剧情阶段排版、孤立段起点判定、人物别名与首尾章节、关系合并、未知关系端点补齐、旧格式概述/facts 兼容、新提示词约束、时间线分组、悬念未解优先和分项排版。
- `AiContextBuilderTest`：已读上下文、当前章节省略标记、历史裁剪和连续用户消息合并。
- `TxtTocSupportTest`：`===第一章 …===`、`新篇/终篇/番外` 等标题能识别，作者话不会误匹配。

2026-12-20 在 Android 16（API 36）x86_64 模拟器中的实测：

- 从数据库 91 升级安装到 92，原有书籍、阅读进度、`ai_cache` 与已有记忆保留；新表 `ai_memory_checkpoints` 和 `ai_book_memory.startChapterIndex` 自动出现。
- 真实 TXT《深空彼岸》原先缓存错误规则、拆成 1616 章；升级后打开旧书自动重建为 1429 章，前几章标题为“前言、第一章 旧土、第二章 韶华易逝”。真实 EPUB《深空彼岸》从封面页执行摘要，模型回显标题“序”；从卷名空页执行摘要，回显标题“第一章 旧土”，不再提示章节为空。
- 模拟模型服务日志确认摘要请求的 `reasoningEffort` 为 `"none"`，章节结构与跨章节剧情阶段梳理请求为 `"low"`。
- 六章测试书：进度第 3 章追赶 1～3 章后创建检查点，界面显示当前段从第 4 章开始尚未整理；进度到第 6 章后仅追赶 4～6 章，再创建检查点，分段列表显示当前段第 7 章起、历史 4～6 章、历史 1～3 章；选择历史 1～3 章显示该段记忆并隐藏追赶卡片。数据库中当前段 `start=6, processed=5` 为空文档，历史范围为 0～2 与 3～5，记忆 JSON 独立。
- 阅读页底栏 AI 单击摘要、长按打开记忆页均通过测试，按钮描述和单击行为已更新。
- 总结窗口在 1080×1920 模拟器上宽约 97% 屏宽、高约 90% 屏高，结果 ScrollView 边界为约 1055px 高（旧固定区域约 577px）；窗口内标题、正文、复制、重新生成、关闭都可见，正文可滚动。
- 八章测试书 + 模拟模型每次延迟 600ms：第 1～4 章请求在约 6ms 内同时到达，第 5～8 章在约 4ms 内同时到达，然后才发出 1 次本段汇总请求；从确认到 `completed|8|8` 实测 2.48 秒（若逐章串行至少约 5.4 秒）。第六阶段保持相同批次时序，并新增 1 次 `reasoningEffort:"low"` 的“记忆编辑”请求。
- 并行测试书最终记忆：12 条事件按 `chapterIndex` 排序为 `0,1,1,2,3,3,4,5,5,6,7,7`；“谁拿走了钟面？”第 2 章提出并在第 4 章回收，“钟面藏在何处？”第 6 章提出并在第 8 章回收；林舟最后状态为“调查进度8”，顾言最终别名为“沈明远”、关系状态为“合作阶段8”。新数据 `keyFacts` 为空，`schemaVersion=2`。
- 第六阶段八章追赶：12 条章节事件自动被梳理为 2 个剧情阶段，第 1–4 章“匿名信与旧钟楼调查”和第 5–8 章“钟面线索与合作推进”各有综合摘要、关键转折和涉及人物；顶部“本段概述”变为综合叙述且不出现按章罗列。验证旧式记忆时保留 12 条事件而移除 `arcs`，页面显示“已收集 12 条章节事件，等待跨章节梳理”和“梳理已有事件”；点击后只发出 1 次记忆编辑请求即重新得到 2 个阶段，无需重跑章节模型。
- 新结构检查点回归通过：八章完成后创建检查点，当前段从第 9 章开始尚未整理，历史第 1～8 章仍展示完整概述、剧情阶段和悬念；旧版 v1 记忆不崩溃，剧情梳理显示空状态，旧事实只出现在“早期补充事实（旧版记录）”。
- 重新生成：八章记忆页确认框明确显示第 1 章至第 8 章和“历史检查点不会改变”；确认后产生新 `runId`，发出 8 次章节结构化请求和 1 次剧情阶段梳理请求，约 1.33 秒回到 `completed|8|8`，当前段概述与两个剧情阶段恢复。让当前段存在检查点后再次重新生成，检查点行的范围和内容保持不变。
- 删除检查点：选择历史分段后出现“删除检查点”按钮与不可撤销确认框；确认后数据库检查点行数从 1 变成 0，界面回到当前段并显示“分段（1）”；当前段的 `start=0, processed=7`、章节范围和 `memoryJson` 长度均未改变。
- 孤立起点复现与修复：把测试书设为 `startChapterIndex=4, processedChapterIndex=7` 且删除全部检查点（等价于用户的“当前段第 208～214 章、没有检查点”），修复版记忆页显示“未找到衔接的检查点，记忆可能不完整”；点击“重新生成”时确认框明确变为“第 1 章至第 8 章”，完成后数据库 `start=0, processed=7`，状态 `completed|0|7|8|8`，当前段恢复第 1 章至第 8 章。
- 连续部分与缺口修复：给八章测试书临时设置每章 4 万字（测试用，使 8 章切成每部分 2 章、共 4 部分），并使用缺少 `synthesisCoveredThrough` 且旧 `arcs` 只有第 1～2 章、第 7～8 章的有缺口 JSON。页面显示“梳理已有事件”；点击后共发 4 次“记忆编辑”请求，得到 `0-1, 2-3, 4-5, 6-7` 四个连续部分，`synthesisCoveredThrough=7`，旧缺漏阶段被替换。
- 中断恢复：把上述记忆改为只保留第 1 部分并把 `synthesisCoveredThrough=1`，模拟“第一部分已保存后中断”。页面仍显示“梳理已有事件”；再次点击只发 3 次“记忆编辑”请求（第 3～8 章），重新得到 4 个连续部分，覆盖进度回到 7。两次操作都没有重跑章节模型。
- 单章总结前后章联动（1080×1920 模拟器）：第 8 章打开总结时副标题为“第8章 旧书铺·8”，“下一章”禁用、“上一章”可用；点击“上一章”后总结切到第 7 章，数据库 `books.durChapterIndex` 从 7 变成 6，关闭总结后阅读正文显示第 7 章。重新在第 7 章打开总结并点击“下一章”，总结、正文和数据库进度一起回到第 8 章。连续点到第 1 章“前言”时“上一章”禁用；点击“下一章”切到第 2 章并命中缓存。
- 此前阶段已验证的 AI 设置、连接测试、章节摘要缓存/重新生成、划词处理、记忆快速跳转、分项排版、人物关系图、对话上下文与持久化、暂停/继续/失败重试、WorkManager 前台通知继续保留。
- 模拟器运行时通过 `adb reverse` 连接本机模拟模型服务，未调用真实第三方模型。真实模型的输出质量和费用取决于用户配置的服务。

构建验证使用 JDK 17、Gradle 8.14.4、Android SDK 36。最终 APK 使用 Android Debug 证书，签名校验通过。

## 后续路线

1. 为剧情阶段补上关键事件 id 回溯，支持点击阶段展开对应事件证据，并对旧版 keyFacts 做按需归类迁移。
2. 支持流式输出和更多模型协议，继续由用户自备配置。
3. 为在线书源正文获取失败提供更明确的手动重试与单章状态。
4. 增加记忆导出/备份能力，并评估与上游 WebDAV 备份的隔离方式。
