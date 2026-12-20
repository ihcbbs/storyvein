package io.legado.app.ai

object AiMemoryMerger {

    // 长书（例如 214 章、每章最多 4 条事件）也要保留完整事件证据，避免旧章节在整理前被裁掉。
    private const val MAX_EVENTS = 2000
    private const val MAX_OPEN_QUESTIONS = 40
    private const val MAX_RESOLVED_QUESTIONS = 20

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

        val events = LinkedHashMap<String, AiMemoryEvent>()
        fun eventKey(event: AiMemoryEvent): String =
            "${event.chapterIndex}|${key(event.title)}|${key(event.description)}"

        current.events.forEach { event ->
            val cleanEvent = event.copy(
                title = event.title.clean(80),
                description = event.description.clean(500),
                cause = event.cause.clean(300),
                result = event.result.clean(300),
                characters = event.characters
                    .map { it.clean(80) }
                    .filter { it.isNotEmpty() }
                    .distinctBy(::key),
                location = event.location.clean(80),
                importance = event.importance.coerceIn(1, 3)
            )
            if (cleanEvent.chapterIndex >= 0 &&
                (cleanEvent.title.isNotEmpty() || cleanEvent.description.isNotEmpty())
            ) {
                events[eventKey(cleanEvent)] = cleanEvent
            }
        }
        patch.events.forEachIndexed { order, incoming ->
            val title = incoming.title.clean(80)
            val description = incoming.description.clean(500)
            if (title.isEmpty() && description.isEmpty()) return@forEachIndexed
            val event = AiMemoryEvent(
                chapterIndex = chapterIndex,
                order = order,
                title = title,
                description = description,
                cause = incoming.cause.clean(300),
                result = incoming.result.clean(300),
                characters = incoming.characters
                    .map { it.clean(80) }
                    .filter { it.isNotEmpty() }
                    .distinctBy(::key),
                location = incoming.location.clean(80),
                importance = incoming.importance.coerceIn(1, 3)
            )
            events[eventKey(event)] = event
        }
        val orderedEvents = events.values
            .sortedWith(compareBy({ it.chapterIndex }, { it.order }))
        val limitedEvents = if (orderedEvents.size <= MAX_EVENTS) {
            orderedEvents
        } else {
            val important = orderedEvents.filter { it.importance >= 3 }.takeLast(MAX_EVENTS / 2)
            val regular = orderedEvents.filter { it.importance < 3 }
                .takeLast(MAX_EVENTS - important.size)
            (important + regular)
                .distinctBy(::eventKey)
                .sortedWith(compareBy({ it.chapterIndex }, { it.order }))
        }

        val questionItems = ArrayList<AiMemoryQuestion>()
        current.questions.forEach { item ->
            val question = item.question.clean(300)
            if (question.isNotEmpty()) {
                questionItems.add(
                    item.copy(
                        question = question,
                        description = item.description.clean(600),
                        status = if (item.status.equals("resolved", ignoreCase = true)) {
                            AiMemoryQuestionStatus.RESOLVED
                        } else {
                            AiMemoryQuestionStatus.OPEN
                        },
                        characters = item.characters
                            .map { it.clean(80) }
                            .filter { it.isNotEmpty() }
                            .distinctBy(::key)
                    )
                )
            }
        }

        fun newQuestionId(): String {
            var number = questionItems.count { it.openedChapter == chapterIndex } + 1
            var candidate = "q${chapterIndex + 1}-$number"
            while (questionItems.any { it.id == candidate }) {
                number++
                candidate = "q${chapterIndex + 1}-$number"
            }
            return candidate
        }

