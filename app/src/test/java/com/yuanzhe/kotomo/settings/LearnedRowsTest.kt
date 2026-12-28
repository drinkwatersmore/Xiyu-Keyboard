/**
 * [INPUT]: 依赖 Pages.kt 的 learnedRows 与 ime 的 LearnedReading。
 * [OUTPUT]: 验证删除没写盘的读法留在学习记录页，已存的不重复。
 * [POS]: review3 B3 的界面侧主机测试。存储侧在 MixedLearningTest。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.settings

import com.yuanzhe.kotomo.ime.LearnedReading
import org.junit.Assert.assertEquals
import org.junit.Test

class LearnedRowsTest {
    @Test
    fun aFailedDeletionKeepsItsRowInPlace() {
        val shu = LearnedReading("shu", "書", count = 2, usedUtcMs = 30)
        val ben = LearnedReading("ben", "本", count = 1, usedUtcMs = 20)
        val gone = LearnedReading("hon", "本", count = 1, usedUtcMs = 25)
        // Memory dropped 本 (hon) already; its write failed, so the row stays where it was.
        assertEquals(listOf(shu, gone, ben), learnedRows(listOf(shu, ben), listOf(gone)))
        // Negative: a reading still stored is listed once, and no failure adds nothing.
        assertEquals(listOf(shu, ben), learnedRows(listOf(shu, ben), listOf(shu.copy(count = 9))))
        assertEquals(listOf(shu, ben), learnedRows(listOf(ben, shu), emptyList()))
    }
}
