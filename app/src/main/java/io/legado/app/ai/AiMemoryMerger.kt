package io.legado.app.ai

object AiMemoryMerger {

    fun merge(
        current: AiMemoryDocument,
        patch: AiMemoryDocument,
        chapterIndex: Int
    ): AiMemoryDocument {
        val characters = ArrayList<AiMemoryCharacter>()

        fun key(value: String): String = value.trim().lowercase().replace(Regex("\\s+"), "")

        fun findCharacter(name: String): Int {
            val target = key(name)
            if (target.isEmpty()) return -1
            return characters.indexOfFirst { character ->
                key(character.name) == target || character.aliases.any { key(it) == target }
            }
        }

        fun mergeCharacter(currentCharacter: AiMemoryCharacter, incoming: AiMemoryCharacter): AiMemoryCharacter {
            val canonicalName = currentCharacter.name.clean(80)
            val aliases = LinkedHashSet<String>()
            currentCharacter.aliases.forEach { alias ->
                val value = alias.clean(80)
                if (value.isNotEmpty() && key(value) != key(canonicalName)) aliases.add(value)
            }
            incoming.aliases.forEach { alias ->
                val value = alias.clean(80)
                if (value.isNotEmpty() && key(value) != key(canonicalName)) aliases.add(value)
            }
            val incomingName = incoming.name.clean(80)
            if (incomingName.isNotEmpty() && key(incomingName) != key(canonicalName)) {
                aliases.add(incomingName)
            }
            return currentCharacter.copy(
                aliases = aliases.toList(),
                role = incoming.role.clean(120).ifBlank { currentCharacter.role },
                status = incoming.status.clean(200).ifBlank { currentCharacter.status },
                faction = incoming.faction.clean(120).ifBlank { currentCharacter.faction },
                location = incoming.location.clean(120).ifBlank { currentCharacter.location },
                description = incoming.description.clean(500).ifBlank { currentCharacter.description },
                firstChapter = if (currentCharacter.firstChapter >= 0) {
                    currentCharacter.firstChapter
                } else {
                    chapterIndex
                },
                lastChapter = chapterIndex
            )
        }

        current.characters.forEach { character ->
            val name = character.name.clean(80)
            if (name.isEmpty()) return@forEach
            val index = findCharacter(name)
            if (index < 0) {
                characters.add(character.copy(name = name))
            } else {
                characters[index] = mergeCharacter(characters[index], character)
            }
        }

        patch.characters.forEach { incoming ->
            val name = incoming.name.clean(80)
            if (name.isEmpty()) return@forEach
            val index = findCharacter(name)
            if (index < 0) {
                characters.add(
                    incoming.copy(
                        name = name,
                        aliases = incoming.aliases
                            .map { it.clean(80) }
                            .filter { it.isNotEmpty() && key(it) != key(name) }
                            .distinctBy(::key),
                        role = incoming.role.clean(120),
                        status = incoming.status.clean(200),
                        faction = incoming.faction.clean(120),
                        location = incoming.location.clean(120),
                        description = incoming.description.clean(500),
                        firstChapter = chapterIndex,
                        lastChapter = chapterIndex
                    )
                )
            } else {
                characters[index] = mergeCharacter(characters[index], incoming)
            }
        }

        val canonicalNames = HashMap<String, String>()
        characters.forEach { character ->
            canonicalNames[key(character.name)] = character.name
            character.aliases.forEach { alias ->
                canonicalNames.putIfAbsent(key(alias), character.name)
            }
        }

        fun ensureCharacter(rawName: String): String {
            val name = rawName.clean(80)
            if (name.isEmpty()) return ""
            val existingIndex = findCharacter(name)
            if (existingIndex >= 0) return characters[existingIndex].name
            characters.add(
                AiMemoryCharacter(
                    name = name,
                    firstChapter = chapterIndex,
                    lastChapter = chapterIndex
                )
            )
            canonicalNames[key(name)] = name
            return name
        }

        val relationships = current.relationships.map { relation ->
            relation.copy(
                from = relation.from.clean(80),
                to = relation.to.clean(80),
                type = relation.type.clean(60).ifBlank { "关系" },
                description = relation.description.clean(500),
                status = relation.status.clean(120)
            )
        }.toMutableList()

        fun isSamePair(first: String, second: String, from: String, to: String): Boolean {
            val firstKey = key(first)
            val secondKey = key(second)
            val fromKey = key(from)
            val toKey = key(to)
            return (firstKey == fromKey && secondKey == toKey) ||
                (firstKey == toKey && secondKey == fromKey)
        }

        patch.relationships.forEach { incoming ->
            val from = canonicalNames[key(incoming.from)] ?: ensureCharacter(incoming.from)
            val to = canonicalNames[key(incoming.to)] ?: ensureCharacter(incoming.to)
            if (from.isEmpty() || to.isEmpty() || key(from) == key(to)) return@forEach
            val type = incoming.type.clean(60).ifBlank { "关系" }
            val index = relationships.indexOfFirst { relation ->
                isSamePair(relation.from, relation.to, from, to) &&
                    relation.type.equals(type, ignoreCase = true)
            }
            if (index < 0) {
                relationships.add(
                    AiMemoryRelationship(
                        from = from,
                        to = to,
                        type = type,
                        description = incoming.description.clean(500),
                        status = incoming.status.clean(120),
                        firstChapter = chapterIndex,
                        lastChapter = chapterIndex
                    )
                )
            } else {
                val old = relationships[index]
                relationships[index] = old.copy(
                    from = from,
                    to = to,
                    type = type,
                    description = incoming.description.clean(500).ifBlank { old.description },
                    status = incoming.status.clean(120).ifBlank { old.status },
                    firstChapter = if (old.firstChapter >= 0) old.firstChapter else chapterIndex,
                    lastChapter = chapterIndex
                )
            }
        }

        val locations = current.locations.map { location ->
            location.copy(
                name = location.name.clean(80),
                kind = location.kind.clean(80),
                parent = location.parent.clean(80),
                description = location.description.clean(500)
            )
        }.filter { it.name.isNotEmpty() }.toMutableList()

        patch.locations.forEach { incoming ->
            val name = incoming.name.clean(80)
            if (name.isEmpty()) return@forEach
            val index = locations.indexOfFirst { key(it.name) == key(name) }
            if (index < 0) {
                locations.add(
                    incoming.copy(
                        name = name,
                        kind = incoming.kind.clean(80),
                        parent = incoming.parent.clean(80),
                        description = incoming.description.clean(500),
                        firstChapter = chapterIndex,
                        lastChapter = chapterIndex
                    )
                )
            } else {
                val old = locations[index]
                locations[index] = old.copy(
                    kind = incoming.kind.clean(80).ifBlank { old.kind },
                    parent = incoming.parent.clean(80).ifBlank { old.parent },
                    description = incoming.description.clean(500).ifBlank { old.description },
                    firstChapter = if (old.firstChapter >= 0) old.firstChapter else chapterIndex,
                    lastChapter = chapterIndex
                )
            }
        }

        val facts = LinkedHashMap<String, String>()
        (current.keyFacts + patch.keyFacts).forEach { fact ->
            val value = fact.clean(300)
            if (value.isNotEmpty()) facts.putIfAbsent(key(value), value)
        }
        return AiMemoryDocument(
            summary = patch.summary.clean(2000).ifBlank { current.summary.clean(2000) },
            characters = characters,
            relationships = relationships,
            locations = locations,
            keyFacts = facts.values.take(80).toList()
        )
    }

    private fun String.clean(maxLength: Int): String = trim().take(maxLength)
}
