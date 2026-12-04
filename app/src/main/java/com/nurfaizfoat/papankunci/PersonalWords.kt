package com.nurfaizfoat.papankunci

import android.content.Context

/** One "heard → written" pair from the personal words list. */
data class PersonalWord(val heard: String, val written: String)

/**
 * A tiny personal dictionary for dictation output.
 *
 * The Tiny Malaysian transducer is a small, fixed-vocabulary model: names such as
 * "Omarchy" are out of vocabulary and come out as the nearest common word
 * ("Omachi"). Teaching the model new words is not possible without new weights,
 * so the transcript is rewritten instead: whole words, case-insensitively, in
 * one pass. This covers names, brands and jargon reliably and needs no
 * re-decoding.
 *
 * Stored as tab-separated lines in the same preferences file as the rest of the
 * keyboard settings, newest entry first.
 */
object PersonalWords {

    private const val KEY = "personal_words"

    fun read(context: Context): List<PersonalWord> =
        prefs(context).getString(KEY, null)
            ?.lineSequence()
            ?.mapNotNull { line ->
                val parts = line.split('\t')
                if (parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
                    PersonalWord(parts[0].trim(), parts[1].trim())
                } else {
                    null
                }
            }
            ?.toList()
            .orEmpty()

    /** Adds [heard] or updates it, and puts the entry at the front of the list. */
    fun put(context: Context, heard: String, written: String) {
        val from = clean(heard)
        val to = clean(written)
        if (from.isEmpty() || to.isEmpty()) return
        val rest = read(context).filterNot { it.heard.equals(from, ignoreCase = true) }
        write(context, listOf(PersonalWord(from, to)) + rest)
    }

    fun remove(context: Context, word: PersonalWord) {
        write(context, read(context).filterNot { it == word })
    }

    private fun write(context: Context, words: List<PersonalWord>) {
        prefs(context).edit()
            .putString(KEY, words.joinToString("\n") { "${it.heard}\t${it.written}" })
            .apply()
    }

    /**
     * Rewrites every match in [text] in a single pass, so a replacement can
     * never feed into another entry ("a" → "b", "b" → "c" still gives "b").
     * Matching is case-insensitive and respects word boundaries, so a pair for
     * "machi" will not touch "Omachi" and a pair for "Omachi" still matches
     * "omachi," at the start of a sentence.
     */
    fun rewrite(text: String, words: List<PersonalWord>): String {
        if (text.isEmpty() || words.isEmpty()) return text
        val byHeard = words.associateBy { it.heard.lowercase() }
        val alternatives = words
            .map { it.heard }
            .distinctBy { it.lowercase() }
            .sortedByDescending { it.length }
            .joinToString("|") { Regex.escape(it) }
        if (alternatives.isEmpty()) return text
        val pattern = Regex("(?i)(?<![\\p{L}\\p{N}])($alternatives)(?![\\p{L}\\p{N}])")
        return pattern.replace(text) { match ->
            byHeard[match.value.lowercase()]?.written ?: match.value
        }
    }

    private fun clean(value: String): String =
        value.trim().replace('\t', ' ').replace('\n', ' ').trim()

    private fun prefs(context: Context) =
        context.getSharedPreferences(PapankunciImeService.PREFS, Context.MODE_PRIVATE)
}
