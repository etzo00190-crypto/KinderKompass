package de.kinderkompass.app

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class DateNormalizerTest {
    @Test
    fun parsesEnglishMonthFirstDate() {
        assertEquals(LocalDate.of(2027, 1, 18), DateNormalizer.parse("January 18, 2027"))
    }

    @Test
    fun parsesEnglishDayFirstDate() {
        assertEquals(LocalDate.of(2027, 1, 18), DateNormalizer.parse("18 January 2027"))
    }

    @Test
    fun parsesUsNumericDate() {
        assertEquals(LocalDate.of(2027, 1, 18), DateNormalizer.parse("01/18/2027"))
    }

    @Test
    fun parsesEnglishDateWithOnPrefix() {
        assertEquals(LocalDate.of(2027, 1, 18), DateNormalizer.parse("on January 18, 2027"))
    }
}
