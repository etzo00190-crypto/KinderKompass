package de.kinderkompass.app

import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReminderSchedulingTest {
    @Test
    fun reminderForTodayAfterNineRunsImmediately() {
        assertEquals(0L, DateNormalizer.reminderDelayMillis(
            LocalDate.of(2026, 12, 30), LocalDateTime.of(2026, 12, 30, 14, 0)
        ))
    }

    @Test
    fun reminderForTodayBeforeNineWaitsUntilNine() {
        assertEquals(60L * 60L * 1000L, DateNormalizer.reminderDelayMillis(
            LocalDate.of(2026, 12, 30), LocalDateTime.of(2026, 12, 30, 8, 0)
        ))
    }

    @Test
    fun reminderFromAnEarlierDayIsNotSentLate() {
        assertNull(DateNormalizer.reminderDelayMillis(
            LocalDate.of(2026, 12, 29), LocalDateTime.of(2026, 12, 30, 14, 0)
        ))
    }
}
