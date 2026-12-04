package com.nurfaizfoat.papankunci

/**
 * Shapes raw recognizer output before it is inserted into the editor.
 *
 * The Tiny Malaysian transducer emits cased, punctuated text. Some fields (chat
 * boxes, code) read better without it, so the punctuation can be dropped.
 */
object TextPolicy {

    private val punctuation = Regex("""[.,!?;:]+""")
    private val spaces = Regex("""\s+""")

    /** Returns the text to insert; blank input stays blank. */
    fun finalize(raw: String, keepPunctuation: Boolean): String {
        val text = raw.trim()
        if (text.isEmpty()) return ""
        if (keepPunctuation) return text
        return spaces.replace(punctuation.replace(text, " "), " ").trim()
    }
}
