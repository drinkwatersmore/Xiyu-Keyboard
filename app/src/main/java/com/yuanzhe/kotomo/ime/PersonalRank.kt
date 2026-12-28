/**
 * [INPUT]: 接收同组候选、拼写和短距离前后文。
 * [OUTPUT]: 生成无原文的对照样本，训练并验证十六维嵌入网络。
 * [POS]: 纯 Kotlin。只在后台修改权重，排序线程只读已通过验证的快照。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import kotlin.math.exp
import kotlin.math.tanh
import kotlin.random.Random

/** 固定长度样本。两个词的标识独立于拼写，便于按词删除。 */
internal class RankSample(
    val id: Long, val reading: Long, val chosen: Long, val other: Long,
    val first: Boolean, val cues: LongArray,
) {
    companion object {
        const val CUES = 6

        /** 非匿名的特征编号。只在加密存储内使用。 */
        fun token(text: String, domain: Long = 0): Long {
            var code = -3750763034362895579L xor domain
            for (c in text) code = (code xor c.code.toLong()) * 1099511628211L
            return code xor (code ushr 32)
        }

        /** 区分语言与跨语言方向。 */
        fun reading(raw: String, group: ContextGroup) =
            token(raw, 16L + group.lang.ordinal * 2 + if (group.cross) 1 else 0)

        /** 左右各取一、二、四个字符的特征。数字不进入上下文特征。 */
        fun cues(around: Around): LongArray {
            val left = around.before.trimEnd()
            val right = around.after.trimStart()
            return LongArray(CUES) { index ->
                val size = 1 shl (index % 3)
                val part = if (index < 3) left.takeLast(size) else right.take(size)
                if (part.isBlank() || part.any(Char::isDigit)) 0 else token(part, index + 1L)
            }
        }

        /** 限制为中文、日文文字候选，跳过编号、地址和标点。 */
        fun from(id: Long, pick: ContextPick): RankSample? {
            if (pick.chosen == pick.other || pick.raw.isBlank()) return null
            for (word in listOf(pick.chosen, pick.other)) {
                if (word.length !in 1..64 || !word.all { it in '㐀'..'鿿' || it in 'ぁ'..'ヾ' }) return null
            }
            val cues = cues(pick.around)
            if (cues.all { it == 0L }) return null
            return RankSample(id, reading(pick.raw, pick.group), token(pick.chosen), token(pick.other), pick.first, cues)
        }
    }
}

/** 两个嵌入表各占一半。上下文经过 tanh 隐层，与候选向量做内积。 */
internal class PersonalRank(val weights: FloatArray, val pairs: LongArray, val through: Long) {
    /** 将同一拼写下的两个词映射为无方向的比较键。 */
    private fun pair(reading: Long, a: Long, b: Long) =
        reading xor java.lang.Long.rotateLeft(minOf(a, b), 17) xor java.lang.Long.rotateLeft(maxOf(a, b), 39)

    /** 两个表的行号独立。 */
    private fun row(key: Long, word: Boolean): Int {
        val index = ((key xor (key ushr 32)).toInt() and (ROWS - 1))
        return (index + if (word) ROWS else 0) * WIDTH
    }

    /** 共享拼写向量和局部语境向量。 */
    private fun hidden(reading: Long, cues: LongArray, out: FloatArray) {
        val base = row(reading, false)
        for (j in out.indices) out[j] = weights[base + j] * .5f
        for (cue in cues) if (cue != 0L) {
            val offset = row(cue, false)
            for (j in out.indices) out[j] += weights[offset + j]
        }
        for (j in out.indices) out[j] = tanh(out[j])
    }

    /** 比较候选的相对偏好。 */
    private fun margin(h: FloatArray, a: Int, b: Int): Float {
        var sum = 0f
        for (j in h.indices) sum += h[j] * (weights[a + j] - weights[b + j])
        return sum
    }

