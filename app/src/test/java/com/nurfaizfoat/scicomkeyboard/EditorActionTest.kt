package com.nurfaizfoat.scicomkeyboard

import android.view.inputmethod.EditorInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class EditorActionTest {

    @Test
    fun mapsCommonEditorActions() {
        assertEquals(
            EditorAction.SEARCH,
            EditorAction.from(EditorInfo.IME_ACTION_SEARCH),
        )
        assertEquals(EditorAction.SEND, EditorAction.from(EditorInfo.IME_ACTION_SEND))
        assertEquals(EditorAction.GO, EditorAction.from(EditorInfo.IME_ACTION_GO))
        assertEquals(EditorAction.NEXT, EditorAction.from(EditorInfo.IME_ACTION_NEXT))
        assertEquals(EditorAction.DONE, EditorAction.from(EditorInfo.IME_ACTION_DONE))
    }

    @Test
    fun noEnterActionKeepsReturn() {
        val options = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_ENTER_ACTION
        assertEquals(EditorAction.RETURN, EditorAction.from(options))
    }

    @Test
    fun noneAndUnspecifiedAreReturn() {
        assertEquals(EditorAction.RETURN, EditorAction.from(EditorInfo.IME_ACTION_NONE))
        assertEquals(EditorAction.RETURN, EditorAction.from(EditorInfo.IME_ACTION_UNSPECIFIED))
        assertEquals(EditorAction.RETURN, EditorAction.from(0))
    }
}
