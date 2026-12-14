package erp.core.db

import app.cash.sqldelight.db.SqlDriver
import erp.core.backup.BackupPayload
import erp.core.backup.RestoreResult
import erp.core.budget.BillType
import erp.core.budget.Currency
import erp.core.budget.Cycle
import erp.core.budget.Participant
import erp.core.budget.PricePoint
import erp.core.budget.SplitMode
import erp.core.budget.SubscriptionCategory
import erp.core.budget.UserData
import erp.core.budget.CardPayment
import erp.core.budget.Income
import erp.core.budget.SpendCategory
import erp.core.budget.TxNote
import erp.core.budget.CardCycle
import erp.core.budget.GoalCategory
import erp.core.budget.GoalDeposit
import erp.core.budget.GoalPriority
import erp.core.budget.GoalStatus
import erp.core.budget.PurchaseGoal
import erp.core.budget.AccountKind
import erp.core.budget.BankAccount
import erp.core.budget.CashEntry
import erp.core.budget.CashKind
import erp.core.budget.HoldingKind
import erp.core.budget.NetWorthSnapshot
import erp.core.budget.SaleItem
import erp.core.budget.SaleStatus
import erp.core.budget.ShoppingItem
import erp.core.model.*
import erp.core.parse.StatementParsers
import kotlinx.datetime.LocalDate
import erp.core.budget.Bill as DomainBill
import erp.core.budget.Holding as DomainHolding
import erp.core.budget.Person as DomainPerson
import erp.core.budget.Settlement as DomainSettlement
import erp.core.budget.Subscription as DomainSubscription
import erp.core.budget.rekey

/** Ekstreler ve bütçe verileri için veritabanı erişimi. Tüm yazmalar tek bir işlem (transaction) içinde yapılır. */
class ErpRepository(private val driver: SqlDriver) {
    private val db = ErpDatabase(driver)

    /** Bağlantıyı kapatır (uygulama kapanırken: WAL işlenir, dosya kilidi bırakılır). */
    fun close() = driver.close()
    private val st = db.statementQueries
    private val bq = db.budgetQueries
    private val pq = db.planQueries
    private val gq = db.goalQueries
    private val aq = db.assetsQueries

    // ---------- Ekstreler ----------

    fun statementId(s: CardStatement) = s.storageKey()

    fun saveStatement(s: CardStatement, rawText: String, importedAt: String) = db.transaction { writeStatement(s, rawText, importedAt) }

    private fun writeStatement(s: CardStatement, rawText: String, importedAt: String) {
        val id = statementId(s)
        st.upsertStatement(
            Card_statement(
                id, s.bank.name, s.cardLast4, s.statementDate.toString(), s.dueDate.toString(),
                s.totalDebt.minor, s.minimumPayment.minor, s.previousBalance.minor,
                s.creditLimit?.minor, s.availableLimit?.minor,
                s.nextStatementDate?.toString(), s.nextDueDate?.toString(),
                s.rates?.purchaseMonthly, s.rates?.cashAdvanceMonthly, s.rates?.purchaseLateMonthly, s.rates?.cashAdvanceLateMonthly,
                s.minimumPaymentRatePercent, s.monthlyInstallmentTotal?.minor, s.remainingInstallmentTotal?.minor,
                rawText, StatementParsers.VERSION.toLong(), importedAt,
            )
        )
        st.deleteTransactionsOf(id)
        s.transactions.forEachIndexed { i, t ->
            st.insertTransaction(
                Card_transaction(
                    id, i.toLong(), t.date.toString(), t.description, t.amount.minor, t.type.name,
                    t.installment?.current?.toLong(), t.installment?.total?.toLong(), t.installment?.totalAmount?.minor,
                    t.foreign?.amount, t.foreign?.currency, t.bankCategory, t.reward?.minor,
                )
            )
        }
    }

    /** Tüm ekstreler; işlemler tek sorguda çekilip ekstreye göre dağıtılır (ekstre başına ayrı sorgu yerine). */
    fun loadStatements(): List<CardStatement> {
        val txs = st.allTransactions().executeAsList().groupBy { it.statement_id }
        return st.allStatements().executeAsList().map { toStatement(it, txs[it.id].orEmpty()) }
    }

