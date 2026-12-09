package com.nurfaizfoat.papankunci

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
        assertEquals("", TextPolicy.adaptToContext("", "Jumpa esok"))
    }

    @Test
    fun joinsOntoExistingWordWithSpaceAndLowercase() {
        assertEquals(
            " di pejabat.",
            TextPolicy.adaptToContext("Di pejabat.", beforeCursor = "Jumpa esok"),
        )
        assertEquals(
            "di pejabat.",
            TextPolicy.adaptToContext("Di pejabat.", beforeCursor = "Jumpa esok "),
        )
    }

    @Test
    fun keepsSentenceCaseAfterSentenceEndersAndNewlines() {
        assertEquals(
            " Saya balik dulu.",
            TextPolicy.adaptToContext("Saya balik dulu.", beforeCursor = "Jumpa esok."),
        )
        assertEquals(
            "Saya balik dulu.",
            TextPolicy.adaptToContext("Saya balik dulu.", beforeCursor = "Jumpa esok. "),
        )
        assertEquals(
            "Saya balik dulu.",
            TextPolicy.adaptToContext("Saya balik dulu.", beforeCursor = "Apa khabar? "),
        )
        assertEquals(
            "Saya balik dulu.",
            TextPolicy.adaptToContext("Saya balik dulu.", beforeCursor = "Jumpa esok\n"),
        )
        assertEquals(
            "Saya balik dulu.",
            TextPolicy.adaptToContext("Saya balik dulu.", beforeCursor = "Jumpa esok\n  "),
        )
        assertEquals(
            "Saya balik dulu.",
            TextPolicy.adaptToContext("Saya balik dulu.", beforeCursor = ""),
        )
    }

    @Test
    fun continuesMidSentenceAfterCommasAndColons() {
        assertEquals(
            " saya cuti.",
            TextPolicy.adaptToContext("Saya cuti.", beforeCursor = "Esok,"),
        )
        assertEquals(
            "saya cuti.",
            TextPolicy.adaptToContext("Saya cuti.", beforeCursor = "Esok, "),
        )
        assertEquals(
            "beli roti.",
            TextPolicy.adaptToContext("Beli roti.", beforeCursor = "Senarai: "),
        )
    }

    @Test
    fun preservesEnglishIAndAcronymsWhileLowercasingMalayWords() {
        assertEquals(
            " I think so.",
            TextPolicy.adaptToContext("I think so.", beforeCursor = "Actually"),
        )
        assertEquals(
            " I'm ready.",
            TextPolicy.adaptToContext("I'm ready.", beforeCursor = "Yes"),
        )
        assertEquals(
            " KLCC.",
            TextPolicy.adaptToContext("KLCC.", beforeCursor = "Jumpa di"),
        )
        assertEquals(
            " ia bagus.",
            TextPolicy.adaptToContext("Ia bagus.", beforeCursor = "Ya"),
        )
        assertEquals(
            " ini rumah.",
            TextPolicy.adaptToContext("Ini rumah.", beforeCursor = "Ya"),
        )
    }

    @Test
    fun respectsOpeningBracketsQuotesAndHashtags() {
        assertEquals(
            "Contohnya.",
            TextPolicy.adaptToContext("Contohnya.", beforeCursor = "("),
        )
        assertEquals(
            "Baiklah.",
            TextPolicy.adaptToContext("Baiklah.", beforeCursor = "Dia kata \""),
        )
        assertEquals(
            " semalam.",
            TextPolicy.adaptToContext("Semalam.", beforeCursor = "Dia kata \"baik\""),
        )
        assertEquals(
            "travel",
            TextPolicy.adaptToContext("Travel", beforeCursor = "#"),
        )
    }

    @Test
    fun doesNotInsertSpaceBeforeClosingPunctuation() {
        assertEquals(
            ", okay.",
            TextPolicy.adaptToContext(", okay.", beforeCursor = "Baiklah"),
        )
    }

    @Test
    fun stripsSingleTrailingPeriodInSearchOrUrlFields() {
        assertEquals(
            "Nasi lemak",
            TextPolicy.adaptToContext("Nasi lemak.", beforeCursor = "", stripTrailingPeriod = true),
        )
        assertEquals(
            "Cuaca hari ini?",
            TextPolicy.adaptToContext("Cuaca hari ini?", beforeCursor = "", stripTrailingPeriod = true),
        )
        assertEquals(
            "Wait...",
            TextPolicy.adaptToContext("Wait...", beforeCursor = "", stripTrailingPeriod = true),
        )
        assertEquals(
            "",
            TextPolicy.adaptToContext(".", beforeCursor = "hello", stripTrailingPeriod = true),
        )
    }
}
