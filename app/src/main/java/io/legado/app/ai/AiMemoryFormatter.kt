package io.legado.app.ai

object AiMemoryFormatter {

    fun formatFacts(facts: List<String>): String =
        facts.joinToString("\n") { "• $it" }

    fun formatCharacters(items: List<AiMemoryCharacter>): String =
        items.joinToString("\n\n") { character ->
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
            }
        }

    fun formatRelationships(items: List<AiMemoryRelationship>): String =
        items.joinToString("\n\n") { relation ->
            buildString {
                append("• ").append(relation.from).append(" 与 ")
                    .append(relation.to).append("：").append(relation.type)
                if (relation.description.isNotBlank()) {
                    append("\n  说明：").append(relation.description)
                }
                if (relation.status.isNotBlank()) {
                    append("\n  状态：").append(relation.status)
                }
            }
        }

    fun formatLocations(items: List<AiMemoryLocation>): String =
        items.joinToString("\n\n") { location ->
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
            }
        }
}