    // Bilinmeyen / bozuk enum adı (elle düzenleme, daha yeni sürüm) tüm açılışı çökertmesin: güvenli varsayılan
    private fun toStatement(row: Card_statement, txRows: List<Card_transaction> = st.transactionsOf(row.id).executeAsList()): CardStatement =
        CardStatement(
            bank = enumOrNull<Bank>(row.bank) ?: Bank.OTHER, cardLast4 = row.card_last4,
            statementDate = LocalDate.parse(row.statement_date), dueDate = LocalDate.parse(row.due_date),
            totalDebt = Money(row.total_debt), minimumPayment = Money(row.minimum_payment), previousBalance = Money(row.previous_balance),
            creditLimit = row.credit_limit?.let(::Money), availableLimit = row.available_limit?.let(::Money),
            nextStatementDate = row.next_statement_date?.let(LocalDate::parse), nextDueDate = row.next_due_date?.let(LocalDate::parse),
            rates = row.rate_purchase?.let { InterestRates(it, row.rate_cash ?: 0.0, row.rate_purchase_late ?: 0.0, row.rate_cash_late ?: 0.0) },
            minimumPaymentRatePercent = row.minimum_rate,
            monthlyInstallmentTotal = row.monthly_installment_total?.let(::Money),
            remainingInstallmentTotal = row.remaining_installment_total?.let(::Money),
            // Tabloda ayrı sütunu yok; canlı hareketlerin kartı saklanan ham metinde yazılı
            liveOf = erp.core.io.CsvStatementParser.liveOf(row.raw_text),
            transactions = txRows.map { t ->
                val current = t.installment_current
                val total = t.installment_total
                val fxAmount = t.foreign_amount
                val fxCurrency = t.foreign_currency
                StatementTransaction(
                    date = LocalDate.parse(t.date), description = t.description, amount = Money(t.amount), type = enumOrNull<TxType>(t.type) ?: TxType.PURCHASE,
                    installment = if (current != null && total != null)
                        Installment(current.toInt(), total.toInt(), Money(t.installment_amount ?: 0)) else null,
                    foreign = if (fxAmount != null && fxCurrency != null) ForeignAmount(fxAmount, fxCurrency) else null,
                    bankCategory = t.bank_category, reward = t.reward?.let(::Money),
                )
            },
        )

    /**
     * Eski okuyucu sürümüyle kaydedilmiş ekstreleri saklanan ham metinden yeniden ayrıştırır.
     * Ayrıştırılamayanlar olduğu gibi bırakılır. Güncellenen ekstre sayısını döner.
     */
    fun reparseOutdated(now: String): Int {
        val outdated = st.allStatements().executeAsList().filter { it.parser_version < StatementParsers.VERSION }
        if (outdated.isEmpty()) return 0
        val before = loadStatements().associateBy(::statementId)
        var count = 0
        db.transaction {
            val changes = mutableListOf<erp.core.budget.Rekey>()
            outdated.forEach { row ->
                val parsed = runCatching { StatementParsers.parse(row.raw_text) }.getOrNull() ?: return@forEach
                before[row.id]?.let { changes += erp.core.budget.Rekey.of(it, parsed) }
                if (statementId(parsed) != row.id) {
                    st.deleteTransactionsOf(row.id)
                    st.deleteStatement(row.id)
                }
                writeStatement(parsed, row.raw_text, now)
                count++
            }
            // Kart adı, durumu, kesim günü, ödemeler ve notlar eski anahtarlarla kalmasın (aynı işlemde taşınır)
            if (changes.any { !it.isEmpty }) {
                val data = loadUserData()
                val moved = data.rekey(changes)
                if (moved != data) saveUserData(moved, data)
                erp.core.budget.cardRenames(changes).forEach { (from, to) ->
                    listOf("card_label:", "card_state:").forEach { prefix ->
                        val v = bq.getMeta(prefix + from).executeAsOneOrNull() ?: return@forEach
                        if (bq.getMeta(prefix + to).executeAsOneOrNull() == null) bq.setMeta(prefix + to, v)
                        bq.deleteMeta(prefix + from)
                    }
                }
            }
        }
        return count
    }

