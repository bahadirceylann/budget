package erp.core

import erp.core.model.Money
import kotlin.test.Test
import kotlin.test.assertEquals

class MoneyTest {
    @Test fun parsesTurkishFormat() {
        assertEquals(123456L, Money.parseTr("1.234,56").minor)
        assertEquals(-898540L, Money.parseTr("-8.985,40").minor)
        assertEquals(99L, Money.parseTr(",99").minor)
        assertEquals(1500L, Money.parseTr("15,00").minor)
    }
    @Test fun parsesEnglishFormat() = assertEquals(138461L, Money.parseEn("1,384.61").minor)
    @Test fun formats() {
        assertEquals("12.439,10 TL", Money(1243910).format())
        assertEquals("-1.449,98 TL", Money(-144998).format())
        assertEquals("0,05 TL", Money(5).format())
    }
}

class MerchantTest {
    @Test fun normalizes() {
        assertEquals("Amazon", erp.core.analysis.MerchantNormalizer.normalize("IYZICO/AMAZON TURKEY PE ISTANBUL TR"))
        assertEquals("Esinti Cafe", erp.core.analysis.MerchantNormalizer.normalize("ESİNTİ CAFE ANKARA TR"))
        assertEquals("Esinti Cafe", erp.core.analysis.MerchantNormalizer.normalize("ESINTI CAFE ANKARA TR"))
        assertEquals("Çatı Kafe", erp.core.analysis.MerchantNormalizer.normalize("ÇATI KAFE ANKARA TR"))
    }

    @Test fun turkishSuffixes() {
        assertEquals("1'i", erp.core.text.TrText.possessive(1))
        assertEquals("2'si", erp.core.text.TrText.possessive(2))
        assertEquals("4'ü", erp.core.text.TrText.possessive(4))
        assertEquals("6'sı", erp.core.text.TrText.possessive(6))
        assertEquals("9'u", erp.core.text.TrText.possessive(9))
        assertEquals("10'u", erp.core.text.TrText.possessive(10))
        assertEquals("20'si", erp.core.text.TrText.possessive(20))
        assertEquals("40'ı", erp.core.text.TrText.possessive(40))
        assertEquals("3,7'si", erp.core.text.TrText.possessive("3,7"))
        assertEquals("Çağrı'ya", erp.core.text.TrText.dative("Çağrı"))
        assertEquals("Ali'ye", erp.core.text.TrText.dative("Ali"))
        assertEquals("Ahmet'e", erp.core.text.TrText.dative("Ahmet"))
        assertEquals("Bahadır'a", erp.core.text.TrText.dative("Bahadır"))
    }
}
