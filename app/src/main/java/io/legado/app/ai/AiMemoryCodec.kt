package io.legado.app.ai

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject

object AiMemoryCodec {

    const val CURRENT_SCHEMA_VERSION = 2

    fun parseDocument(raw: String?): AiMemoryDocument {
        if (raw.isNullOrBlank()) return AiMemoryDocument()
        val obj = runCatching {
            AiProtocol.extractJsonObject(raw)
        }.getOrNull() ?: return AiMemoryDocument()
        return parseObject(obj)
    }

    fun parseModelPatch(raw: String): AiMemoryDocument {
        val obj = AiProtocol.extractJsonObject(raw)
            ?: throw AiRequestException("模型返回的记忆更新不是有效 JSON。请重试。")
        val document = parseObject(obj)
        val hasUpdate = document.summary.isNotBlank() ||
            document.events.isNotEmpty() ||
            document.questions.isNotEmpty() ||
            document.arcs.isNotEmpty() ||
            document.characters.isNotEmpty() ||
            document.relationships.isNotEmpty() ||
            document.locations.isNotEmpty() ||
            document.keyFacts.isNotEmpty()
        if (!hasUpdate) {
            throw AiRequestException("模型没有返回可用的记忆更新。请重试。")
        }
        return document
    }

    fun parseChapterPatch(raw: String): AiMemoryDocument {
        val obj = AiProtocol.extractJsonObject(raw)
            ?: throw AiRequestException("模型返回的章节增量不是有效 JSON。请重试。")
        val expectedKeys = setOf("events", "characters", "relationships", "locations", "questions")
        if (obj.keySet().none { it in expectedKeys }) {
            throw AiRequestException("模型返回的章节增量缺少约定字段。请重试。")
        }
        val parsed = parseObject(obj)
        return AiMemoryDocument(
            schemaVersion = CURRENT_SCHEMA_VERSION,
            summary = "",
            events = parsed.events,
            questions = parsed.questions,
            arcs = emptyList(),
            characters = parsed.characters,
            relationships = parsed.relationships,
            locations = parsed.locations,
            keyFacts = emptyList()
        )
    }

    /**
     * 解析“梳理整合”模型输出。模型看到与填写的是第几章的人类编号（从 1 开始），
     * 存入库内时统一转成 0 基 chapterIndex。
     */
    fun parseArcSynthesis(raw: String): AiMemoryDocument {
        val obj = AiProtocol.extractJsonObject(raw)
            ?: throw AiRequestException("模型返回的剧情梳理不是有效 JSON。请重试。")
        val summary = obj.string("summary", 1000)
        val arcs = obj.array("arcs").mapNotNull { element ->
            if (!element.isJsonObject) return@mapNotNull null
            val item = element.asJsonObject
            val title = item.string("title", 80)
            val arcSummary = item.string("summary", 1000)
            if (title.isEmpty() && arcSummary.isEmpty()) return@mapNotNull null
            AiMemoryArc(
                title = title,
                startChapter = item.intValue("startChapter") - 1,
                endChapter = item.intValue("endChapter") - 1,
                summary = arcSummary,
                keyTurn = item.string("keyTurn", 200),
                characters = item.stringArray("characters", 80)
            )
        }
        if (summary.isEmpty() && arcs.isEmpty()) {
            throw AiRequestException("模型没有返回可用的剧情梳理。请重试。")
        }
        return AiMemoryDocument(
            schemaVersion = CURRENT_SCHEMA_VERSION,
            summary = summary,
            arcs = arcs
        )
    }