    /**
     * Kimliği şimdiki kurala uymayan satırları (canlı hareketlerin eski "OTHER-son4-tarih" kimliği) yeniden adlandırır;
     * yoksa silme ve güncelleme yeni kimliği arar, eski satır hayalet olarak kalırdı. Düzeltilen satır sayısını döner.
     */
    fun normalizeStatementIds(): Int {
        val stale = st.allStatements().executeAsList().map { it to toStatement(it) }.filter { (row, s) -> row.id != statementId(s) }
        if (stale.isEmpty()) return 0
        db.transaction {
            stale.forEach { (row, s) ->
                st.deleteTransactionsOf(row.id)
                st.deleteStatement(row.id)
                writeStatement(s, row.raw_text, row.imported_at)
            }
        }
        return stale.size
    }

    fun statementCount() = st.countStatements().executeAsOne()

    /** Ekstrenin ne zaman yüklendiği ve hangi okuyucu sürümüyle işlendiği. */
    data class StatementInfo(val importedAt: String, val parserVersion: Int)

    fun statementInfo(): Map<String, StatementInfo> =
        st.statementInfo().executeAsList().associate { it.id to StatementInfo(it.imported_at, it.parser_version.toInt()) }

    fun rawText(id: String): String? = st.rawTextOf(id).executeAsOneOrNull()

    /** Ekstreyi ve işlemlerini siler. */
    fun deleteStatement(id: String) = db.transaction {
        st.deleteTransactionsOf(id)
        st.deleteStatement(id)
    }

    /** Saklanan ham metinden yeniden okur (okuyucu düzeltmelerinden sonra elle tetiklemek için). */
    fun reparse(id: String, now: String): CardStatement? {
        val raw = rawText(id) ?: return null
        val parsed = StatementParsers.parse(raw)
        db.transaction {
            if (statementId(parsed) != id) { st.deleteTransactionsOf(id); st.deleteStatement(id) }
            writeStatement(parsed, raw, now)
        }
        return parsed
    }

    // ---------- Bütçe verileri ----------