    /** 成对逻辑损失的随机梯度下降。只在训练副本调用。 */
    private fun step(s: RankSample, h: FloatArray) {
        hidden(s.reading, s.cues, h)
        val a = row(s.chosen, true)
        val b = row(s.other, true)
        val rate = .09f / (1f + exp(margin(h, a, b).coerceIn(-12f, 12f)))
        val base = row(s.reading, false)
        for (j in h.indices) {
            val delta = rate * (weights[a + j] - weights[b + j]) * (1 - h[j] * h[j])
            weights[a + j] = (weights[a + j] + rate * h[j]).coerceIn(-2f, 2f)
            weights[b + j] = (weights[b + j] - rate * h[j]).coerceIn(-2f, 2f)
            weights[base + j] = (weights[base + j] + delta * .5f).coerceIn(-2f, 2f)
            for (cue in s.cues) if (cue != 0L) {
                val k = row(cue, false) + j
                weights[k] = (weights[k] + delta).coerceIn(-2f, 2f)
            }
        }
    }

    /** 仅挑战当前首选。未比较过的词不能抢占首位。 */
    fun rank(raw: String, group: ContextGroup, around: Around, words: List<String>): List<String> {
        if (words.size < 2) return words
        val reading = RankSample.reading(raw, group)
        val first = RankSample.token(words.first())
        val h = FloatArray(WIDTH)
        var best = 0
        var threshold = MARGIN
        var prepared = false
        for (index in 1 until words.size) {
            val word = RankSample.token(words[index])
            if (pairs.binarySearch(pair(reading, first, word)) < 0) continue
            if (!prepared) {
                val cues = RankSample.cues(around)
                if (cues.all { it == 0L }) return words
                hidden(reading, cues, h)
                prepared = true
            }
            val advantage = margin(h, row(word, true), row(first, true))
            if (advantage > threshold) {
                best = index
                threshold = advantage
            }
        }
        return if (best == 0) words else words.toMutableList().apply { add(0, removeAt(best)) }
    }

    /** 用当时的可见顺序作为低置信度比较的回退。 */
    private fun correct(s: RankSample): Boolean {
        if (pairs.binarySearch(pair(s.reading, s.chosen, s.other)) < 0) return s.first
        val h = FloatArray(WIDTH)
        hidden(s.reading, s.cues, h)
        val score = margin(h, row(s.chosen, true), row(s.other, true))
        return if (s.first) score >= -MARGIN else score > MARGIN
    }

    companion object {
        const val LIMIT = 50_000
        const val MINIMUM = 100
        const val NEW_CHOICES = 25
        private const val WIDTH = 16
        private const val ROWS = 16_384
        const val SIZE = ROWS * WIDTH * 2
        private const val MARGIN = .4f

        /** 最新五分之一新增样本不反向传播。两项对照都必须严格胜出。 */
        fun train(samples: List<RankSample>, current: PersonalRank?, evaluated: Long, active: () -> Boolean): PersonalRank? {
            val fresh = samples.count { it.id > evaluated }
            if (samples.size < MINIMUM || fresh < NEW_CHOICES || !active()) return null
            val split = samples.size - fresh / 5
            val validation = samples.subList(split, samples.size)
            val random = Random(609)
            val weights = current?.weights?.copyOf() ?: FloatArray(SIZE) { (random.nextFloat() - .5f) * .18f }
            val keys = LongArray(split)
            val model = PersonalRank(weights, keys, samples.last().id)
            val order = IntArray(split) { it }
            val h = FloatArray(WIDTH)
            for (k in order) {
                val sample = samples[k]
                keys[k] = model.pair(sample.reading, sample.chosen, sample.other)
            }
            keys.sort()
            repeat(3) {
                order.shuffle(random)
                for (k in order.indices) {
                    if (k % 256 == 0 && !active()) return null
                    model.step(samples[order[k]], h)
                }
            }
            val baseline = validation.count { it.first }
            val incumbent = current?.let { validation.count(it::correct) } ?: baseline
            return model.takeIf { active() && validation.count(it::correct) > maxOf(baseline, incumbent) }
        }
    }
}
