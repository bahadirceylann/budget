package erp.core

import erp.core.budget.*
import erp.core.model.*
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

/** İkinci inceleme raporunun bütçe doğruluğu maddeleri (2.1, 2.2, 2.4). */
class BudgetAccuracyTest {
    private fun st(cut: LocalDate, due: LocalDate, nextCut: LocalDate? = null, nextDue: LocalDate? = null, txs: List<StatementTransaction> = emptyList()) =
        CardStatement(Bank.GARANTI, "8022", cut, due, Money(100_000), Money(20_000), Money(0),
            nextStatementDate = nextCut, nextDueDate = nextDue, transactions = txs)

    private fun inst(desc: String, minor: Long, cur: Int, total: Int, type: TxType = TxType.PURCHASE) =
        StatementTransaction(LocalDate(2026, 11, 2), desc, Money(minor), type, installment = Installment(cur, total, Money(minor * total)))

    private fun tx(desc: String, minor: Long, date: LocalDate = LocalDate(2026, 12, 2)) =
        StatementTransaction(date, desc, Money(minor), TxType.PURCHASE)

    // 2.1 ----------------------------------------------------------------------------------------------

    @Test fun finalAndSingleInstallmentsReduceWhatIsLeft() {
        val statement = st(LocalDate(2026, 12, 10), LocalDate(2026, 12, 20), txs = listOf(
            inst("TELEFON", 100_00, 2, 6), inst("BUZDOLABI", 200_00, 6, 6), inst("KULAKLIK", 50_00, 1, 1),
            inst("TELEFON", -100_00, 2, 6, TxType.REFUND),
        ))
        val data = UserData(incomes = listOf(Income("i", "Maaş", Money(10_000_00), 15)))
        val plan = BudgetPlanner.plan(LocalDate(2026, 12, 3), data, listOf(statement), listOf(statement)) { m, _ -> m }
        assertEquals(Money(250_00), plan.installments, "6/6 ve 1/1 bu ay ödenir, taksitli iade düşülür")
        assertEquals(Money(10_000_00 - 250_00), plan.leftToSpend)
    }

    // 2.2 ----------------------------------------------------------------------------------------------

    @Test fun genuineChangeToMonthEndIsKept() {
        // Kesim 31'den 28'e alındı: Ocak 28, Şubat 28. Aralık'taki 31 artık geçerli değil
        val h = listOf(
            st(LocalDate(2026, 12, 31), LocalDate(2027, 1, 11)),
            st(LocalDate(2027, 1, 28), LocalDate(2027, 2, 8)),
            st(LocalDate(2027, 2, 28), LocalDate(2027, 3, 10)),
        )
        assertEquals(28, CardSchedule.derive(h).cutDay)
    }

    @Test fun banksNextDatesDecide() {
        // Tek ekstre ay sonunda: banka bir sonraki kesimi 28 Mart diyorsa gün 28, 31 Mart diyorsa 31
        val feb = LocalDate(2027, 2, 28)
        assertEquals(28, CardSchedule.derive(st(feb, LocalDate(2027, 3, 10), LocalDate(2027, 3, 28), LocalDate(2027, 4, 7))).cutDay)
        assertEquals(31, CardSchedule.derive(st(feb, LocalDate(2027, 3, 10), LocalDate(2027, 3, 31), LocalDate(2027, 4, 12))).cutDay)
        // Kesim tarihi değiştirildiyse bankanın yeni tarihi, eski ekstre gününden önce gelir
        val older = st(LocalDate(2026, 11, 10), LocalDate(2026, 11, 20))
        val latest = st(LocalDate(2026, 12, 10), LocalDate(2026, 12, 21), LocalDate(2027, 1, 15), LocalDate(2027, 1, 25))
        assertEquals(CardCycle(15, 25), CardSchedule.derive(listOf(older, latest)))
    }

    @Test fun mondayDueIsGenuineWhenThePreviousPeriodSaysSo() {
        // 21 Aralık Pazartesi; önceki dönem de 21: gerçek gün 21 (eski bir dönemde 20 görülmüş olsa da)
        val h = listOf(
            st(LocalDate(2026, 10, 10), LocalDate(2026, 10, 20)),
            st(LocalDate(2026, 11, 10), LocalDate(2026, 11, 21)),
            st(LocalDate(2026, 12, 10), LocalDate(2026, 12, 21)),
        )
        assertEquals(21, CardSchedule.derive(h).dueDay)
    }

    // 2.4 ----------------------------------------------------------------------------------------------

    @Test fun transactionsAreListedOnceButRealRepeatsStay() {
        val coffee = tx("KAHVE", 50_00)
        val market = tx("MARKET", 300_00)
        val live = st(LocalDate(2026, 12, 5), LocalDate(2026, 12, 15), txs = listOf(coffee, market)).copy(liveOf = "GARANTI-8022")
        val real = st(LocalDate(2026, 12, 10), LocalDate(2026, 12, 20), txs = listOf(coffee, coffee, market))
        val rows = BudgetPlanner.uniqueTransactionRows(listOf(live, real))
        assertEquals(listOf("KAHVE", "KAHVE", "MARKET"), rows.map { it.second.description }.sorted(), "aynı gün iki kahve iki işlemdir")
        assertEquals(setOf(real), rows.map { it.first }.toSet(), "gerçek ekstredeki satır tutulur")
    }
}