    fun loadUserData(): UserData {
        val prices = bq.allSubscriptionPrices().executeAsList().groupBy { it.subscription_id }
        val participants = bq.allBillParticipants().executeAsList().groupBy { it.bill_id }
        return UserData(
            people = bq.allPeople().executeAsList().map { DomainPerson(it.id, it.name) },
            subscriptions = bq.allSubscriptions().executeAsList().map { r ->
                DomainSubscription(
                    id = r.id, name = r.name, amount = Money(r.amount), currency = enumOrNull<Currency>(r.currency) ?: Currency.TRY, cycle = enumOrNull<Cycle>(r.cycle) ?: Cycle.MONTHLY,
                    renewalAnchor = LocalDate.parse(r.renewal_anchor), category = enumOrNull<SubscriptionCategory>(r.category) ?: SubscriptionCategory.OTHER,
                    paymentMethod = r.payment_method, active = r.active != 0L, matchText = r.match_text, note = r.note,
                    trialEnd = r.trial_end?.let(LocalDate::parse),
                    priceHistory = prices[r.id].orEmpty().map { PricePoint(LocalDate.parse(it.date), Money(it.amount)) },
                )
            },
            bills = bq.allBills().executeAsList().map { r ->
                DomainBill(
                    id = r.id, title = r.title, type = enumOrNull<BillType>(r.type) ?: BillType.OTHER, amount = Money(r.amount),
                    period = LocalDate.parse(r.period), dueDate = LocalDate.parse(r.due_date),
                    paidDate = r.paid_date?.let(LocalDate::parse), paidBy = r.paid_by, splitMode = enumOrNull<SplitMode>(r.split_mode) ?: SplitMode.EQUAL,
                    participants = participants[r.id].orEmpty().map { Participant(it.person_id, it.value_) },
                    consumption = r.consumption, note = r.note,
                )
            },
            settlements = bq.allSettlements().executeAsList().map {
                DomainSettlement(it.id, it.from_person, it.to_person, Money(it.amount), LocalDate.parse(it.date), it.note)
            },
            fxRates = bq.allFxRates().executeAsList().mapNotNull { r -> enumOrNull<Currency>(r.currency)?.let { it to r.rate } }.toMap(),
            dismissedSuggestions = bq.allDismissed().executeAsList().toSet(),
            incomes = pq.allIncomes().executeAsList().map { Income(it.id, it.name, Money(it.amount), it.day.toInt(), it.active != 0L, it.note) },
            budgets = pq.allBudgetLimits().executeAsList().mapNotNull { r -> enumOrNull<SpendCategory>(r.category)?.let { it to Money(r.amount) } }.toMap(),
            categoryRules = pq.allCategoryRules().executeAsList().mapNotNull { r -> enumOrNull<SpendCategory>(r.category)?.let { r.merchant to it } }.toMap(),
            merchantAliases = pq.allMerchantAliases().executeAsList().associate { it.merchant to it.name },
            txNotes = pq.allTxNotes().executeAsList().associate { it.tx_key to TxNote(it.note, it.tags.split('\u001F').filter(String::isNotBlank)) },
            cardPayments = pq.allCardPayments().executeAsList().map {
                CardPayment(it.id, it.card_key, LocalDate.parse(it.statement_date), Money(it.amount), LocalDate.parse(it.date), it.account_id)
            },
            cardCycles = gq.allCardCycles().executeAsList().mapNotNull { r ->
                runCatching { r.card_key to CardCycle(r.cut_day.toInt(), r.due_day.toInt()) }.getOrNull()
            }.toMap(),
            goals = gq.allGoals().executeAsList().let { rows ->
                val deposits = gq.allGoalDeposits().executeAsList().groupBy { it.goal_id }
                rows.map { r ->
                    PurchaseGoal(
                        id = r.id, name = r.name, price = Money(r.price),
                        category = enumOrNull<GoalCategory>(r.category) ?: GoalCategory.OTHER,
                        targetDate = r.target_date?.let(LocalDate::parse),
                        priority = enumOrNull<GoalPriority>(r.priority) ?: GoalPriority.NORMAL,
                        installments = r.installments.toInt(), monthlySaving = r.monthly_saving?.let(::Money),
                        deposits = deposits[r.id].orEmpty().map { GoalDeposit(LocalDate.parse(it.date), Money(it.amount)) },
                        status = enumOrNull<GoalStatus>(r.status) ?: GoalStatus.PLANNED,
                        doneDate = r.done_date?.let(LocalDate::parse), paidAmount = r.paid_amount?.let(::Money),
                        note = r.note, createdAt = LocalDate.parse(r.created_at),
                    )
                }
            },
            accounts = aq.allBankAccounts().executeAsList().map { r ->
                BankAccount(
                    r.id, r.name, r.bank, enumOrNull<AccountKind>(r.kind) ?: AccountKind.OTHER,
                    enumOrNull<Currency>(r.currency) ?: Currency.TRY, Money(r.balance), LocalDate.parse(r.updated_at), r.note,
                )
            },
            holdings = aq.allHoldings().executeAsList().map { r ->
                DomainHolding(
                    r.id, r.name, enumOrNull<HoldingKind>(r.kind) ?: HoldingKind.OTHER, r.quantity, Money(r.cost), Money(r.price),
                    LocalDate.parse(r.updated_at), r.account_id, r.note,
                )
            },
            cash = aq.allCashEntries().executeAsList().mapNotNull { r ->
                val kind = enumOrNull<CashKind>(r.kind) ?: return@mapNotNull null
                CashEntry(r.id, LocalDate.parse(r.date), kind, Money(r.amount), r.note, r.category?.let { enumOrNull<SpendCategory>(it) })
            },
            sales = aq.allSaleItems().executeAsList().map { r ->
                SaleItem(
                    r.id, r.name, Money(r.expected), r.minimum?.let(::Money), r.location,
                    enumOrNull<SaleStatus>(r.status) ?: SaleStatus.TO_LIST, LocalDate.parse(r.added_at),
                    r.sold_at?.let(LocalDate::parse), r.sold_price?.let(::Money), r.goal_id, r.note,
                )
            },
            shopping = aq.allShoppingItems().executeAsList().map { r ->
                ShoppingItem(r.id, r.name, r.quantity, r.price?.let(::Money), r.done != 0L)
            },
            shoppingHistory = aq.allShoppingHistory().executeAsList().associate { it.name to it.count.toInt() },
            netWorthHistory = aq.allNetWorthSnapshots().executeAsList().map { NetWorthSnapshot(it.month, Money(it.assets), Money(it.debts)) },
        )
    }

