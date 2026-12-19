package io.legado.app.ai

import org.jsoup.Jsoup

object AiTextSanitizer {

    private val htmlTag = Regex("""</?[A-Za-z][^>]*>""")

    fun toPlainText(raw: String): String {
        val text = raw.trim()
        if (text.isEmpty()) return ""
        if (!htmlTag.containsMatchIn(text)) return text
        return Jsoup.parse(text).text().trim()
    }
}
