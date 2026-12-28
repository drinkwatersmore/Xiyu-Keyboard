/**
 * [INPUT]: 只依赖听到的文字和它前面的上文。
 * [OUTPUT]: VoiceFix 给出纠错的提问、判断回答能否采用，并算出怎样改写输入框末尾。
 * [POS]: 纯函数。KotomoService 经 RemoteChat 发送，声音从不离开手机。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ai

/**
 * What voice typing asks the online model the person connected (`ai.remote.voice`) after each
 * result the phone's speech model heard: fix what was misheard (homophones, a Japanese or English
 * word heard as Chinese, names, punctuation), nothing else. The phone's text goes into the field at
 * once; the fixed text replaces it when it comes back, if it is still there as written.
 *
 * Notes: the speech itself never leaves the phone (the service takes no audio); only the text.
 */
object VoiceFix {
    /** How much of the text before the result the model reads. */
    const val CONTEXT = 120

    /** How long the keyboard waits for the fix. */
    const val TIMEOUT_MS = 10_000

    /**
     * The conversation asking for the fix of [heard], after [before] in the field.
     */
    fun messages(before: String, heard: String): List<Pair<String, String>> {
        val system = "你是手机输入法的语音识别纠错器。用户刚用语音输入了一段话，识别结果可能有同音字、近音词、" +
            "人名专名、中英日混说（英文或日文被听成中文）和标点的错误。只改明显听错的地方和标点，" +
            "保持原意、原语言、原用词和语气；不润色、不扩写、不删内容、不回答或评论内容。" +
            "没有错就原样输出。只输出改好的文本。"
        val user = "上文：" + before.takeLast(CONTEXT).ifEmpty { "（无）" } + "\n识别结果：" + heard
        return listOf("system" to system, "user" to user)
    }

    /** The most tokens the fix of [heard] may take. */
    fun maxTokens(heard: String): Int = (heard.length * 3 + 32).coerceAtMost(1200)

    /**
     * Returns the model's [answer] for [heard] if it looks like a fix of it, else null: not empty,
     * not a different length altogether, not the same text, without the labels or quotes some
     * models add.
     */
    fun accept(heard: String, answer: String): String? {
        var a = answer.trim().removePrefix("识别结果：").removePrefix("改好的文本：").trim()
        if (a.length >= 2 && a.first() in "\"“「『" && a.last() in "\"”」』" && (heard.trim().firstOrNull() ?: ' ') !in "\"“「『") a = a.substring(1, a.length - 1).trim()
        if (a.isEmpty() || a == heard.trim()) return null
        val n = heard.trim().length
        if (a.length < n / 2 || a.length > n * 2 + 10) return null
        return a
    }

    /**
     * Rewrites the end of the field for a fixed result: [pieces] are the texts voice typing put
     * there, oldest first, the last one right before the cursor; [index] is the one fixed to
     * [fixed]. Returns: how many characters before the cursor to delete and what to write instead,
     * or null when [before] (the field's text right before the cursor) no longer ends with them,
     * because the person typed or changed something meanwhile.
     */
    fun rewrite(before: String, pieces: List<String>, index: Int, fixed: String): Pair<Int, String>? {
        if (index !in pieces.indices) return null
        val tail = pieces.subList(index, pieces.size).joinToString("")
        if (!before.endsWith(tail)) return null
        // A space voice typing put before a Latin word stays.
        val lead = pieces[index].takeWhile { it == ' ' }
        return tail.length to (lead + fixed + pieces.subList(index + 1, pieces.size).joinToString(""))
    }
}