    fun toJson(document: AiMemoryDocument): String {
        val root = JsonObject()
        root.addProperty("schemaVersion", document.schemaVersion)
        root.addProperty("summary", document.summary)
        root.addProperty("synthesisCoveredThrough", document.synthesisCoveredThrough)
        root.add(
            "events",
            JsonArray().apply {
                document.events.forEach { event ->
                    add(
                        JsonObject().apply {
                            addProperty("chapterIndex", event.chapterIndex)
                            addProperty("order", event.order)
                            addProperty("title", event.title)
                            addProperty("description", event.description)
                            addProperty("cause", event.cause)
                            addProperty("result", event.result)
                            addStringArray("characters", event.characters)
                            addProperty("location", event.location)
                            addProperty("importance", event.importance)
                        }
                    )
                }
            }
        )
        root.add(
            "questions",
            JsonArray().apply {
                document.questions.forEach { question ->
                    add(
                        JsonObject().apply {
                            addProperty("id", question.id)
                            addProperty("question", question.question)
                            addProperty("description", question.description)
                            addProperty("status", question.status)
                            addProperty("openedChapter", question.openedChapter)
                            addProperty("lastChapter", question.lastChapter)
                            addProperty("resolvedChapter", question.resolvedChapter)
                            addStringArray("characters", question.characters)
                        }
                    )
                }
            }
        )
        root.add(
            "arcs",
            JsonArray().apply {
                document.arcs.forEach { arc ->
                    add(
                        JsonObject().apply {
                            addProperty("title", arc.title)
                            addProperty("startChapter", arc.startChapter)
                            addProperty("endChapter", arc.endChapter)
                            addProperty("summary", arc.summary)
                            addProperty("keyTurn", arc.keyTurn)
                            addStringArray("characters", arc.characters)
                        }
                    )
                }
            }
        )
        root.add(
            "characters",
            JsonArray().apply {
                document.characters.forEach { character ->
                    add(
                        JsonObject().apply {
                            addProperty("name", character.name)
                            addStringArray("aliases", character.aliases)
                            addProperty("role", character.role)
                            addProperty("status", character.status)
                            addProperty("faction", character.faction)
                            addProperty("location", character.location)
                            addProperty("description", character.description)
                            addProperty("firstChapter", character.firstChapter)
                            addProperty("lastChapter", character.lastChapter)
                        }
                    )
                }
            }
        )
        root.add(
            "relationships",
            JsonArray().apply {
                document.relationships.forEach { relation ->
                    add(
                        JsonObject().apply {
                            addProperty("from", relation.from)
                            addProperty("to", relation.to)
                            addProperty("type", relation.type)
                            addProperty("description", relation.description)
                            addProperty("status", relation.status)
                            addProperty("firstChapter", relation.firstChapter)
                            addProperty("lastChapter", relation.lastChapter)
                        }
                    )
                }
            }
        )
        root.add(
            "locations",
            JsonArray().apply {
                document.locations.forEach { location ->
                    add(
                        JsonObject().apply {
                            addProperty("name", location.name)
                            addProperty("kind", location.kind)
                            addProperty("parent", location.parent)
                            addProperty("description", location.description)
                            addProperty("firstChapter", location.firstChapter)
                            addProperty("lastChapter", location.lastChapter)
                        }
                    )
                }
            }
        )
        root.add("keyFacts", JsonArray().apply { document.keyFacts.forEach { add(it) } })
        return root.toString()
    }

