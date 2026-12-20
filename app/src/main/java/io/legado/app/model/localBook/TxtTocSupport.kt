package io.legado.app.model.localBook

import io.legado.app.data.entities.TxtTocRule

/**
 * 针对“===第一章 标题===”“===新篇 第1章 标题===”“===终篇 73章 标题===”
 * 这类被等号包裹的 TXT 标题提供一个低优先级兜底规则。
 */
object TxtTocSupport {

    private const val WRAPPED_TITLE_RULE =
        "(?:^[ \\t　]*={2,8}[ \\t　]*[^\\r\\n=]{0,16}?(?:第[ \\t　]*)?[0-9〇零一二两三四五六七八九十百千万壹贰叁肆伍陆柒捌玖拾佰仟]+[ \\t　]*(?:章|节|回|卷|部|篇|集)[^\\r\\n=]{0,80}[ \\t　]*={2,8}[ \\t　]*\\r?$|^[ \\t　]*={2,8}[ \\t　]*(?:新篇|终篇)?[ \\t　]*番外[^\\r\\n=]{0,80}[ \\t　]*={2,8}[ \\t　]*\\r?$)"

    val wrappedChapterRule = TxtTocRule(
        id = -900001L,
        name = "=== 包裹的章节标题",
        rule = WRAPPED_TITLE_RULE,
        replacement = "result.replace(/^[=\\s]+|[=\\s]+$/g, '').trim()",
        example = "===第一章 旧土===",
        serialNumber = 0,
        enable = true
    )

    fun isWrappedRule(rule: String): Boolean = rule == WRAPPED_TITLE_RULE

    fun countHeadings(rule: String, content: String): Int {
        val pattern = try {
            rule.toPattern(java.util.regex.Pattern.MULTILINE)
        } catch (_: Exception) {
            return 0
        }
        val matcher = pattern.matcher(content)
        var start = 0
        var csNum = 0
        var numE = 0
        while (matcher.find()) {
            val contentLength = matcher.start() - start
            if (start == 0 || contentLength > 1000) {
                csNum++
                start = matcher.end()
            } else if (contentLength < 100) {
                numE++
            }
        }
        return if (csNum >= numE * 3) csNum else 0
    }
}
