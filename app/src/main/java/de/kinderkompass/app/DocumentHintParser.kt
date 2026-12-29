package de.kinderkompass.app

internal data class DocumentHints(
    val dates: List<String>,
    val amounts: List<String>,
    val actionLines: List<String>,
    val urgentLines: List<String> = emptyList(),
    val paymentLines: List<String> = emptyList()
)

internal object DocumentHintParser {
    private val dateRegex = Regex("""\b\d{1,2}\.\d{1,2}\.(?:20\d{2}|\d{2})\b""")
    private val amountRegex = Regex("""(?:\d{1,3}(?:\.\d{3})*(?:,\d{1,2})?\s?(?:€|EUR)|(?:€|EUR)\s?\d{1,3}(?:\.\d{3})*(?:,\d{1,2})?)""", RegexOption.IGNORE_CASE)
    private val actionWords = listOf(
        "mitbringen", "abgeben", "bezahlen", "überweisen", "unterschreiben",
        "zurückgeben", "anmelden", "anmeldung", "frist", "bitte bis",
        "einreichen", "ausfüllen", "mitgeben", "zahlung"
    )

    fun parse(text: String): DocumentHints {
        val dates = dateRegex.findAll(text).map { it.value }.distinct().toList()
        val amounts = amountRegex.findAll(text).map { it.value.trim() }.distinct().toList()
        val actions = text.lineSequence()
            .map { it.trim().replace(Regex("""\s+"""), " ") }
            .filter { line -> line.length in 8..220 && actionWords.any { line.contains(it, ignoreCase = true) } }
            .distinct()
            .take(12)
            .toList()
        val urgentWords = listOf("dringend", "sofort", "spätestens", "frist", "letzter termin", "bis zum", "nicht vergessen")
        val paymentWords = listOf("bezahlen", "überweisen", "zahlung", "zahlungsfrist", "kostenbeitrag", "betrag", "geld mitgeben")
        val urgent = actions.filter { line -> urgentWords.any { line.contains(it, ignoreCase = true) } }
        val payments = actions.filter { line -> paymentWords.any { line.contains(it, ignoreCase = true) } }
        return DocumentHints(dates, amounts, actions, urgent, payments)
    }
}
