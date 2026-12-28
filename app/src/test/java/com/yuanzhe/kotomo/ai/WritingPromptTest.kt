package com.yuanzhe.kotomo.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WritingPromptTest {
    @Test
    fun promptIsChatMlEndingWithTheAssistantTurn() {
        val p = WritingPrompt.build(AiAction.REPHRASE, AiLanguage.CHINESE, "明天见")
        assertTrue(p.startsWith("<|im_start|>system\n"))
        assertTrue(p.endsWith("<|im_start|>user\n<text>\n明天见\n</text><|im_end|>\n<|im_start|>assistant\n"))
        assertTrue("Chinese" in p)
        // Rewriting has no worked example: one user turn only.
        assertEquals(1, Regex("<\\|im_start\\|>user").findAll(p).count())
    }

    @Test
    fun proofreadingCarriesOneWorkedExampleInTheTextsLanguage() {
        val p = WritingPrompt.build(AiAction.PROOFREAD, AiLanguage.JAPANESE, "よろしくお願いしまう")
        assertEquals(2, Regex("<\\|im_start\\|>user").findAll(p).count())
        assertTrue("資料は来週までに送ります" in p)
        assertTrue("kana-to-kanji" in p)
        assertFalse("我们明天" in p)
    }

    @Test
    fun answerLengthFollowsTheText() {
        assertEquals(2 * 10 + 64, WritingPrompt.maxTokens(AiAction.SHORTEN, "a".repeat(10)))
        assertEquals(3 * 10 + 64, WritingPrompt.maxTokens(AiAction.ELABORATE, "a".repeat(10)))
        assertEquals(3000, WritingPrompt.maxTokens(AiAction.ELABORATE, "a".repeat(2000)))
        assertEquals(0f, WritingPrompt.temperature(AiAction.PROOFREAD))
        assertTrue(WritingPrompt.temperature(AiAction.FRIENDLY) > 0f)
    }

    @Test
    fun cleanDropsEchoedTagsAndQuotes() {
        assertEquals("你好", WritingPrompt.clean("<text>\n你好\n</text>", "你号"))
        assertEquals("你好", WritingPrompt.clean("“你好”", "你号"))
        assertEquals("お願いします", WritingPrompt.clean("「お願いします」", "お願いしまう"))
        // Quotes the text itself started with stay.
        assertEquals("「はい」と言った", WritingPrompt.clean("「はい」と言った", "「はい」と言った"))
        assertEquals("Hi there", WritingPrompt.clean("```\nHi there\n```", "hi ther"))
        assertEquals("ok", WritingPrompt.clean("  ok \n", "ok"))
    }
}
