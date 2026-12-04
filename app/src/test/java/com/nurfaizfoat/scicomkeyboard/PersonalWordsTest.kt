package com.nurfaizfoat.scicomkeyboard

import org.junit.Assert.assertEquals
import org.junit.Test

class PersonalWordsTest {

    private val omarchy = listOf(PersonalWord("Omachi", "Omarchy"))

    @Test
    fun rewritesAWholeWordRegardlessOfCase() {
        assertEquals("Omarchy", PersonalWords.rewrite("Omachi", omarchy))
        assertEquals("Omarchy", PersonalWords.rewrite("omachi", omarchy))
        assertEquals("Omarchy", PersonalWords.rewrite("OMACHI", omarchy))
    }

    @Test
    fun keepsSurroundingPunctuation() {
        assertEquals(
            "Omarchy, welcome.",
            PersonalWords.rewrite("Omachi, welcome.", omarchy),
        )
        assertEquals("Omarchy's", PersonalWords.rewrite("Omachi's", omarchy))
    }

    @Test
    fun doesNotMatchInsideAnotherWord() {
        assertEquals("Omachix", PersonalWords.rewrite("Omachix", omarchy))
        assertEquals("xOmachi", PersonalWords.rewrite("xOmachi", omarchy))
    }

    @Test
    fun longestPhraseWins() {
        val words = listOf(
            PersonalWord("new", "New"),
            PersonalWord("new york", "New York"),
        )
        assertEquals("New York", PersonalWords.rewrite("new york", words))
        assertEquals("New", PersonalWords.rewrite("new", words))
    }

    @Test
    fun replacementsDoNotChain() {
        val words = listOf(
            PersonalWord("a", "b"),
            PersonalWord("b", "c"),
        )
        assertEquals("b c", PersonalWords.rewrite("a b", words))
    }

    @Test
    fun rewritesSeveralOccurrencesInOnePass() {
        assertEquals(
            "Omarchy and Omarchy again",
            PersonalWords.rewrite("Omachi and omachi again", omarchy),
        )
    }

    @Test
    fun emptyInputsAreUnchanged() {
        assertEquals("", PersonalWords.rewrite("", omarchy))
        assertEquals("Omachi", PersonalWords.rewrite("Omachi", emptyList()))
    }
}
