package dev.liltorch.mobile.data.imageint

import dev.liltorch.mobile.domain.imageint.ReceiptFields

/**
 * Deterministic receipt field extractor operating purely on recognized OCR text.
 * Never fabricates missing amounts or dates.
 */
object ReceiptParser {

    private val dateRegex = Regex("""\b(\d{1,2}[/-]\d{1,2}[/-]\d{2,4}|\d{4}[/-]\d{1,2}[/-]\d{1,2})\b""")
    private val totalRegex = Regex("""(?i)\b(?:grand\s+total|total\s+due|amount\s+due|total)\s*[:\-]?\s*([₹$€£]|INR|USD)?\s*([\d,]+\.\d{2}|\d+)""")
    private val taxRegex = Regex("""(?i)\b(?:gst|vat|tax|cgst|sgst)\s*[:\-]?\s*([₹$€£]|INR|USD)?\s*([\d,]+\.\d{2}|\d+)""")

    fun parse(ocrText: String): ReceiptFields {
        val lines = ocrText.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return ReceiptFields()

        val vendor = lines.firstOrNull { line ->
            line.any { it.isLetter() } && !line.lowercase().contains("receipt") &&
                !line.lowercase().contains("invoice") && line.length in 3..48
        }
        val date = lines.firstNotNullOfOrNull { dateRegex.find(it)?.value }

        val totalMatch = lines.asReversed().firstNotNullOfOrNull { totalRegex.find(it) }
        val taxMatch = lines.asReversed().firstNotNullOfOrNull { taxRegex.find(it) }

        val currency = totalMatch?.groups?.get(1)?.value
            ?: taxMatch?.groups?.get(1)?.value
            ?: when {
                ocrText.contains("₹") || ocrText.contains("INR", ignoreCase = true) -> "₹"
                ocrText.contains("$") -> "$"
                ocrText.contains("€") -> "€"
                ocrText.contains("£") -> "£"
                else -> null
            }

        return ReceiptFields(
            vendor = vendor,
            date = date,
            total = totalMatch?.groups?.get(2)?.value,
            tax = taxMatch?.groups?.get(2)?.value,
            currencySymbol = currency,
            lineCount = lines.size
        )
    }

    fun formatSummary(fields: ReceiptFields): String {
        val parts = mutableListOf<String>()
        fields.vendor?.let { parts += "Vendor: $it" }
        fields.date?.let { parts += "Date: $it" }
        fields.tax?.let { parts += "Tax: ${fields.currencySymbol.orEmpty()}$it" }
        fields.total?.let { parts += "Total: ${fields.currencySymbol.orEmpty()}$it" }
        return if (parts.isEmpty()) "No structured receipt fields confidently matched."
        else parts.joinToString(" • ")
    }
}