    private fun parseObject(obj: JsonObject): AiMemoryDocument {
        val events = obj.array("events").mapNotNull { element ->
            if (!element.isJsonObject) return@mapNotNull null
            val item = element.asJsonObject
            AiMemoryEvent(
                chapterIndex = item.intValue("chapterIndex"),
                order = item.intValue("order", 0),
                title = item.string("title", 80),
                description = item.string("description", 500),
                cause = item.string("cause", 300),
                result = item.string("result", 300),
                characters = item.stringArray("characters", 80),
                location = item.string("location", 80),
                importance = item.intValue("importance", 2).coerceIn(1, 3)
            )
        }
        val questions = obj.array("questions").mapNotNull { element ->
            if (!element.isJsonObject) return@mapNotNull null
            val item = element.asJsonObject
            val question = item.string("question", 300)
            if (question.isEmpty()) return@mapNotNull null
            AiMemoryQuestion(
                id = item.string("id", 80),
                question = question,
                description = item.string("description", 600),
                status = if (item.string("status", 20).equals("resolved", ignoreCase = true)) {
                    AiMemoryQuestionStatus.RESOLVED
                } else {
                    AiMemoryQuestionStatus.OPEN
                },
                openedChapter = item.intValue("openedChapter"),
                lastChapter = item.intValue("lastChapter"),
                resolvedChapter = item.intValue("resolvedChapter"),
                characters = item.stringArray("characters", 80)
            )
        }
        val arcs = obj.array("arcs").mapNotNull { element ->
            if (!element.isJsonObject) return@mapNotNull null
            val item = element.asJsonObject
            val title = item.string("title", 80)
            val arcSummary = item.string("summary", 1000)
            if (title.isEmpty() && arcSummary.isEmpty()) return@mapNotNull null
            AiMemoryArc(
                title = title,
                startChapter = item.intValue("startChapter"),
                endChapter = item.intValue("endChapter"),
                summary = arcSummary,
                keyTurn = item.string("keyTurn", 200),
                characters = item.stringArray("characters", 80)
            )
        }
        val characters = obj.array("characters").mapNotNull { element ->
            when {
                element.isJsonPrimitive -> {
                    val name = element.asString.clean(80)
                    name.takeIf { it.isNotEmpty() }?.let { AiMemoryCharacter(name = it) }
                }

                element.isJsonObject -> {
                    val item = element.asJsonObject
                    val name = item.string("name", 80)
                    if (name.isEmpty()) return@mapNotNull null
                    AiMemoryCharacter(
                        name = name,
                        aliases = item.stringArray("aliases", 80),
                        role = item.string("role", 120),
                        status = item.string("status", 200),
                        faction = item.string("faction", 120),
                        location = item.string("location", 120),
                        description = item.string("description", 500),
                        firstChapter = item.intValue("firstChapter"),
                        lastChapter = item.intValue("lastChapter")
                    )
                }

                else -> null
            }
        }
        val relationships = obj.array("relationships").mapNotNull { element ->
            if (!element.isJsonObject) return@mapNotNull null
            val item = element.asJsonObject
            val from = item.string("from", 80).ifBlank { item.string("source", 80) }
            val to = item.string("to", 80).ifBlank { item.string("target", 80) }
            if (from.isEmpty() || to.isEmpty()) return@mapNotNull null
            AiMemoryRelationship(
                from = from,
                to = to,
                type = item.string("type", 60).ifBlank { "关系" },
                description = item.string("description", 500),
                status = item.string("status", 120),
                firstChapter = item.intValue("firstChapter"),
                lastChapter = item.intValue("lastChapter")
            )
        }
        val locations = obj.array("locations").mapNotNull { element ->
            when {
                element.isJsonPrimitive -> {
                    val name = element.asString.clean(80)
                    name.takeIf { it.isNotEmpty() }?.let { AiMemoryLocation(name = it) }
                }

                element.isJsonObject -> {
                    val item = element.asJsonObject
                    val name = item.string("name", 80)
                    if (name.isEmpty()) return@mapNotNull null
                    AiMemoryLocation(
                        name = name,
                        kind = item.string("kind", 80),
                        parent = item.string("parent", 80),
                        description = item.string("description", 500),
                        firstChapter = item.intValue("firstChapter"),
                        lastChapter = item.intValue("lastChapter")
                    )
                }

                else -> null
            }
        }
        val factsElement = obj.get("keyFacts") ?: obj.get("keyPoints")
        val facts = factsElement
            ?.takeIf { it.isJsonArray }
            ?.asJsonArray
            ?.mapNotNull { item ->
                if (!item.isJsonPrimitive) return@mapNotNull null
                item.asString.clean(300).takeIf { it.isNotEmpty() }
            }
            .orEmpty()
        return AiMemoryDocument(
            schemaVersion = obj.intValue("schemaVersion", 1),
            summary = obj.string("summary", 2000),
            events = events,
            questions = questions,
            arcs = arcs,
            synthesisCoveredThrough = obj.intValue("synthesisCoveredThrough", -1),
            characters = characters,
            relationships = relationships,
            locations = locations,
            keyFacts = facts
        )
    }

    private fun JsonObject.string(key: String, maxLength: Int): String =
        get(key)?.takeIf { it.isJsonPrimitive }?.asString?.clean(maxLength).orEmpty()

    private fun JsonObject.intValue(key: String, default: Int = -1): Int =
        get(key)?.takeIf { it.isJsonPrimitive }?.let {
            runCatching { it.asInt }.getOrNull()
        } ?: default

    private fun JsonObject.array(key: String): List<JsonElement> =
        get(key)?.takeIf { it.isJsonArray }?.asJsonArray?.toList().orEmpty()

    private fun JsonObject.stringArray(key: String, maxLength: Int): List<String> =
        array(key).mapNotNull { element ->
            element.takeIf { it.isJsonPrimitive }?.asString?.clean(maxLength)
                ?.takeIf { it.isNotEmpty() }
        }

    private fun JsonObject.addStringArray(key: String, values: List<String>) {
        add(key, JsonArray().apply { values.forEach { add(it) } })
    }

    private fun String.clean(maxLength: Int): String = trim().take(maxLength)
}