        patch.questions.forEach { incoming ->
            val question = incoming.question.clean(300)
            if (question.isEmpty()) return@forEach
            val incomingId = incoming.id.clean(80)
            var index = -1
            if (incomingId.isNotEmpty()) {
                index = questionItems.indexOfFirst { it.id == incomingId }
            }
            if (index < 0) {
                index = questionItems.indexOfFirst { key(it.question) == key(question) }
            }
            val incomingStatus = if (incoming.status.equals("resolved", ignoreCase = true)) {
                AiMemoryQuestionStatus.RESOLVED
            } else {
                AiMemoryQuestionStatus.OPEN
            }
            val incomingCharacters = incoming.characters
                .map { it.clean(80) }
                .filter { it.isNotEmpty() }
                .distinctBy(::key)
            if (index < 0) {
                val id = if (incomingId.isNotEmpty() &&
                    questionItems.none { it.id == incomingId }
                ) {
                    incomingId
                } else {
                    newQuestionId()
                }
                questionItems.add(
                    AiMemoryQuestion(
                        id = id,
                        question = question,
                        description = incoming.description.clean(600),
                        status = incomingStatus,
                        openedChapter = chapterIndex,
                        lastChapter = chapterIndex,
                        resolvedChapter = if (incomingStatus == AiMemoryQuestionStatus.RESOLVED) {
                            chapterIndex
                        } else {
                            -1
                        },
                        characters = incomingCharacters
                    )
                )
            } else {
                val old = questionItems[index]
                val oldResolved = old.status == AiMemoryQuestionStatus.RESOLVED ||
                    old.resolvedChapter >= 0
                val status = if (oldResolved) {
                    AiMemoryQuestionStatus.RESOLVED
                } else {
                    incomingStatus
                }
                questionItems[index] = old.copy(
                    question = old.question.ifBlank { question },
                    description = incoming.description.clean(600).ifBlank { old.description },
                    status = status,
                    lastChapter = maxOf(old.lastChapter, chapterIndex),
                    resolvedChapter = if (status == AiMemoryQuestionStatus.RESOLVED &&
                        old.resolvedChapter < 0
                    ) {
                        chapterIndex
                    } else {
                        old.resolvedChapter
                    },
                    characters = (old.characters + incomingCharacters)
                        .distinctBy(::key)
                )
            }
        }
        val openQuestions = questionItems
            .filter { it.status == AiMemoryQuestionStatus.OPEN }
            .sortedByDescending { it.lastChapter }
            .take(MAX_OPEN_QUESTIONS)
        val resolvedQuestions = questionItems
            .filter { it.status == AiMemoryQuestionStatus.RESOLVED }
            .sortedByDescending { it.lastChapter }
            .take(MAX_RESOLVED_QUESTIONS)
        val questions = (openQuestions + resolvedQuestions)
            .sortedWith(compareBy<AiMemoryQuestion> {
                if (it.status == AiMemoryQuestionStatus.OPEN) 0 else 1
            }.thenBy {
                if (it.status == AiMemoryQuestionStatus.OPEN) {
                    it.openedChapter
                } else {
                    it.resolvedChapter
                }
            })

        // 补齐旧问题中缺失的 id，保证后续章节可以在提示词里引用同一问题。
        val usedQuestionIds = HashSet<String>()
        val normalizedQuestions = questions.mapIndexed { index, item ->
            var id = item.id.clean(80)
            if (id.isEmpty() || !usedQuestionIds.add(id)) {
                id = "q${item.openedChapter + 1}-${index + 1}"
                while (!usedQuestionIds.add(id)) {
                    id = "$id-${index + 1}"
                }
            }
            item.copy(id = id)
        }

        return AiMemoryDocument(
            schemaVersion = maxOf(current.schemaVersion, patch.schemaVersion),
            summary = patch.summary.clean(2000).ifBlank { current.summary.clean(2000) },
            events = limitedEvents,
              questions = normalizedQuestions,
              arcs = current.arcs,
              synthesisCoveredThrough = current.synthesisCoveredThrough,
              characters = characters,
            relationships = relationships,
            locations = locations,
            keyFacts = facts.values.take(80).toList()
        )
    }

    private fun String.clean(maxLength: Int): String = trim().take(maxLength)
}
