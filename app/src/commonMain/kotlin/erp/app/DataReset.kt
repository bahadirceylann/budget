package erp.app

import androidx.compose.ui.graphics.vector.ImageVector
import erp.app.ui.Ico
import erp.core.budget.UserData
import erp.core.model.Bank
import erp.core.model.CardStatement
import erp.core.text.tr

/** Ayarlar › Veriler › Verileri sil penceresinde tek tek seçilebilen veri grupları. */
enum class DataPart(
    private val trTitle: String, private val enTitle: String,
    private val trHint: String, private val enHint: String,
    val icon: ImageVector,
) {
    STATEMENTS("Kredi kartı ekstreleri", "Credit card statements", "PDF ile yüklenen tüm ekstreler", "All statements imported from PDF", Ico.Card),
    LIVE("Güncel hareketler", "Recent transactions", "Ekran görüntüsünden eklenen, henüz ekstreye girmemiş hareketler", "Added from screenshots, not yet on a statement", Ico.Image),
    CSV("CSV dökümleri", "CSV exports", "CSV ile alınan hesap ve kart dökümleri", "Account and card exports imported from CSV", Ico.Table),
    SUBSCRIPTIONS("Abonelikler", "Subscriptions", "Abonelikler ve reddedilen öneriler", "Subscriptions and dismissed suggestions", Ico.Repeat),
    BILLS("Faturalar", "Bills", "Tüm faturalar ve ödeme durumları", "All bills and their payment status", Ico.Receipt),
    PEOPLE("Kişiler ve hesaplaşmalar", "People and settlements", "Borç-alacak kayıtları; faturalarda payı olan kişiler kalır", "Who owes whom; people sharing a bill are kept", Ico.People),
    INCOME("Gelirler ve bütçeler", "Income and budgets", "Gelirler ve kategori harcama sınırları", "Income and category spending limits", Ico.Wallet),
    GOALS("Satın alma hedefleri", "Purchase goals", "Planlanan alımlar ve birikimler", "Planned purchases and savings", Ico.Target),
    LEARNED("Kategoriler, adlar ve notlar", "Categories, names and notes", "İşlemlere verdiğiniz kategoriler, işyeri adları, notlar ve etiketler", "Categories, merchant names, notes and tags you set on transactions", Ico.Tag),
    CARDS("Kart ayarları ve ödemeler", "Card settings and payments", "Kart adları, aktif/pasif seçimi, kesim günleri, işaretlenen kart ödemeleri", "Card names, active/inactive choice, cut-off days, recorded card payments", Ico.Settings),
    ASSETS("Varlıklar", "Assets", "Hesaplar, yatırımlar, nakit hareketleri, satılacaklar ve net varlık geçmişi", "Accounts, investments, cash entries, items for sale and net worth history", Ico.Briefcase),
    SHOPPING("Alışveriş listesi", "Shopping list", "Listedeki ürünler ve sık alınanlar", "Items on the list and frequently bought", Ico.Cart),
    FX("Döviz kurları", "Exchange rates", "Elle girilen kurlar", "Rates you entered", Ico.Exchange);

    val title get() = tr(trTitle, enTitle)
    val hint get() = tr(trHint, enHint)

    /** Bu grup bir ekstre türünü kapsıyorsa: o ekstre bu gruba mı ait? */
    fun owns(st: CardStatement): Boolean = when (this) {
        STATEMENTS -> st.liveOf == null && st.bank != Bank.OTHER
        LIVE -> st.liveOf != null
        CSV -> st.liveOf == null && st.bank == Bank.OTHER
        else -> false
    }

    companion object {
        /**
         * Seçilen grupları boşaltılmış kullanıcı verisi. Silinen kayıtlara başka yerden verilen bağlar da
         * temizlenir; kalan faturalarda paylaşımı olan kişiler ise silinmez (yoksa paylar hayalet kimliklerle hesaplanır).
         */
        fun clear(d: UserData, parts: Set<DataPart>): UserData {
            var r = d
            if (SUBSCRIPTIONS in parts) r = r.copy(subscriptions = emptyList(), dismissedSuggestions = emptySet())
            if (BILLS in parts) r = r.copy(bills = emptyList())
            if (PEOPLE in parts) {
                val used = r.bills.flatMap { b -> b.participants.map { it.personId } + listOfNotNull(b.paidBy) }.toSet()
                r = r.copy(people = r.people.filter { it.id in used }, settlements = emptyList())
            }
            if (INCOME in parts) r = r.copy(incomes = emptyList(), budgets = emptyMap())
            if (GOALS in parts) r = r.copy(goals = emptyList(), sales = r.sales.map { if (it.goalId != null) it.copy(goalId = null) else it })
            if (LEARNED in parts) r = r.copy(categoryRules = emptyMap(), merchantAliases = emptyMap(), txNotes = emptyMap())
            if (CARDS in parts) r = r.copy(cardPayments = emptyList(), cardCycles = emptyMap())
            if (ASSETS in parts) r = r.copy(
                accounts = emptyList(), holdings = emptyList(), cash = emptyList(), sales = emptyList(), netWorthHistory = emptyList(),
                cardPayments = r.cardPayments.map { if (it.accountId != null) it.copy(accountId = null) else it },
            )
            if (SHOPPING in parts) r = r.copy(shopping = emptyList(), shoppingHistory = emptyMap())
            if (FX in parts) r = r.copy(fxRates = emptyMap())
            return r
        }
    }
}

/** Grupta kaç kayıt var (pencerede sayı olarak gösterilir). */
fun AppState.count(part: DataPart): Int = when (part) {
    DataPart.STATEMENTS, DataPart.CSV -> statements.count(part::owns)
    DataPart.LIVE -> statements.filter(part::owns).sumOf { it.transactions.size }
    DataPart.SUBSCRIPTIONS -> data.subscriptions.size + data.dismissedSuggestions.size
    DataPart.BILLS -> data.bills.size
    DataPart.PEOPLE -> data.people.size + data.settlements.size
    DataPart.INCOME -> data.incomes.size + data.budgets.size
    DataPart.GOALS -> data.goals.size
    DataPart.LEARNED -> data.categoryRules.size + data.merchantAliases.size + data.txNotes.size
    DataPart.CARDS -> cardLabels.size + cardStates.size + data.cardCycles.size + data.cardPayments.size
    DataPart.ASSETS -> data.accounts.size + data.holdings.size + data.cash.size + data.sales.size + data.netWorthHistory.size
    DataPart.SHOPPING -> data.shopping.size + data.shoppingHistory.size
    DataPart.FX -> data.fxRates.size
}
