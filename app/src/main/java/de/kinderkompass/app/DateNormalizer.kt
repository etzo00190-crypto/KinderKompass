package de.kinderkompass.app

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.Duration
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Vereinheitlicht Datumsangaben aus OCR und manueller Eingabe.
 * Cloud-Datumsfelder werden immer als ISO-Datum (yyyy-MM-dd) gespeichert.
 */
internal object DateNormalizer {
    private val patterns = listOf(
        "d.M.uuuu",
        "dd.MM.uuuu",
        "uuuu-MM-dd",
        "d.M.uu",
        "dd.MM.yy"
    )
    private val germanMonths = mapOf(
        "januar" to 1, "februar" to 2, "märz" to 3, "maerz" to 3,
        "april" to 4, "mai" to 5, "juni" to 6, "juli" to 7,
        "august" to 8, "september" to 9, "oktober" to 10,
        "november" to 11, "dezember" to 12
    )

    fun parse(value: String): LocalDate? {
        val text = value.trim().replace(Regex("""^(?i)(am|den)\s+"""), "")
        if (text.isEmpty()) return null

        for (pattern in patterns) {
            try {
                return LocalDate.parse(text, DateTimeFormatter.ofPattern(pattern, Locale.GERMAN))
            } catch (_: Exception) {
                // Nächstes bekanntes Eingabeformat versuchen.
            }
        }

        val named = Regex(
            """^(\d{1,2})\.?\s+([\p{L}]+)(?:\s+(20\d{2}))?$""",
            RegexOption.IGNORE_CASE
        ).matchEntire(text)
        val reverseNamed = Regex(
            """^([\p{L}]+)\s+(\d{1,2})(?:,?\s+(20\d{2}))?$""",
            RegexOption.IGNORE_CASE
        ).matchEntire(text)
        val day: Int
        val month: Int
        val year: Int?
        if (named != null) {
            day = named.groupValues[1].toIntOrNull() ?: return null
            month = germanMonths[named.groupValues[2].lowercase(Locale.GERMAN)] ?: return null
            year = named.groupValues[3].toIntOrNull()
        } else if (reverseNamed != null) {
            month = germanMonths[reverseNamed.groupValues[1].lowercase(Locale.GERMAN)] ?: return null
            day = reverseNamed.groupValues[2].toIntOrNull() ?: return null
            year = reverseNamed.groupValues[3].toIntOrNull()
        } else {
            val short = Regex("""^(\d{1,2})\.(\d{1,2})\.?$""").matchEntire(text)
                ?: return null
            val shortDay = short.groupValues[1].toIntOrNull() ?: return null
            val shortMonth = short.groupValues[2].toIntOrNull() ?: return null
            return nextValidDate(shortDay, shortMonth, null)
        }
        return nextValidDate(day, month, year)
    }

    private fun nextValidDate(day: Int, month: Int, year: Int?): LocalDate? = try {
        if (year != null) LocalDate.of(year, month, day)
        else {
            val today = LocalDate.now()
            var candidate = LocalDate.of(today.year, month, day)
            if (candidate.isBefore(today)) candidate = candidate.plusYears(1)
            candidate
        }
    } catch (_: Exception) {
        null
    }

    fun nextRecurringDate(value: String, recurrence: String): String? {
        val current = parse(value) ?: return null
        val next = when (recurrence) {
            "weekly" -> current.plusWeeks(1)
            "monthly" -> {
                val nextMonth = current.plusMonths(1)
                if (current.dayOfMonth == current.lengthOfMonth()) nextMonth.withDayOfMonth(nextMonth.lengthOfMonth())
                else nextMonth
            }
            "yearly" -> current.plusYears(1)
            else -> return null
        }
        return next.format(DateTimeFormatter.ofPattern("dd.MM.uuuu"))
    }

    /** Gibt für heute bereits verstrichene 09:00-Uhr-Erinnerungen sofort frei.
     * Vergangene Erinnerungstage bleiben dagegen bewusst ohne Nachholbenachrichtigung.
     */
    fun reminderDelayMillis(reminderDate: LocalDate, now: LocalDateTime): Long? {
        if (reminderDate.isBefore(now.toLocalDate())) return null
        val trigger = LocalDateTime.of(reminderDate, LocalTime.of(9, 0))
        return Duration.between(now, trigger).toMillis().coerceAtLeast(0L)
    }

    fun toIsoDate(value: String): String? =
        parse(value)?.format(DateTimeFormatter.ISO_LOCAL_DATE)
}
