package io.legado.app.ai

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject

object AiMemoryCodec {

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
            document.characters.isNotEmpty() ||
            document.relationships.isNotEmpty() ||
            document.locations.isNotEmpty() ||
            document.keyFacts.isNotEmpty()
        if (!hasUpdate) {
            throw AiRequestException("模型没有返回可用的记忆更新。请重试。")
        }
        return document
    }

    fun toJson(document: AiMemoryDocument): String {
        val root = JsonObject()
        root.addProperty("summary", document.summary)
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
            summary = obj.string("summary", 2000),
            characters = characters,
            relationships = relationships,
            locations = locations,
            keyFacts = facts
        )
    }

    private fun JsonObject.string(key: String, maxLength: Int): String =
        get(key)?.takeIf { it.isJsonPrimitive }?.asString?.clean(maxLength).orEmpty()

    private fun JsonObject.intValue(key: String): Int =
        get(key)?.takeIf { it.isJsonPrimitive }?.let {
            runCatching { it.asInt }.getOrNull()
        } ?: -1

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
