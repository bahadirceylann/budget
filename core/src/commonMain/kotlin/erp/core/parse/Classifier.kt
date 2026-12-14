package erp.core.parse

import erp.core.model.Money
import erp.core.model.TxType
import erp.core.text.TrText

/** Açıklama ve tutar işaretine göre işlem türünü tahmin eder. */
object Classifier {
    fun classify(description: String, amount: Money): TxType {
        val f = TrText.fold(description)
        return when {
            "KKDF" in f || "BSMV" in f -> TxType.TAX
            WORD_FAIZ.containsMatchIn(f) -> TxType.INTEREST
            amount.isNegative && ("ODEME" in f || "DEME -" in f || "AKTARIM" in f || "TESEKKUR" in f) -> TxType.PAYMENT
            amount.isNegative -> TxType.REFUND
            "NAKIT AVANS" in f || "NAKIT CEKIM" in f -> TxType.CASH_ADVANCE
            // Yalnızca kartın kendi aidatı ücret sayılır; "SITE AIDATI" gibi kartla ödenen aidatlar fatura/alışveriştir
            // "KART" ayrı kelime olmalı: "KARTAL OTOPARK UCRETI" kart ücreti değildir
            ("UCRET" in f || "AIDAT" in f) && (WORD_KART.containsMatchIn(f) || "YILLIK" in f) -> TxType.FEE
            else -> TxType.PURCHASE
        }
    }

    /** Kelime başında "FAIZ" ("FAIZ", "FAIZI", "GECIKME FAIZI"); "RIFAIZADE" gibi işyeri adlarında değil. */
    private val WORD_FAIZ = Regex("""(^|[^A-Z0-9])FAIZ""")
    private val WORD_KART = Regex("""(^|[^A-Z0-9])KART([^A-Z0-9]|I\b|$)""")
}
