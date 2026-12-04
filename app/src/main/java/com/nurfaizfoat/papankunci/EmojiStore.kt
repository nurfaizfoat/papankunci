package com.nurfaizfoat.papankunci

import android.content.Context

/**
 * Remembers the emoji that were actually typed, newest first, so the first tab
 * of the emoji page can show them instead of hiding them behind a swipe.
 *
 * Stored as newline-separated text: emoji never contain a newline, while
 * sequences such as flags and keycaps contain several code points.
 */
object EmojiStore {

    /** Id of the first category, which is filled from this store. */
    const val RECENTS = "recents"

    private const val KEY_RECENT = "recent_emoji"

    /** Two screens of history, newest first; the oldest fall off the end. */
    private const val MAX = 40

    fun recent(context: Context): List<String> =
        prefs(context).getString(KEY_RECENT, null)
            ?.split('\n')
            ?.filter { it.isNotEmpty() }
            .orEmpty()

    /** Moves [emoji] to the front of the history and returns the new list. */
    fun record(context: Context, emoji: String): List<String> {
        val updated = (listOf(emoji) + recent(context).filter { it != emoji }).take(MAX)
        prefs(context).edit().putString(KEY_RECENT, updated.joinToString("\n")).apply()
        return updated
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PapankunciImeService.PREFS, Context.MODE_PRIVATE)
}
