package de.kinderkompass.app

import java.time.LocalDate
import java.time.format.DateTimeFormatter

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

    fun parse(value: String): LocalDate? {
        val text = value.trim()
        if (text.isEmpty()) return null

        for (pattern in patterns) {
            try {
                return LocalDate.parse(text, DateTimeFormatter.ofPattern(pattern))
            } catch (_: Exception) {
                // Nächstes bekanntes Eingabeformat versuchen.
            }
        }

        // Jahreslose OCR-Daten wie 5.2. werden dem nächsten passenden Datum zugeordnet.
        val short = Regex("""^(\d{1,2})\.(\d{1,2})\.?$""").matchEntire(text)
            ?: return null
        val day = short.groupValues[1].toIntOrNull() ?: return null
        val month = short.groupValues[2].toIntOrNull() ?: return null
        val today = LocalDate.now()
        return try {
            var candidate = LocalDate.of(today.year, month, day)
            if (candidate.isBefore(today)) candidate = candidate.plusYears(1)
            candidate
        } catch (_: Exception) {
            null
        }
    }

    fun toIsoDate(value: String): String? =
        parse(value)?.format(DateTimeFormatter.ISO_LOCAL_DATE)
}