    private inline fun <reified E : Enum<E>> enumOrNull(name: String): E? = enumValues<E>().firstOrNull { it.name == name }

    /**
     * Bütçe verisini tek işlemde yazar. [previous] verilirse yalnızca değişen bölümler
     * (abonelikler, faturalar, kişiler…) yeniden yazılır; verilmezse hepsi.
     */
    fun saveUserData(d: UserData, previous: UserData? = null) = db.transaction {
        fun changed(f: (UserData) -> Any?) = previous == null || f(previous) != f(d)
        if (changed { it.people }) {
            bq.clearPeople()
            d.people.forEachIndexed { i, p -> bq.insertPerson(Person(p.id, p.name, i.toLong())) }
        }
        if (changed { it.subscriptions }) {
            bq.clearSubscriptions(); bq.clearSubscriptionPrices()
            d.subscriptions.forEach { s ->
                bq.insertSubscription(
                    Subscription(
                        s.id, s.name, s.amount.minor, s.currency.name, s.cycle.name, s.renewalAnchor.toString(),
                        s.category.name, s.paymentMethod, if (s.active) 1 else 0, s.matchText, s.note, s.trialEnd?.toString(),
                    )
                )
                s.priceHistory.forEachIndexed { i, p -> bq.insertSubscriptionPrice(Subscription_price(s.id, i.toLong(), p.date.toString(), p.amount.minor)) }
            }
        }
        if (changed { it.bills }) {
            bq.clearBills(); bq.clearBillParticipants()
            d.bills.forEach { b ->
                bq.insertBill(
                    Bill(
                        b.id, b.title, b.type.name, b.amount.minor, b.period.toString(), b.dueDate.toString(),
                        b.paidDate?.toString(), b.paidBy, b.splitMode.name, b.consumption, b.note,
                    )
                )
                b.participants.forEachIndexed { i, p -> bq.insertBillParticipant(Bill_participant(b.id, i.toLong(), p.personId, p.value)) }
            }
        }
        if (changed { it.settlements }) {
            bq.clearSettlements()
            d.settlements.forEach { s -> bq.insertSettlement(Settlement(s.id, s.from, s.to, s.amount.minor, s.date.toString(), s.note)) }
        }
        if (changed { it.fxRates }) { bq.clearFxRates(); d.fxRates.forEach { (c, r) -> bq.insertFxRate(Fx_rate(c.name, r)) } }
        if (changed { it.dismissedSuggestions }) { bq.clearDismissed(); d.dismissedSuggestions.forEach { bq.insertDismissed(Dismissed_suggestion(it)) } }
        if (changed { it.incomes }) {
            pq.clearIncomes()
            d.incomes.forEach { pq.insertIncome(erp.core.db.Income(it.id, it.name, it.amount.minor, it.day.toLong(), if (it.active) 1 else 0, it.note)) }
        }
        if (changed { it.budgets }) { pq.clearBudgetLimits(); d.budgets.forEach { (c, m) -> pq.insertBudgetLimit(Budget_limit(c.name, m.minor)) } }
        if (changed { it.categoryRules }) { pq.clearCategoryRules(); d.categoryRules.forEach { (k, c) -> pq.insertCategoryRule(Category_rule(k, c.name)) } }
        if (changed { it.merchantAliases }) { pq.clearMerchantAliases(); d.merchantAliases.forEach { (k, n) -> pq.insertMerchantAlias(Merchant_alias(k, n)) } }
        if (changed { it.txNotes }) {
            pq.clearTxNotes()
            d.txNotes.filterValues { !it.isEmpty }.forEach { (k, n) -> pq.insertTxNote(Tx_note(k, n.note, n.tags.joinToString("\u001F"))) }
        }
        if (changed { it.cardPayments }) {
            pq.clearCardPayments()
            d.cardPayments.forEach { pq.insertCardPayment(Card_payment(it.id, it.cardKey, it.statementDate.toString(), it.amount.minor, it.date.toString(), it.accountId)) }
        }
        if (changed { it.cardCycles }) {
            gq.clearCardCycles()
            d.cardCycles.forEach { (k, c) -> gq.insertCardCycle(Card_cycle(k, c.cutDay.toLong(), c.dueDay.toLong())) }
        }
        if (changed { it.goals }) {
            gq.clearGoals(); gq.clearGoalDeposits()
            d.goals.forEachIndexed { i, g ->
                gq.insertGoal(
                    Purchase_goal(
                        g.id, g.name, g.price.minor, g.category.name, g.targetDate?.toString(), g.priority.name, g.installments.toLong(),
                        g.monthlySaving?.minor, g.status.name, g.doneDate?.toString(), g.paidAmount?.minor, g.note, g.createdAt.toString(), i.toLong(),
                    )
                )
                g.deposits.forEachIndexed { j, dep -> gq.insertGoalDeposit(Goal_deposit(g.id, j.toLong(), dep.date.toString(), dep.amount.minor)) }
            }
        }
        if (changed { it.accounts }) {
            aq.clearBankAccounts()
            d.accounts.forEachIndexed { i, a ->
                aq.insertBankAccount(Bank_account(a.id, a.name, a.bank, a.kind.name, a.currency.name, a.balance.minor, a.updatedAt.toString(), a.note, i.toLong()))
            }
        }
        if (changed { it.holdings }) {
            aq.clearHoldings()
            d.holdings.forEachIndexed { i, h ->
                aq.insertHolding(Holding(h.id, h.name, h.kind.name, h.quantity, h.cost.minor, h.price.minor, h.updatedAt.toString(), h.accountId, h.note, i.toLong()))
            }
        }
        if (changed { it.cash }) {
            aq.clearCashEntries()
            d.cash.forEachIndexed { i, c ->
                aq.insertCashEntry(Cash_entry(c.id, c.date.toString(), c.kind.name, c.amount.minor, c.note, c.category?.name, i.toLong()))
            }
        }
        if (changed { it.sales }) {
            aq.clearSaleItems()
            d.sales.forEachIndexed { i, s ->
                aq.insertSaleItem(
                    Sale_item(
                        s.id, s.name, s.expected.minor, s.minimum?.minor, s.where, s.status.name, s.addedAt.toString(),
                        s.soldAt?.toString(), s.soldPrice?.minor, s.goalId, s.note, i.toLong(),
                    )
                )
            }
        }
        if (changed { it.shopping }) {
            aq.clearShoppingItems()
            d.shopping.forEachIndexed { i, s -> aq.insertShoppingItem(Shopping_item(s.id, s.name, s.quantity, s.price?.minor, if (s.done) 1 else 0, i.toLong())) }
        }
        if (changed { it.shoppingHistory }) {
            aq.clearShoppingHistory()
            d.shoppingHistory.forEach { (name, count) -> aq.insertShoppingHistory(Shopping_history(name, count.toLong())) }
        }
        if (changed { it.netWorthHistory }) {
            aq.clearNetWorthSnapshots()
            d.netWorthHistory.forEach { n -> aq.insertNetWorthSnapshot(Net_worth_snapshot(n.month, n.assets.minor, n.debts.minor)) }
        }
    }

