package com.tripplanner

import com.tripplanner.data.limitInput
import com.tripplanner.data.symbolCount
import com.tripplanner.data.takeSymbols
import kotlin.test.Test
import kotlin.test.assertEquals

/** Пределы ввода считаются в символах Unicode — так же, как их считает сервер. */
class LimitsTest {
    private val emoji = "\uD83D\uDE00"

    @Test
    fun emojiIsOneSymbolAndIsNeverSplit() {
        assertEquals(0, "".symbolCount())
        assertEquals(3, "a${emoji}b".symbolCount())
        assertEquals("a$emoji", "a${emoji}b".takeSymbols(2))
        assertEquals("a", "a${emoji}b".takeSymbols(1))
        assertEquals(emoji.repeat(200), limitInput("", emoji.repeat(200), 200))
        assertEquals(emoji.repeat(200), limitInput("", emoji.repeat(201), 200))
    }

    @Test
    fun onlyTheInsertedPieceIsCut() {
        // Вставка в середину не съедает конец уже набранного.
        assertEquals("abXYcd", limitInput("abcd", "abXYZcd", 6))
        assertEquals("abcd", limitInput("abcd", "abXcd", 4))
    }

    @Test
    fun tooLongSavedTextCanOnlyBeShortened() {
        assertEquals("abcdefg", limitInput("abcdefgh", "abcdefg", 4))
        assertEquals("abcdefgh", limitInput("abcdefgh", "abcdefghi", 4))
        assertEquals("abc", limitInput("abcdefgh", "abc", 4))
    }
}
