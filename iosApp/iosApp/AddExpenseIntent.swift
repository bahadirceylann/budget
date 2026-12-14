import AppIntents
import BudgetApp

/// Kısayollar › "Harcama Ekle": tutarı, kategoriyi ve kartı sorar, Budget'ı açıp bugünün tarihiyle kartın güncel
/// hareketlerine ekler. Kayıt Kotlin tarafında (AppState.addQuickExpense) yapılır; "Geri al" orada görünür.
struct AddExpenseIntent: AppIntent {
    static let title: LocalizedStringResource = "Harcama Ekle"
    static let description = IntentDescription("Budget'a bugünün tarihiyle bir harcama ekler.")
    static let openAppWhenRun = true

    @Parameter(title: "Tutar (₺)", requestValueDialog: "Kaç lira?")
    var amount: Double

    @Parameter(title: "Kategori", requestValueDialog: "Hangi kategori?")
    var category: ExpenseCategory

    /// İsteğe bağlı: seçilmezse son kullanılan kart; hiç kart yoksa nakit harcaması olarak kaydedilir.
    @Parameter(title: "Kart")
    var card: CardEntity?

    @Parameter(title: "Açıklama")
    var note: String?

    static var parameterSummary: some ParameterSummary {
        Summary("\(\.$amount) ₺ \(\.$category) harcaması ekle") {
            \.$card
            \.$note
        }
    }

    @MainActor
    func perform() async throws -> some IntentResult {
        MainViewControllerKt.quickExpense(amount: amount, description: note ?? "", category: category.rawValue, cardKey: card?.id ?? "")
        return .result()
    }
}

/// Kotlin'deki SpendCategory adlarıyla aynı (Faiz & ücret elle eklenmez).
enum ExpenseCategory: String, AppEnum {
    case FOOD, MARKET, TRANSPORT, SHOPPING, CLOTHING, ENTERTAINMENT, DIGITAL, BILLS, HEALTH, EDUCATION, TRAVEL, FUEL, HOME, DONATION, OTHER

    static let typeDisplayRepresentation: TypeDisplayRepresentation = "Kategori"
    static let caseDisplayRepresentations: [ExpenseCategory: DisplayRepresentation] = [
        .FOOD: "Yeme-içme", .MARKET: "Market", .TRANSPORT: "Ulaşım", .SHOPPING: "Alışveriş", .CLOTHING: "Giyim",
        .ENTERTAINMENT: "Eğlence", .DIGITAL: "Dijital & abonelik", .BILLS: "Faturalar", .HEALTH: "Sağlık",
        .EDUCATION: "Eğitim", .TRAVEL: "Seyahat", .FUEL: "Akaryakıt", .HOME: "Ev", .DONATION: "Bağış", .OTHER: "Diğer",
    ]
}

/// Budget'taki kredi kartı. Liste, uygulama her açıldığında Kotlin tarafınca "budget.cards"a yazılır
/// ("GARANTI-1234<TAB>Garanti BBVA •1234"); son kullanılan kart en baştadır.
struct CardEntity: AppEntity {
    static let typeDisplayRepresentation: TypeDisplayRepresentation = "Kart"
    static let defaultQuery = CardQuery()

    let id: String
    let name: String

    var displayRepresentation: DisplayRepresentation { DisplayRepresentation(title: "\(name)") }
}

struct CardQuery: EntityQuery {
    func entities(for identifiers: [String]) async throws -> [CardEntity] {
        Self.all().filter { identifiers.contains($0.id) }
    }

    func suggestedEntities() async throws -> [CardEntity] { Self.all() }

    static func all() -> [CardEntity] {
        (UserDefaults.standard.string(forKey: "budget.cards") ?? "").split(separator: "\n").compactMap { line in
            let parts = line.split(separator: "\t", maxSplits: 1).map(String.init)
            return parts.count == 2 ? CardEntity(id: parts[0], name: parts[1]) : nil
        }
    }
}

/// Kurulum gerektirmeden Kısayollar'da ve Siri'de görünür.
struct BudgetShortcuts: AppShortcutsProvider {
    static var appShortcuts: [AppShortcut] {
        AppShortcut(
            intent: AddExpenseIntent(),
            phrases: [
                "\(.applicationName) harcama ekle",
                "\(.applicationName)'a harcama ekle",
                "Add expense in \(.applicationName)",
            ],
            shortTitle: "Harcama Ekle",
            systemImageName: "plus.circle.fill"
        )
    }
}
