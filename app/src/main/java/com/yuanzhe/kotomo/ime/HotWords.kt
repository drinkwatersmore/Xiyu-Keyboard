/**
 * [INPUT]: 依赖已开启的固定热榜、缓存与本地读音表。
 * [OUTPUT]: HotWords 提供热榜和整段拼写匹配。
 * [POS]: 后台下载与建索引。按键只读取不可变索引。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import android.content.Context
import com.yuanzhe.kotomo.engine.Lang
import java.security.MessageDigest
import java.security.DigestInputStream
import android.util.Log
import java.io.File
import java.net.URL
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection

/**
 * What people search for today (`mixed.hot_words`): the trending lists of Baidu, Toutiao and
 * Zhihu (Chinese) and of Google Trends for Japan (Japanese), fetched at most every [REFRESH_MS]
 * and kept in a small file. A name or phrase in the news becomes a candidate when its whole
 * spelling is typed ([matches]).
 *
 * Notes: only downloads; nothing the person types is sent. Each source is tried on its own and
 * one that fails is skipped; a failed refresh keeps the last lists. Parsing is pure (unit-tested).
 */
internal object HotWords {
    private const val TAG = "KotomoHot"
    /** How old the lists may get before the keyboard fetches them again. */
    const val REFRESH_MS = 6 * 3_600_000L
    /** The most titles kept per language. */
    private const val KEEP = 30

    /** Today's lists: Chinese and Japanese titles, best first, and when they were fetched. */
    data class Lists(val fetchedMs: Long = 0, val zh: List<String> = emptyList(), val ja: List<String> = emptyList()) {
        val isEmpty: Boolean get() = zh.isEmpty() && ja.isEmpty()
    }

    private val worker = Executors.newSingleThreadExecutor { Thread(it, "kotomo-hot").apply { priority = Thread.MIN_PRIORITY } }
    @Volatile private var lists: Lists? = null
    @Volatile private var fetching = false

    /** 公开榜单的本地缓存。 */
    private fun file(context: Context) = File(context.filesDir, "hot/words.tsv")

    @Volatile private var index: Map<Pair<Lang, String>, List<String>> = emptyMap()
    private var attemptedAt = 0L

    /** 内存里的榜单，还没读到时为空。 */
    private fun current(): Lists = lists ?: Lists()

    /** 匹配完整的本地拼写。无前缀、模糊或网络查询。 */
    fun matches(raw: String, lang: Lang): List<String> {
        val words = index
        if (words.isEmpty()) return emptyList()
        val letters = ContextSense.letters(raw, lang) ?: return emptyList()
        return words[lang to letters].orEmpty()
    }

    /** 先发布缓存，再刷新过期榜单。断网也限制重试次数。 */
    fun refreshIfStale(context: Context) {
        val app = context.applicationContext
        val time = System.currentTimeMillis()
        if (fetching || time - maxOf(attemptedAt, current().fetchedMs) in 0 until REFRESH_MS) return
        fetching = true
        worker.execute {
            try {
                if (lists == null) publish(app, read(file(app)))
                if (time - current().fetchedMs in 0 until REFRESH_MS) return@execute
                attemptedAt = time
                val zh = (fetch(BAIDU)?.let(::baidu).orEmpty() + fetch(TOUTIAO)?.let(::toutiao).orEmpty() + fetch(ZHIHU)?.let(::zhihu).orEmpty())
                    .map(::clean).filter { it.length in 2..24 }.distinct().take(KEEP)
                val ja = fetch(TRENDS_JP)?.let(::googleTrends).orEmpty().map(::clean).filter { it.length in 2..24 }.distinct().take(KEEP)
                if (zh.isNotEmpty() || ja.isNotEmpty()) {
                    val now = Lists(System.currentTimeMillis(), zh, ja)
                    write(file(app), now)
                    publish(app, now)
                }
            } catch (e: Exception) {
                Log.w(TAG, "hot words not fetched: ${e.javaClass.simpleName}")
            } finally {
                fetching = false
            }
        }
    }

    /** 只保留榜单所需的读音，校验通过才发布索引。 */
    private fun publish(context: Context, now: Lists) {
        val next = if (now.isEmpty) emptyMap() else runCatching {
            val hash = MessageDigest.getInstance("SHA-256")
            val expected = context.assets.open("mitsu/mitsu.sha256").bufferedReader().useLines { lines ->
                lines.first { it.endsWith("  readings.tsv") }.substringBefore(' ')
            }
            val stream = DigestInputStream(context.assets.open("mitsu/readings.tsv"), hash)
            val result = stream.bufferedReader().useLines { buildIndex(now, it) }
            check(hash.digest().joinToString("") { "%02x".format(it) } == expected)
            result
        }.getOrDefault(emptyMap())
        index = next
        lists = now
    }

