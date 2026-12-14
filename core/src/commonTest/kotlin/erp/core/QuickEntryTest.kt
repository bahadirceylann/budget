package erp.core

import erp.core.budget.*
import erp.core.model.Money
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class QuickEntryTest {
    @Test fun parsesNameAndAmount() {
        assertEquals(QuickEntry("Netflix", Money(22999), Currency.TRY, null), QuickEntry.parse("netflix 229,99"))
        assertEquals(QuickEntry("Elektrik faturası", Money(85000), Currency.TRY, null), QuickEntry.parse("elektrik faturası 850 tl"))
        assertEquals(QuickEntry("ChatGPT", Money(2000), Currency.USD, Cycle.YEARLY), QuickEntry.parse("ChatGPT 20 usd yıllık"))
        assertEquals(Money(123456), QuickEntry.parse("Kira 1.234,56")!!.amount)
        assertEquals(Money(123456), QuickEntry.parse("Kira 1234.56")!!.amount)
    }

    @Test fun rejectsIncomplete() {
        assertNull(QuickEntry.parse("netflix"))
        assertNull(QuickEntry.parse("850"))
        assertNull(QuickEntry.parse("netflix 0"))
    }

    @Test fun guessesBillType() {
        assertEquals(BillType.WATER, guessBillType("ASKİ su"))
        assertEquals(BillType.GAS, guessBillType("Başkent Doğalgaz"))
        assertEquals(BillType.ELECTRICITY, guessBillType("elektrik"))
        assertEquals(BillType.PHONE, guessBillType("Turkcell"))
        assertNull(guessBillType("Netflix"))
    }
}
