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

    private val closingTokens = charArrayOf('.', ',', '!', '?', ';', ':', ')', ']', '}', '”', '’')
    private val openingDelimiters = charArrayOf('(', '[', '{', '“', '‘', '<', '/', '#', '@', '-')
    private val sentenceEnders = charArrayOf('.', '!', '?')
    private val midSentencePunctuation = charArrayOf(',', ';', ':', '#', '@', ')', ']', '}', '”', '’')

    /** Returns the text to insert; blank input stays blank. */
    fun finalize(raw: String, keepPunctuation: Boolean): String {
        val text = raw.trim()
        if (text.isEmpty()) return ""
        if (keepPunctuation) return text
        return spaces.replace(punctuation.replace(text, " "), " ").trim()
    }

    /**
     * Adapts finalized dictation [text] to the characters immediately before the
     * cursor ([beforeCursor]): adds a leading space when joining onto existing
     * text, lowercases sentence-initial words when continuing mid-sentence, and
     * optionally strips a single trailing period in search/URL fields.
     */
    fun adaptToContext(
        text: String,
        beforeCursor: String,
        stripTrailingPeriod: Boolean = false,
    ): String {
        if (text.isEmpty()) return ""
        var body = text
        if (stripTrailingPeriod && body.endsWith('.') && !body.endsWith("..")) {
            body = body.dropLast(1).trimEnd()
            if (body.isEmpty()) return ""
        }
        if (shouldLowercaseContinuation(beforeCursor) && shouldLowercaseStart(body)) {
            body = body[0].lowercaseChar() + body.substring(1)
        }
        return if (needsLeadingSpace(beforeCursor, body)) " $body" else body
    }

    private fun shouldLowercaseContinuation(beforeCursor: String): Boolean {
        val lastNonSpaceIndex = beforeCursor.indexOfLast { !it.isWhitespace() }
        if (lastNonSpaceIndex == -1) return false
        if (beforeCursor.indexOf('\n', startIndex = lastNonSpaceIndex + 1) != -1) return false
        val lastNonSpace = beforeCursor[lastNonSpaceIndex]
        if (lastNonSpace in sentenceEnders) return false
        if (lastNonSpace == '"' || lastNonSpace == '\'') {
            return !isOpeningQuote(beforeCursor, lastNonSpaceIndex)
        }
        return lastNonSpace.isLetterOrDigit() || lastNonSpace in midSentencePunctuation
    }

    private fun shouldLowercaseStart(text: String): Boolean {
        val first = text[0]
        if (!first.isUpperCase()) return false
        // Preserve English "I" and contractions ("I'm", "I'll"), while still lowercasing Malay "Ia"/"Ini".
        if (first == 'I' && (text.length == 1 || !text[1].isLetter())) return false
        // Preserve acronyms and initialisms like "KL", "KLCC", "API".
        if (text.length >= 2 && text[1].isUpperCase()) return false
        return true
    }

    private fun needsLeadingSpace(beforeCursor: String, nextText: String): Boolean {
        if (beforeCursor.isEmpty()) return false
        val last = beforeCursor.last()
        if (last.isWhitespace()) return false
        if (nextText[0] in closingTokens) return false
        if (last in openingDelimiters) return false
        if (last == '"' || last == '\'') {
            return !isOpeningQuote(beforeCursor, beforeCursor.length - 1)
        }
        return true
    }

    private fun isOpeningQuote(text: String, quoteIndex: Int): Boolean {
        if (quoteIndex <= 0) return true
        val prev = text[quoteIndex - 1]
        return prev.isWhitespace() || prev in "([{"
    }
}
