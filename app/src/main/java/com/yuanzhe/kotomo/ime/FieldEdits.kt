/**
 * [INPUT]: 依赖 Android 的 InputConnection。
 * [OUTPUT]: FieldEdits 执行混合输入的三种编辑（整句、前缀、恢复），逐步核对编辑器的返回值，报告落到哪一步。
 * [POS]: KotomoService 只按这里的结果推进学习、撤销和界面。主机测试用拒绝写入的假连接覆盖三种编辑。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import android.view.inputmethod.InputConnection

/**
 * Makes the field edits of a Mixed commit and its undo, checking what the editor answered at each
 * step (review3 B4). An editor may refuse an edit (its connection went stale, it filters text); the
 * keyboard then learns nothing, keeps no undo and follows what the field really holds.
 *
 * Notes: main thread; the field is untrusted, so every result is checked. Two-step edits run in
 * one batch edit, so the editor reports the cursor once.
 */
internal object FieldEdits {
    /** How far a two-step edit got. */
    enum class Landed {
        /** The first step was refused: the field is as it was. */
        NOTHING,
        /** The first step went in; the composition after it was refused twice. */
        FIRST,
        /** Both steps went in. */
        ALL,
    }

    /**
     * Commits [written] (a whole Mixed commit with what follows it).
     * Returns: whether the editor took it; false without a connection.
     */
    fun whole(ic: InputConnection?, written: String): Boolean = ic != null && ic.commitText(written, 1)

    /**
     * Commits [text] and composes [rest] after it (a prefix commit of a longer composition).
     * Returns: [Landed.NOTHING] when the commit was refused or there is no connection,
     * [Landed.FIRST] when [text] went in but [rest] was refused again on one retry,
     * [Landed.ALL] otherwise.
     */
    fun prefix(ic: InputConnection?, text: String, rest: CharSequence): Landed =
        twoSteps(ic, { it.commitText(text, 1) }, rest)

    /**
     * Deletes [text] before the cursor and composes [composed] in its place (backspace takes a
     * Mixed commit back).
     * Returns: as [prefix], for the deletion and the composition.
     */
    fun restore(ic: InputConnection?, text: String, composed: CharSequence): Landed =
        twoSteps(ic, { it.deleteSurroundingText(text.length, 0) }, composed)

    /** Runs [first], then composes [composing] (retried once), in one batch edit. */
    private fun twoSteps(ic: InputConnection?, first: (InputConnection) -> Boolean, composing: CharSequence): Landed {
        if (ic == null) return Landed.NOTHING
        ic.beginBatchEdit()
        try {
            if (!first(ic)) return Landed.NOTHING
            return if (ic.setComposingText(composing, 1) || ic.setComposingText(composing, 1)) Landed.ALL else Landed.FIRST
        } finally {
            ic.endBatchEdit()
        }
    }
}
