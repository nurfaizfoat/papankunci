package com.nurfaizfoat.scicomkeyboard

import org.junit.Assert.assertEquals
import org.junit.Test

class TextPolicyTest {

    @Test
    fun keepsPunctuationWhenAsked() {
        val raw = "Pukul lapan, jumpa esok."
        assertEquals("Pukul lapan, jumpa esok.", TextPolicy.finalize(raw, keepPunctuation = true))
    }

    @Test
    fun stripsPunctuationWhenAsked() {
        assertEquals("Pukul lapan jumpa esok", TextPolicy.finalize("Pukul lapan, jumpa esok.", false))
    }

    @Test
    fun doesNotGlueWordsTogether() {
        assertEquals("Hai apa khabar", TextPolicy.finalize("Hai, apa khabar?", false))
        assertEquals("Hai apa", TextPolicy.finalize("Hai , apa", false))
    }

    @Test
    fun blankInputStaysBlank() {
        assertEquals("", TextPolicy.finalize("   ", false))
        assertEquals("", TextPolicy.finalize("", true))
    }
}
