package io.legado.app.ai

object AiMemoryFormatter {

    fun formatFacts(facts: List<String>): String =
        facts.joinToString("\n") { "• $it" }

    fun formatCharacters(items: List<AiMemoryCharacter>): String =
        items.sortedWith(
            compareBy<AiMemoryCharacter> { chronology(it.firstChapter, it.lastChapter) }
                .thenBy { it.name }
        ).joinToString("\n\n") { character ->
            buildString {
                append("• ").append(character.name)
                if (character.role.isNotBlank()) {
                    append("\n  身份：").append(character.role)
                }
                val aliases = character.aliases.take(4).joinToString("、")
                if (aliases.isNotBlank()) {
                    append("\n  别名：").append(aliases)
                }
                if (character.status.isNotBlank()) {
                    append("\n  状态：").append(character.status)
                }
                if (character.faction.isNotBlank()) {
                    append("\n  势力：").append(character.faction)
                }
                if (character.location.isNotBlank()) {
                    append("\n  位置：").append(character.location)
                }
                if (character.description.isNotBlank()) {
                    append("\n  简介：").append(character.description)
                }
                chapterRange(character.firstChapter, character.lastChapter)?.let {
                    append("\n  涉及：").append(it)
                }
            }
        }

    fun formatRelationships(items: List<AiMemoryRelationship>): String =
        items.sortedWith(
            compareBy<AiMemoryRelationship> { chronology(it.firstChapter, it.lastChapter) }
                .thenBy { it.from + it.to + it.type }
        ).joinToString("\n\n") { relation ->
            buildString {
                append("• ").append(relation.from).append(" 与 ")
                    .append(relation.to).append("：").append(relation.type)
                if (relation.description.isNotBlank()) {
                    append("\n  说明：").append(relation.description)
                }
                if (relation.status.isNotBlank()) {
                    append("\n  状态：").append(relation.status)
                }
                chapterRange(relation.firstChapter, relation.lastChapter)?.let {
                    append("\n  涉及：").append(it)
                }
            }
        }

    fun formatLocations(items: List<AiMemoryLocation>): String =
        items.sortedWith(
            compareBy<AiMemoryLocation> { chronology(it.firstChapter, it.lastChapter) }
                .thenBy { it.name }
        ).joinToString("\n\n") { location ->
            buildString {
                append("• ").append(location.name)
                if (location.kind.isNotBlank()) {
                    append("\n  类型：").append(location.kind)
                }
                if (location.parent.isNotBlank()) {
                    append("\n  上级地点：").append(location.parent)
                }
                if (location.description.isNotBlank()) {
                    append("\n  说明：").append(location.description)
                }
                chapterRange(location.firstChapter, location.lastChapter)?.let {
                    append("\n  涉及：").append(it)
                }
            }
        }

    fun formatTimeline(events: List<AiMemoryEvent>): String {
        val ordered = events
            .filter { it.title.isNotBlank() || it.description.isNotBlank() }
            .sortedWith(compareBy({ it.chapterIndex }, { it.order }))
        if (ordered.isEmpty()) return ""
        val grouped = ordered.groupBy { if (it.chapterIndex >= 0) it.chapterIndex / 10 else -1 }
        return grouped.keys.sorted().joinToString("\n\n") { bucket ->
            val items = grouped.getValue(bucket)
            buildString {
                if (bucket >= 0) {
                    append("第 ").append(bucket * 10 + 1).append("–")
                        .append(bucket * 10 + 10).append(" 章")
                } else {
                    append("章节未定位")
                }
                items.forEach { event ->
                    append("\n• ")
                    if (event.importance >= 3) append("【关键】")
                    if (event.chapterIndex >= 0) {
                        append("第 ").append(event.chapterIndex + 1).append(" 章")
                    }
                    if (event.title.isNotBlank()) {
                        if (event.chapterIndex >= 0) append("｜")
                        append(event.title)
                    }
                    if (event.description.isNotBlank()) {
                        append("\n  ").append(event.description)
                    }
                    if (event.cause.isNotBlank()) {
                        append("\n  起因：").append(event.cause)
                    }
                    if (event.result.isNotBlank()) {
                        append("\n  结果：").append(event.result)
                    }
                    val links = ArrayList<String>()
                    if (event.characters.isNotEmpty()) {
                        links.add("人物：" + event.characters.take(6).joinToString("、"))
                    }
                    if (event.location.isNotBlank()) {
                        links.add("地点：" + event.location)
                    }
                    if (links.isNotEmpty()) {
                        append("\n  ").append(links.joinToString(" · "))
                    }
                }
            }
        }
    }

