package io.legado.app.ai

data class AiMemoryDocument(
    val schemaVersion: Int = 2,
    val summary: String = "",
    val events: List<AiMemoryEvent> = emptyList(),
    val questions: List<AiMemoryQuestion> = emptyList(),
    val arcs: List<AiMemoryArc> = emptyList(),
    /**
     * 已经完整梳理成剧情部分的最高章号（0 基）。
     * -1 表示还没有可用的连续覆盖；旧版只有 arcs、没有该字段的文档也按 -1 处理并重建。
     */
    val synthesisCoveredThrough: Int = -1,
    val characters: List<AiMemoryCharacter> = emptyList(),
    val relationships: List<AiMemoryRelationship> = emptyList(),
    val locations: List<AiMemoryLocation> = emptyList(),
    /** 旧版 v1 的无序补充事实，只读保留，不再让模型继续追加。 */
    val keyFacts: List<String> = emptyList()
)

data class AiMemoryEvent(
    val chapterIndex: Int = -1,
    val order: Int = 0,
    val title: String = "",
    val description: String = "",
    val cause: String = "",
    val result: String = "",
    val characters: List<String> = emptyList(),
    val location: String = "",
    val importance: Int = 2
)

data class AiMemoryQuestion(
    val id: String = "",
    val question: String = "",
    val description: String = "",
    val status: String = "open",
    val openedChapter: Int = -1,
    val lastChapter: Int = -1,
    val resolvedChapter: Int = -1,
    val characters: List<String> = emptyList()
)

object AiMemoryQuestionStatus {
    const val OPEN = "open"
    const val RESOLVED = "resolved"
}

/**
 * 跨章节整合后的剧情阶段。events 是逐章证据，arcs 才是读者看到的主线梳理。
 */
data class AiMemoryArc(
    val title: String = "",
    val startChapter: Int = -1,
    val endChapter: Int = -1,
    val summary: String = "",
    val keyTurn: String = "",
    val characters: List<String> = emptyList()
)

data class AiMemoryCharacter(
    val name: String = "",
    val aliases: List<String> = emptyList(),
    val role: String = "",
    val status: String = "",
    val faction: String = "",
    val location: String = "",
    val description: String = "",
    val firstChapter: Int = -1,
    val lastChapter: Int = -1
)

data class AiMemoryRelationship(
    val from: String = "",
    val to: String = "",
    val type: String = "",
    val description: String = "",
    val status: String = "",
    val firstChapter: Int = -1,
    val lastChapter: Int = -1
)

data class AiMemoryLocation(
    val name: String = "",
    val kind: String = "",
    val parent: String = "",
    val description: String = "",
    val firstChapter: Int = -1,
    val lastChapter: Int = -1
)