    /** 中文逐字反查。日语优先长词，长词无法覆盖全名时退回较短读法。 */
    fun buildIndex(now: Lists, rows: Sequence<String>): Map<Pair<Lang, String>, List<String>> {
        val result = mutableMapOf<Pair<Lang, String>, MutableList<String>>()
        val titles = mapOf(Lang.CHINESE to now.zh, Lang.JAPANESE to now.ja).mapValues { (lang, list) ->
            list.take(KEEP).map { it.replace(" ", "") }.distinct().filter { word ->
                word.length in 2..24 && word.all { it in '㐀'..'鿿' || lang == Lang.JAPANESE && it in 'ぁ'..'ヾ' }
            }
        }
        val wanted = titles.mapValues { (lang, list) ->
            val size = if (lang == Lang.CHINESE) 1 else 8
            buildMap<String, String> {
                for (word in list) for (start in word.indices) for (end in start + 1..minOf(word.length, start + size)) {
                    put(word.substring(start, end), "")
                }
            }.toMutableMap()
        }
        for (line in rows) {
            val lang = when (line.firstOrNull()) {
                'Z' -> Lang.CHINESE
                'J' -> Lang.JAPANESE
                else -> continue
            }
            val at = line.indexOf('\t', 2)
            if (at <= 2) continue
            val word = line.substring(2, at)
            val dict = wanted.getValue(lang)
            if (word in dict) dict[word] = line.substring(at + 1)
        }
        for ((lang, words) in titles) for (word in words) {
            val suffix = arrayOfNulls<String>(word.length + 1)
            suffix[word.length] = ""
            for (start in word.indices.reversed()) {
                for (end in minOf(start + 8, word.length) downTo start + 1) {
                    val tail = suffix[end] ?: continue
                    val part = wanted.getValue(lang)[word.substring(start, end)]?.takeIf { it.isNotEmpty() } ?: continue
                    suffix[start] = part + tail
                    break
                }
            }
            val key = suffix[0]?.let { ContextSense.letters(it, lang) } ?: continue
            result.getOrPut(lang to key) { mutableListOf() }.add(word)
        }
        return result
    }

    /** 只请求固定地址，限制响应大小。 */
    private fun fetch(url: String): String? = runCatching {
        val c = URL(url).openConnection() as HttpsURLConnection
        c.connectTimeout = 8000
        c.readTimeout = 8000
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 (KHTML, like Gecko) Mobile Safari/537.36")
        c.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,ja;q=0.8,en;q=0.7")
        try {
            if (c.responseCode != 200) null else c.inputStream.use { input ->
                val buffer = ByteArray(2 * 1024 * 1024)
                var size = 0
                while (size < buffer.size) {
                    val count = input.read(buffer, size, buffer.size - size)
                    if (count < 0) break
                    size += count
                }
                if (size == buffer.size) null else buffer.decodeToString(endIndex = size)
             }
        } finally {
            c.disconnect()
        }
    }.getOrNull()

    private const val BAIDU = "https://top.baidu.com/api/board?platform=wise&tab=realtime"
    private const val TOUTIAO = "https://www.toutiao.com/hot-event/hot-board/?origin=toutiao_pc"
    private const val ZHIHU = "https://api.zhihu.com/topstory/hot-list?limit=30"
    private const val TRENDS_JP = "https://trends.google.com/trending/rss?geo=JP"

    /** The titles of Baidu's realtime board (its `word` members). */
    fun baidu(json: String): List<String> = members(json, "word")

    /** The titles of Toutiao's hot board (its `Title` members). */
    fun toutiao(json: String): List<String> = members(json, "Title")

    /** The questions of Zhihu's hot list (each `target`'s `title`). */
    fun zhihu(json: String): List<String> = members(json, "title")

    /** The terms of a Google Trends RSS feed: each item's title (the channel's own is skipped). */
    fun googleTrends(rss: String): List<String> =
        Regex("<item>\\s*<title>([^<]*)</title>").findAll(rss).map { xml(it.groupValues[1]) }.toList()

    /** Every string value of the JSON members named [name], in order, unescaped. */
    private fun members(json: String, name: String): List<String> =
        Regex("\"$name\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").findAll(json).map { unescape(it.groupValues[1]) }.toList()

    /** Unescapes a JSON string's body (\uXXXX, \n, \" and the rest). */
    fun unescape(s: String): String = buildString {
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c != '\\' || i + 1 >= s.length) {
                append(c); i++; continue
            }
            when (val e = s[i + 1]) {
                'u' -> if (i + 5 < s.length) {
                    s.substring(i + 2, i + 6).toIntOrNull(16)?.let { append(it.toChar()) }
                    i += 6
                    continue
                } else append(e)
                'n' -> append(' ')
                't' -> append(' ')
                'r' -> Unit
                else -> append(e)
            }
            i += 2
        }
    }

    private fun xml(s: String) = s.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'")

    /** One line per title: no tabs, no line breaks, quotes and spaces trimmed. */
    fun clean(s: String): String = s.replace(Regex("[\\t\\r\\n]+"), " ").trim().trim('"', '“', '”', '「', '」', '#')

    /** The file: the fetch time on the first line, then `zh<TAB>title` and `ja<TAB>title` lines. */
    fun read(file: File): Lists = runCatching {
        val lines = file.readLines()
        val time = lines.firstOrNull()?.toLongOrNull() ?: return Lists()
        val (zh, ja) = lines.drop(1).mapNotNull { l -> l.split('\t', limit = 2).takeIf { it.size == 2 } }.partition { it[0] == "zh" }
        Lists(time, zh.map { it[1] }, ja.filter { it[0] == "ja" }.map { it[1] })
    }.getOrDefault(Lists())

    private fun write(file: File, lists: Lists) {
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeText(buildString {
            append(lists.fetchedMs).append('\n')
            lists.zh.forEach { append("zh\t").append(it).append('\n') }
            lists.ja.forEach { append("ja\t").append(it).append('\n') }
        })
        tmp.renameTo(file)
    }
}
