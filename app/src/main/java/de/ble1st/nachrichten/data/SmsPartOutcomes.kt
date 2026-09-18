package de.ble1st.nachrichten.data

enum class PartsOutcome { PENDING, SUCCEEDED, FAILED }

enum class DeliveryReportResult { DELIVERED, PENDING, FAILED }

object SmsPartOutcomes {
    /** Erst wenn jeder Teil 0 until [partCount] gemeldet hat, steht das Ergebnis fest; ein
     * einziger fehlgeschlagener Teil macht die ganze Nachricht fehlgeschlagen. */
    fun evaluate(partCount: Int, results: Map<Int, Boolean>): PartsOutcome {
        val count = partCount.coerceAtLeast(1)
        val relevant = results.filterKeys { it in 0 until count }
        if (relevant.size < count) return PartsOutcome.PENDING
        return if (relevant.values.all { it }) PartsOutcome.SUCCEEDED else PartsOutcome.FAILED
    }

    /** TP-Status (3GPP TS 23.040 9.2.3.15) bzw. CDMA-Fehlerklasse im oberen Wort. */
    fun classifyDeliveryStatus(format: String?, status: Int): DeliveryReportResult {
        if (format == "3gpp2") {
            return when (status ushr 16) {
                0 -> DeliveryReportResult.DELIVERED
                2 -> DeliveryReportResult.PENDING
                else -> DeliveryReportResult.FAILED
            }
        }
        return when (status) {
            in 0x00..0x1F -> DeliveryReportResult.DELIVERED
            in 0x20..0x3F -> DeliveryReportResult.PENDING
            else -> DeliveryReportResult.FAILED
        }
    }
}