    fun formatArcs(arcs: List<AiMemoryArc>): String =
        arcs.filter { it.title.isNotBlank() || it.summary.isNotBlank() }
            .sortedWith(compareBy({ it.startChapter }, { it.endChapter }, { it.title }))
            .mapIndexed { index, arc ->
                buildString {
                    append("■ 第 ").append(index + 1).append(" 部分｜")
                    if (arc.title.isNotBlank()) {
                        append(arc.title)
                    } else {
                        append("剧情阶段")
                    }
                    if (arc.startChapter >= 0 && arc.endChapter >= arc.startChapter) {
                        append("\n  第 ").append(arc.startChapter + 1)
                        if (arc.endChapter > arc.startChapter) {
                            append("–").append(arc.endChapter + 1)
                        }
                        append(" 章")
                    }
                    if (arc.summary.isNotBlank()) {
                        append("\n  ").append(arc.summary)
                    }
                    if (arc.keyTurn.isNotBlank()) {
                        append("\n  关键转折：").append(arc.keyTurn)
                    }
                    if (arc.characters.isNotEmpty()) {
                        append("\n  涉及人物：")
                            .append(arc.characters.take(8).joinToString("、"))
                    }
                }
            }.joinToString("\n\n")

    fun formatQuestions(items: List<AiMemoryQuestion>): String =
        items.filter { it.question.isNotBlank() }
            .sortedWith(
                compareBy<AiMemoryQuestion> {
                    if (it.status == AiMemoryQuestionStatus.OPEN) 0 else 1
                }.thenBy {
                    if (it.status == AiMemoryQuestionStatus.OPEN) {
                        it.openedChapter
                    } else {
                        it.resolvedChapter
                    }
                }.thenBy { it.id }
            )
            .joinToString("\n\n") { item ->
                buildString {
                    append("• 【")
                    append(
                        if (item.status == AiMemoryQuestionStatus.RESOLVED) "已解" else "未解"
                    )
                    append("】").append(item.question)
                    if (item.description.isNotBlank()) {
                        append("\n  说明：").append(item.description)
                    }
                    if (item.characters.isNotEmpty()) {
                        append("\n  相关人物：")
                            .append(item.characters.take(6).joinToString("、"))
                    }
                    val chapterText = buildString {
                        if (item.openedChapter >= 0) {
                            append("第 ").append(item.openedChapter + 1).append(" 章提出")
                        }
                        if (item.status == AiMemoryQuestionStatus.RESOLVED &&
                            item.resolvedChapter >= 0
                        ) {
                            if (isNotEmpty()) append("，")
                            append("第 ").append(item.resolvedChapter + 1).append(" 章回收")
                        } else if (item.lastChapter > item.openedChapter &&
                            item.openedChapter >= 0
                        ) {
                            append("，最近更新第 ").append(item.lastChapter + 1).append(" 章")
                        }
                    }
                    if (chapterText.isNotEmpty()) {
                        append("\n  章节：").append(chapterText)
                    }
                }
            }

    private fun chronology(first: Int, last: Int): Int = when {
        first >= 0 -> first
        last >= 0 -> last
        else -> Int.MAX_VALUE
    }

    private fun chapterRange(first: Int, last: Int): String? {
        if (first < 0 && last < 0) return null
        if (first < 0) return "第 ${last + 1} 章"
        if (last < 0 || first == last) return "第 ${first + 1} 章"
        return "第 ${first + 1} 至 ${last + 1} 章"
    }
}
