package com.hassasin.music

import org.junit.Assert.assertEquals
import org.junit.Test

class AbcTest {
    @Test fun accentsQuotesAndTrackNumbersSortByLetter() {
        val titles = listOf("Zaalima", "Ābhi Na Jao", "\u201CChaiyya\u201D", "02 Taal Se Taal", "éxito", "zara", "Bekhayali", "\u0924\u0941\u092E")
        val sorted = Abc.sort(titles, { Abc.title(it) })
        assertEquals(listOf("02 Taal Se Taal", "Ābhi Na Jao", "Bekhayali", "\u201CChaiyya\u201D", "éxito", "Zaalima", "zara", "\u0924\u0941\u092E"), sorted)
    }
    @Test fun blankNamesGoLast() {
        assertEquals(listOf("a", "b", ""), Abc.sort(listOf("", "b", "a"), { it }))
    }
}