    // ---------- Yedek ----------

    fun exportBackup(createdAt: String) = exportBackupRaw(createdAt).withParsedKeys()

    /**
     * Yalnızca veritabanı okuması (ayrıştırma yok): kilit altında kısa sürsün diye. Anahtarlar sonra, kilit dışında
     * [withParsedKeys] ile eklenir.
     */
    fun exportBackupRaw(createdAt: String) = BackupPayload(
        createdAt = createdAt,
        statements = st.allRawTexts().executeAsList().map { r -> BackupPayload.RawStatement(r.raw_text, r.imported_at) },
        userData = loadUserData(),
        settings = bq.allMeta().executeAsList()
            .mapNotNull { m ->
                val key = BackupPayload.PREFIXED_SETTINGS[m.key] ?: m.key
                if (BackupPayload.PORTABLE_SETTINGS.any { key.startsWith(it) }) key to m.value_ else null
            }
            .toMap(),
    )

    /**
     * Mevcut ekstreleri, bütçe verilerini ve taşınabilir ayarları yedektekilerle değiştirir (tek işlemde).
     * Okunamayan ekstreler atlanır ve sayısı bildirilir.
     */
    fun restoreBackup(b: BackupPayload): RestoreResult {
        val parsed = b.statements.map { r -> r to runCatching { StatementParsers.parse(r.rawText) }.getOrNull() }
        // Okunamayan ham metin veritabanına yazılamaz; sonraki yedekte de kaybolurdu. Hiçbir şeye dokunmadan reddet.
        val failed = parsed.count { it.second == null }
        if (failed > 0) throw IllegalStateException(
            erp.core.text.tr("$failed ekstre okunamadığı için geri yükleme yapılmadı; mevcut verilerinize dokunulmadı. Uygulamayı güncelleyip yeniden deneyin.", "Restore cancelled because $failed statements could not be read; your current data was not touched. Update the app and try again.")
        )
        // Yedek, ekstreler başka bir okuyucu sürümüyle ayrıştırılmışken alındıysa notlar, ödemeler, kesim günleri ve
        // kart ayarları eski anahtarlardadır: yedekteki anahtarlarla yenilerine taşınır (yoksa öksüz kalırlardı)
        val changes = parsed.mapNotNull { (r, s) ->
            val old = r.parsedAs ?: return@mapNotNull null
            if (s == null || old == BackupPayload.ParsedKeys.of(s)) return@mapNotNull null
            runCatching { LocalDate.parse(old.statementDate) }.getOrNull()?.let { erp.core.budget.Rekey.of(old.cardKey, it, old.txKeys, s) }
        }
        val userData = b.userData.rekey(changes)
        var settings = b.settings.filterKeys { k -> BackupPayload.PORTABLE_SETTINGS.any { k.startsWith(it) } }
        erp.core.budget.cardRenames(changes).forEach { (from, to) ->
            listOf("card_label:", "card_state:").forEach { p ->
                val v = settings[p + from] ?: return@forEach
                settings = settings - (p + from)
                if (p + to !in settings) settings = settings + (p + to to v)
            }
        }
        val toLocal = BackupPayload.PREFIXED_SETTINGS.entries.associate { (local, portable) -> portable to local }
        db.transaction {
            st.clearTransactions(); st.clearStatements()
            parsed.forEach { (r, s) -> if (s != null) writeStatement(s, r.rawText, r.importedAt) }
            saveUserData(userData)
            bq.allMeta().executeAsList()
                .filter { m -> (BackupPayload.PREFIXED_SETTINGS[m.key] ?: m.key).let { k -> BackupPayload.PORTABLE_SETTINGS.any { k.startsWith(it) } } }
                .forEach { bq.deleteMeta(it.key) }
            settings.forEach { (k, v) -> bq.setMeta(toLocal[k] ?: k, v) }
        }
        return RestoreResult(
            statements = parsed.mapNotNull { it.second }.map(::statementId).distinct().size, failedStatements = 0,
            subscriptions = b.userData.subscriptions.size, bills = b.userData.bills.size,
        )
    }

    fun getMeta(key: String): String? = bq.getMeta(key).executeAsOneOrNull()
    fun setMeta(key: String, value: String) = bq.setMeta(key, value)
    fun deleteMeta(key: String) = bq.deleteMeta(key)
    fun metaWithPrefix(prefix: String): Map<String, String> =
        bq.metaWithPrefix(prefix).executeAsList().associate { it.key to it.value_ }
}

/**
 * Her ham ekstreye son ayrıştırmanın anahtarlarını ekler: yedek, okuyucusu daha yeni bir sürümde açılırsa notlar /
 * ödemeler yeni anahtarlara taşınabilsin. Saf hesaplama; veritabanına dokunmaz.
 */
fun BackupPayload.withParsedKeys(): BackupPayload = copy(statements = statements.map { r ->
    r.copy(parsedAs = runCatching { StatementParsers.parse(r.rawText) }.getOrNull()?.let(BackupPayload.ParsedKeys::of))
})
