package com.yuanzhe.kotomo.ime

import android.text.Editable
import android.text.Selection
import android.text.SpannableStringBuilder
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.ExtractedText
import android.view.inputmethod.ExtractedTextRequest

/**
 * The text being translated, edited by the keyboard itself (Gboard's translate box): while the
 * translate card is open every key, conversion, paste and voice result goes here instead of the
 * app's field, through [connection].
 *
 * Inputs: [initial] the text taken from the field; [onChange] runs after every edit, with the text
 * and the composing range (or -1s) so the card redraws.
 * Notes: main thread. A full editor on an [Editable], as Android's own text fields are:
 * composition, selection, deletion and the cursor keys behave as in an app.
 */
class TranslateBuffer(host: View, initial: String, private val onChange: (TranslateBuffer) -> Unit) {
    private val text: Editable = SpannableStringBuilder(initial).also { Selection.setSelection(it, it.length) }

    /** The editor the keyboard writes to while translating. */
    val connection: BaseInputConnection = object : BaseInputConnection(host, true) {
        override fun getEditable(): Editable = text

        override fun endBatchEdit(): Boolean {
            super.endBatchEdit()
            changed()
            return true
        }

        override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean = super.commitText(text, newCursorPosition).also { changed() }
        override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean = super.setComposingText(text, newCursorPosition).also { changed() }
        override fun finishComposingText(): Boolean = super.finishComposingText().also { changed() }
        override fun setComposingRegion(start: Int, end: Int): Boolean = super.setComposingRegion(start, end).also { changed() }
        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean = super.deleteSurroundingText(beforeLength, afterLength).also { changed() }
        override fun setSelection(start: Int, end: Int): Boolean = super.setSelection(start, end).also { changed() }

        override fun getExtractedText(request: ExtractedTextRequest?, flags: Int): ExtractedText = ExtractedText().apply {
            text = SpannableStringBuilder(this@TranslateBuffer.text)
            startOffset = 0
            partialStartOffset = -1
            partialEndOffset = -1
            selectionStart = Selection.getSelectionStart(this@TranslateBuffer.text)
            selectionEnd = Selection.getSelectionEnd(this@TranslateBuffer.text)
        }

        /** The keys an app's field would act on: delete, forward delete, the arrows, Enter. */
        override fun sendKeyEvent(event: KeyEvent): Boolean {
            if (event.action != KeyEvent.ACTION_DOWN) return true
            val start = Selection.getSelectionStart(text).coerceAtLeast(0)
            val end = Selection.getSelectionEnd(text).coerceAtLeast(0)
            when (event.keyCode) {
                KeyEvent.KEYCODE_DEL -> when {
                    start != end -> text.delete(minOf(start, end), maxOf(start, end))
                    start > 0 -> text.delete(start - Character.charCount(Character.codePointBefore(text, start)), start)
                }
                KeyEvent.KEYCODE_FORWARD_DEL -> when {
                    start != end -> text.delete(minOf(start, end), maxOf(start, end))
                    end < text.length -> text.delete(end, end + Character.charCount(Character.codePointAt(text, end)))
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> if (start > 0) Selection.setSelection(text, start - Character.charCount(Character.codePointBefore(text, start)))
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (end < text.length) Selection.setSelection(text, end + Character.charCount(Character.codePointAt(text, end)))
                KeyEvent.KEYCODE_MOVE_HOME, KeyEvent.KEYCODE_DPAD_UP -> Selection.setSelection(text, 0)
                KeyEvent.KEYCODE_MOVE_END, KeyEvent.KEYCODE_DPAD_DOWN -> Selection.setSelection(text, text.length)
                KeyEvent.KEYCODE_ENTER -> {
                    text.replace(minOf(start, end), maxOf(start, end), "\n")
                }
                else -> {
                    val c = event.unicodeChar
                    if (c != 0) text.replace(minOf(start, end), maxOf(start, end), String(Character.toChars(c)))
                }
            }
            changed()
            return true
        }

        /** The app's Send or Search has no meaning in the card: Enter starts a new line there. */
        override fun performEditorAction(actionCode: Int): Boolean = commitText("\n", 1)
    }

    /** The text, without composition marks. */
    val value: String get() = text.toString()

    /** The cursor (the selection's end). */
    val cursor: Int get() = Selection.getSelectionEnd(text).coerceIn(0, text.length)

    /** The composing range, or -1 to -1. */
    val composing: Pair<Int, Int>
        get() = BaseInputConnection.getComposingSpanStart(text) to BaseInputConnection.getComposingSpanEnd(text)

    /** Empties the text (the card's ✕). */
    fun clear() {
        BaseInputConnection.removeComposingSpans(text)
        text.clear()
        Selection.setSelection(text, 0)
        changed()
    }

    private fun changed() = onChange(this)
}
