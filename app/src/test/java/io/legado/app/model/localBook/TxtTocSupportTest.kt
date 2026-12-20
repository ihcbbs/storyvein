package io.legado.app.model.localBook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.regex.Pattern

class TxtTocSupportTest {

    @Test
    fun recognizesWrappedChapterHeadingsAndSkipsAuthorNotes() {
        val rule = TxtTocSupport.wrappedChapterRule.rule
        val pattern = Pattern.compile(rule, Pattern.MULTILINE)
        val content = """
            ===第一章 旧土===
            正文
            ===新篇 第1章 各自飘散===
            正文
            ===新篇 170章 身份存疑===
            正文
            ===终篇 73章 无尽长夜中远行===
            正文
            ===终篇 第177章 大结局===
            正文
            ===终篇 番外【道外与后院】===
            正文
            ===番外【道外与后院】（免费）===
            正文
            ===感谢大家===
            正文
            ===请假一天===
            正文
        """.trimIndent()
        val matches = pattern.matcher(content).let { matcher ->
            generateSequence { if (matcher.find()) matcher.group() else null }.toList()
        }
        assertEquals(7, matches.size)
        assertTrue(matches.any { it.contains("第一章 旧土") })
        assertTrue(matches.any { it.contains("新篇 170章") })
        assertTrue(matches.any { it.contains("终篇 73章") })
        assertFalse(matches.any { it.contains("感谢大家") })
        assertFalse(matches.any { it.contains("请假一天") })
        assertTrue(TxtTocSupport.isWrappedRule(rule))
    }
}
