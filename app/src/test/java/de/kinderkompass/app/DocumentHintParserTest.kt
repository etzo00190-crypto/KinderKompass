package de.kinderkompass.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentHintParserTest {
    @Test
    fun extractsDateFromTheSameActionLine() {
        val dates = DocumentHintParser.datesInLine("Bitte den Ausflug bis 12.01.2027 bezahlen.")
        assertEquals(listOf("12.01.2027"), dates)
    }

    @Test
    fun doesNotBorrowDateFromAnotherLine() {
        val actionLine = "Bitte Sportsachen mitbringen."
        val unrelatedLine = "Der Elternabend findet am 18.01.2027 statt."

        assertTrue(DocumentHintParser.datesInLine(actionLine).isEmpty())
        assertEquals(listOf("18.01.2027"), DocumentHintParser.datesInLine(unrelatedLine))
    }

    @Test
    fun supportsShortGermanDates() {
        assertEquals(listOf("5.2."), DocumentHintParser.datesInLine("Rückmeldung bitte bis 5.2. abgeben."))
    }

    @Test
    fun parserKeepsActionAndUrgencyHints() {
        val hints = DocumentHintParser.parse("Bitte das Formular spätestens bis 12.01.2027 unterschreiben.")

        assertTrue(hints.actionLines.any { it.contains("Formular", ignoreCase = true) })
        assertTrue(hints.urgentLines.any { it.contains("spätestens", ignoreCase = true) })
        assertEquals(listOf("12.01.2027"), DocumentHintParser.datesInLine(hints.actionLines.first { it.contains("Formular", ignoreCase = true) }))
    }
    @Test
    fun monthlyRecurrenceKeepsEndOfMonthInsteadOfDriftingEarlier() {
        assertEquals("28.02.2027", DateNormalizer.nextRecurringDate("31.01.2027", "monthly"))
        assertEquals("31.03.2027", DateNormalizer.nextRecurringDate("28.02.2027", "monthly"))
    }

}
