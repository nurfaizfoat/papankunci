package com.nurfaizfoat.scicomkeyboard

import org.junit.Assert.assertEquals
import org.junit.Test

class DictationModeTest {

    @Test
    fun pushToTalkIsTheDefault() {
        assertEquals(DictationMode.PUSH_TO_TALK, DictationMode.fromStoredValue(null))
        assertEquals(DictationMode.PUSH_TO_TALK, DictationMode.fromStoredValue(""))
    }

    @Test
    fun recognisesStoredNames() {
        assertEquals(DictationMode.PUSH_TO_TALK, DictationMode.fromStoredValue("PUSH_TO_TALK"))
        assertEquals(DictationMode.LIVE, DictationMode.fromStoredValue("LIVE"))
    }

    @Test
    fun unknownValuesFallBackToPushToTalk() {
        assertEquals(DictationMode.PUSH_TO_TALK, DictationMode.fromStoredValue("live_words"))
    }

    @Test
    fun modesUseDifferentModels() {
        assertEquals(ModelVariant.OFFLINE_V6, DictationMode.PUSH_TO_TALK.model)
        assertEquals(ModelVariant.STREAMING_320, DictationMode.LIVE.model)
    }
}
