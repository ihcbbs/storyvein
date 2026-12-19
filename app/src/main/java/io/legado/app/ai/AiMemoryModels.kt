package io.legado.app.ai

data class AiMemoryDocument(
    val summary: String = "",
    val characters: List<AiMemoryCharacter> = emptyList(),
    val relationships: List<AiMemoryRelationship> = emptyList(),
    val locations: List<AiMemoryLocation> = emptyList(),
    val keyFacts: List<String> = emptyList()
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
