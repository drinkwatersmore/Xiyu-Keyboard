/**
 * [INPUT]: 依赖模拟热榜、反查读音和候选序号。
 * [OUTPUT]: 验证完整匹配、去重、缺字与首选保护。
 * [POS]: 主机测试，不访问网络。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import com.yuanzhe.kotomo.engine.Lang
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class HotWordsTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun parsesEachSource() {
        assertEquals(listOf("王一博新剧", "哈基米"), HotWords.baidu("""{"data":{"cards":[{"content":[{"word":"王一博新剧","hotScore":"1"},{"word":"哈基米"}]}]}}"""))
        assertEquals(listOf("国家队抄底力度已超“924”"), HotWords.toutiao("""{"data":[{"ClusterId":1,"Title":"国家队抄底力度已超“924”","Url":"x"}]}"""))
        assertEquals(listOf("为什么天是蓝的？"), HotWords.zhihu("""{"data":[{"target":{"title":"为什么天是蓝的？","excerpt":"…"}}]}"""))
        val rss = "<rss><channel><title>Daily Search Trends</title><item>\n<title>中川圭太</title></item><item><title>沢田 研二 &amp; X</title></item></channel></rss>"
        assertEquals(listOf("中川圭太", "沢田 研二 & X"), HotWords.googleTrends(rss))
    }

    @Test
    fun unescapesAndCleans() {
        assertEquals("a\"b c", HotWords.unescape("a\\\"b\\nc"))
        assertEquals("哈基米", HotWords.clean("  #哈基米#\n"))
    }

    @Test
    fun readsWhatItWrites() {
        val file = File(tmp.root, "hot/words.tsv").apply { parentFile?.mkdirs() }
        file.writeText("123\nzh\t哈基米\nja\t中川圭太\nzh\t王一博\n")
        assertEquals(HotWords.Lists(123, listOf("哈基米", "王一博"), listOf("中川圭太")), HotWords.read(file))
        assertEquals(HotWords.Lists(), HotWords.read(File(tmp.root, "missing")))
    }

    /** 新名字整段命中。读音不全、标点或跨语言不命中。 */
    @Test
    fun newNamesUseFullLocalReadings() {
        val lists = HotWords.Lists(1, listOf("林许橙", "林许橙", "林峰", "林！"), listOf("中川圭太"))
        val index = HotWords.buildIndex(lists, sequenceOf(
            "Z\t林\tlin", "Z\t许\txu", "Z\t橙\tcheng",
            "J\t中\tnaka", "J\t中川\tnakagawa", "J\t圭太\tkeita", "J\t中川圭\tbad",
        ))
        assertEquals(mapOf(
            (Lang.CHINESE to "linxucheng") to listOf("林许橙"),
            (Lang.JAPANESE to "nakagawakeita") to listOf("中川圭太"),
        ), index)
    }

    /** 只增加新项，原序号不变。 */
    @Test
    fun hotWordsNeverReplaceTheLead() {
        val entries = listOf("甲" to 9, "乙" to 0, "丙" to 1)
        val hit = "新名" to Candidates.HOT_ZH
        assertEquals(entries.take(2) + hit + entries.last(), Candidates.withHot(entries, listOf("乙" to Candidates.HOT_ZH, hit, hit)))
        assertEquals(entries, Candidates.withHot(entries, emptyList()))
    }
}
