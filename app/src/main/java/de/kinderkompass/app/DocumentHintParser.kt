package de.kinderkompass.app

internal data class DocumentHints(
    val dates: List<String>,
    val amounts: List<String>,
    val actionLines: List<String>,
    val urgentLines: List<String> = emptyList(),
    val paymentLines: List<String> = emptyList()
)

internal object DocumentHintParser {
    private val datePatterns = listOf(
        Regex("""\\b\\d{1,2}\\.\\d{1,2}\\.(?:20\\d{2}|\\d{2})?\\b"""),
        Regex("""\\b\\d{1,2}\\.\\d{1,2}\\.?(?=\\s|$|[,;])"""),
        Regex("""\\b(?:am\\s+)?\\d{1,2}\\.?\\s+(?:Januar|Februar|März|Maerz|April|Mai|Juni|Juli|August|September|Oktober|November|Dezember)(?:\\s+20\\d{2})?\\b""", RegexOption.IGNORE_CASE),
        Regex("""\\b(?:Januar|Februar|März|Maerz|April|Mai|Juni|Juli|August|September|Oktober|November|Dezember)\\s+\\d{1,2}(?:,?\\s+20\\d{2})?\\b""", RegexOption.IGNORE_CASE)
    )
    private val amountRegex = Regex(
        """(?:\\d{1,3}(?:\\.\\d{3})*(?:,\\d{1,2})?\\s?(?:€|EUR)|(?:€|EUR)\\s?\\d{1,3}(?:\\.\\d{3})*(?:,\\d{1,2})?)""",
        RegexOption.IGNORE_CASE
    )
    private val actionWords = listOf(
        "mitbringen", "mitzubringen", "abgeben", "abgabe", "bezahlen", "überweisen",
        "unterschreiben", "zurückgeben", "anmelden", "anmeldung", "frist", "bitte bis",
        "einreichen", "ausfüllen", "mitgeben", "zahlung", "rückmeldung", "rücklauf",
        "wechselkleidung", "turnsachen", "sportsachen", "badezeug", "brotzeit",
        "impfpass", "untersuchungsheft", "formular", "zettel", "ausflug"
    )
    private val urgentWords = listOf(
        "dringend", "sofort", "spätestens", "frist", "letzter termin", "bis zum",
        "bis spätestens", "nicht vergessen", "fristgerecht", "letztmalig", "morgen"
    )
    private val paymentWords = listOf(
        "bezahlen", "überweisen", "zahlung", "zahlungsfrist", "kostenbeitrag",
        "betrag", "geld mitgeben", "elternbeitrag", "ausflugskosten", "materialgeld",
        "kontoinhaber", "iban", "verwendungszweck"
    )

    fun parse(text: String): DocumentHints {
        val normalized = text
            .replace('\\u00A0', ' ')
            .replace(Regex("""[ \\t]+"""), " ")
        val dates = datePatterns.flatMap { pattern ->
            pattern.findAll(normalized).map { it.value.trim().removePrefix("am ") }.toList()
        }.distinct()
        val amounts = amountRegex.findAll(normalized).map { it.value.trim() }.distinct()

        // OCR trennt Überschriften und Satzteile oft in einzelne Zeilen. Zeilen werden
        // deshalb zusätzlich als kurze Abschnitte ausgewertet, ohne den Originaltext zu verändern.
        val lines = normalized
            .lineSequence()
            .map { it.trim().replace(Regex("""\\s+"""), " ") }
            .filter { it.length in 5..260 }
            .toList()
        val candidates = (lines + normalized.split(Regex("""(?<=[.!?])\\s+""")))
            .map { it.trim() }
            .filter { it.length in 8..260 }
        val actions = candidates
            .filter { line -> actionWords.any { line.contains(it, ignoreCase = true) } }
            .distinct()
            .take(20)
        val urgent = candidates
            .filter { line -> urgentWords.any { line.contains(it, ignoreCase = true) } }
            .distinct()
            .take(12)
        val payments = candidates
            .filter { line -> paymentWords.any { line.contains(it, ignoreCase = true) } }
            .distinct()
            .take(12)
        val allActions = (actions + urgent + payments).distinct().take(24)
        return DocumentHints(dates, amounts, allActions, urgent, payments)
    }
}
