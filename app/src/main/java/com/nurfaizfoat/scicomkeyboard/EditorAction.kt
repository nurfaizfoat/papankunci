package com.nurfaizfoat.scicomkeyboard

import android.view.inputmethod.EditorInfo

/**
 * The action the Enter key will perform in the focused field. Drawing the
 * matching label is the point: a Return arrow that silently searches or sends
 * is a lie.
 */
enum class EditorAction(val labelRes: Int) {
    RETURN(0),
    SEARCH(R.string.action_search),
    SEND(R.string.action_send),
    GO(R.string.action_go),
    NEXT(R.string.action_next),
    DONE(R.string.action_done),
    ;

    companion object {
        fun from(imeOptions: Int): EditorAction {
            if (imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) return RETURN
            return when (imeOptions and EditorInfo.IME_MASK_ACTION) {
                EditorInfo.IME_ACTION_SEARCH -> SEARCH
                EditorInfo.IME_ACTION_SEND -> SEND
                EditorInfo.IME_ACTION_GO -> GO
                EditorInfo.IME_ACTION_NEXT -> NEXT
                EditorInfo.IME_ACTION_DONE -> DONE
                else -> RETURN
            }
        }
    }
}
