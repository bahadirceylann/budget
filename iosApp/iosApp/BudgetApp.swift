import SwiftUI
import CryptoKit
import PDFKit
import PhotosUI
import Vision
import BudgetApp

/// Uygulamanın tamamı Kotlin / Compose ortak kodunda; burada yalnızca pencereye yerleştirilir.
@main
struct BudgetApp: App {
    @Environment(\.scenePhase) private var scenePhase

    var body: some Scene {
        WindowGroup {
            ComposeView()
                .ignoresSafeArea(.all)
                // Uygulama değiştiricideki önizlemede ve arka plandayken bakiyeler görünmesin
                .overlay { if scenePhase != .active { PrivacyCover() } }
                // Dosyalar'dan / paylaşım menüsünden "Budget ile aç": .erpyedek, CSV ya da PDF ekstre
                .onOpenURL { url in
                    let scoped = url.startAccessingSecurityScopedResource()
                    defer { if scoped { url.stopAccessingSecurityScopedResource() } }
                    // Her dosya kendi (benzersiz) klasörüne kopyalanır: ikinci bir dosya açılınca, parolası girilmekte
                    // olan yedeğin kopyası silinmesin. Dosya kilitliyken okunamaz. Kotlin tarafı ekstre ve CSV'yi
                    // okuyunca, yedeği geri yükleyince siler; geçici klasörün kalanını sistem temizler.
                    let fm = FileManager.default
                    let dir = fm.temporaryDirectory
                        .appendingPathComponent("acilan", isDirectory: true)
                        .appendingPathComponent(UUID().uuidString, isDirectory: true)
                    let copy = dir.appendingPathComponent(url.lastPathComponent)
                    do {
                        try fm.createDirectory(at: dir, withIntermediateDirectories: true,
                                               attributes: [.protectionKey: FileProtectionType.complete])
                        try fm.copyItem(at: url, to: copy)
                        MainViewControllerKt.openExternalFile(path: copy.path)
                    } catch {
                        MainViewControllerKt.openExternalFileFailed(name: url.lastPathComponent, reason: error.localizedDescription)
                    }
                }
        }
    }
}

/// Arka plana geçerken içeriği örten sade ekran (uygulama simgesi ve adı).
struct PrivacyCover: View {
    var body: some View {
        ZStack {
            LinearGradient(colors: [Color(red: 0.11, green: 0.25, blue: 0.67), Color(red: 0.31, green: 0.20, blue: 0.75)],
                           startPoint: .topLeading, endPoint: .bottomTrailing)
            VStack(spacing: 12) {
                Image(systemName: "lock.fill").font(.system(size: 44, weight: .semibold))
                Text("Budget").font(.title.bold())
            }
            .foregroundStyle(.white)
        }
        .ignoresSafeArea()
    }
}

struct ComposeView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        MainViewControllerKt.MainViewController(gcm: CryptoKitGcm(), pdf: PdfKitText(), shots: ScreenshotReader(), keychain: KeychainKey())
    }
    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}

/// Yedek dosyalarının AES-256-GCM şifrelemesi (Kotlin/Native CryptoKit'e doğrudan erişemiyor).
/// Biçim Java'nınkiyle aynı: şifreli metin + 16 baytlık etiket.
final class CryptoKitGcm: NSObject, AesGcmBridge {
    func seal(key: Data, iv: Data, aad: Data, plain: Data) -> Data? {
        guard let nonce = try? AES.GCM.Nonce(data: iv),
              let box = try? AES.GCM.seal(plain, using: SymmetricKey(data: key), nonce: nonce, authenticating: aad) else { return nil }
        return box.ciphertext + box.tag
    }

    func open(key: Data, iv: Data, aad: Data, sealed: Data) -> Data? {
        guard sealed.count >= 16, let nonce = try? AES.GCM.Nonce(data: iv) else { return nil }
        let box = try? AES.GCM.SealedBox(nonce: nonce, ciphertext: sealed.prefix(sealed.count - 16), tag: sealed.suffix(16))
        guard let box else { return nil }
        return try? AES.GCM.open(box, using: SymmetricKey(data: key), authenticating: aad)
    }
}

/// Veri dosyasının 32 baytlık anahtarı Keychain'de durur. iCloud Anahtar Zinciri'yle eşlenmez; şifreli
/// iPhone yedeğiyle yeni cihaza taşınır (ThisDeviceOnly değil), yoksa geri yüklenen cihazda veri açılamazdı.
final class KeychainKey: NSObject, KeychainBridge {
    private var status: OSStatus = errSecSuccess
    private let base: [String: Any] = [
        kSecClass as String: kSecClassGenericPassword,
        kSecAttrService as String: "tr.kisiselerp.app.veri",
        kSecAttrAccount as String: "veri-dosyasi-anahtari",
    ]

    func loadKey() -> Data? {
        var q = base
        q[kSecReturnData as String] = true
        q[kSecMatchLimit as String] = kSecMatchLimitOne
        var out: CFTypeRef?
        status = SecItemCopyMatching(q as CFDictionary, &out)
        return status == errSecSuccess ? out as? Data : nil
    }

    func lastStatus() -> Int32 { status }

    func storeKey(key: Data) -> Int32 {
        var q = base
        q[kSecValueData as String] = key
        q[kSecAttrAccessible as String] = kSecAttrAccessibleWhenUnlocked
        return SecItemAdd(q as CFDictionary, nil)
    }
}

/// PDF ekstrenin düz metni. İki sıralama döner: PDFKit'in kendi okuma sırası ve satırların sayfadaki
/// konumuna göre (yukarıdan aşağı, soldan sağa) dizildiği metin. Bankaya göre biri ötekinden doğru
/// çıkabildiği için Kotlin tarafı, tutarları ekstre borcuyla tutanı seçer.
final class PdfKitText: NSObject, PdfTextBridge {
    func texts(path: String) -> [String] {
        guard let doc = PDFDocument(url: URL(fileURLWithPath: path)) else { return [] }
        var plain = "", positional = ""
        for i in 0..<doc.pageCount {
            guard let page = doc.page(at: i) else { continue }
            plain += (page.string ?? "") + "\n"
            positional += Self.positional(page) + "\n"
        }
        return [plain, positional]
    }

    /// Metni olmayan (taranmış) PDF: sayfalar 2 kat çözünürlükte görüntüye çevrilip Vision ile okunur.
    /// En fazla 15 sayfa (ekstreler bundan kısa); her sayfa için ScreenshotReader ile aynı biçimde bir döküm.
    func ocr(path: String) -> [String] {
        guard let doc = PDFDocument(url: URL(fileURLWithPath: path)) else { return [] }
        var dumps: [String] = []
        for i in 0..<min(doc.pageCount, 15) {
            guard let page = doc.page(at: i) else { continue }
            let box = page.bounds(for: .mediaBox)
            let scale: CGFloat = 2
            let size = CGSize(width: box.width * scale, height: box.height * scale)
            let format = UIGraphicsImageRendererFormat()
            format.scale = 1
            let image = UIGraphicsImageRenderer(size: size, format: format).image { ctx in
                UIColor.white.setFill()
                ctx.fill(CGRect(origin: .zero, size: size))
                ctx.cgContext.translateBy(x: 0, y: size.height)
                ctx.cgContext.scaleBy(x: scale, y: -scale)
                page.draw(with: .mediaBox, to: ctx.cgContext)
            }
            if let cg = image.cgImage { dumps.append(ScreenshotReader.recognize(cg)) }
        }
        return dumps
    }

    private static func positional(_ page: PDFPage) -> String {
        guard let all = page.selection(for: page.bounds(for: .mediaBox)) else { return page.string ?? "" }
        struct Piece { let text: String; let r: CGRect }
        let pieces: [Piece] = all.selectionsByLine().compactMap { line in
            guard let t = line.string?.trimmingCharacters(in: .whitespacesAndNewlines), !t.isEmpty else { return nil }
            return Piece(text: t, r: line.bounds(for: page))
        }
        var rows: [[Piece]] = []
        for p in pieces.sorted(by: { $0.r.midY > $1.r.midY }) {
            if let ref = rows.last?.first, abs(ref.r.midY - p.r.midY) < max(2.0, min(ref.r.height, p.r.height) * 0.5) {
                rows[rows.count - 1].append(p)
            } else {
                rows.append([p])
            }
        }
        return rows.map { $0.sorted { $0.r.minX < $1.r.minX }.map(\.text).joined(separator: " ") }.joined(separator: "\n")
    }
}

/// Banka uygulamasının hareket ekranından alınan görüntüleri Fotoğraflar'dan seçtirir ve cihazda Vision ile okur.
/// Kotlin tarafına her görüntü için "x\ty\tw\th\tmetin" satırlarından oluşan bir döküm gider
/// (koordinatlar 0–1, sol üst köşeden) ve yapay zekâ için küçültülmüş bir JPEG. JPEG yalnızca Ayarlar'da
/// yapay zekâ anahtarı girildiyse modele gönderilir; yoksa görüntü uygulamanın dışına çıkmaz.
final class ScreenshotReader: NSObject, ScreenshotBridge, PHPickerViewControllerDelegate {
    private var receiver: ScreenshotReceiver?

    func pick(receiver: ScreenshotReceiver) {
        self.receiver = receiver
        var config = PHPickerConfiguration()
        config.filter = .images
        config.selectionLimit = 10
        config.selection = .ordered
        let picker = PHPickerViewController(configuration: config)
        picker.delegate = self
        Self.topController()?.present(picker, animated: true)
    }

    /// Dosyalar'dan seçilen görüntü dosyası (JPEG, PNG, HEIC…): cihazda okunur.
    func read(path: String) -> String? {
        guard let image = UIImage(contentsOfFile: path), let cg = Self.cgImage(image) else { return nil }
        return Self.recognize(cg)
    }

    /// Görüntüyü yapay zekâya gidecek JPEG'e çevirir: uzun kenar en fazla 2000 px.
    func jpeg(data: Data) -> Data? {
        guard let image = UIImage(data: data) else { return nil }
        return Self.jpegForAi(image)
    }

    static func jpegForAi(_ image: UIImage) -> Data? {
        let longest = max(image.size.width, image.size.height)
        guard longest > 0 else { return nil }
        let scale = min(1, 2000 / longest)
        let size = CGSize(width: (image.size.width * scale).rounded(), height: (image.size.height * scale).rounded())
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        format.opaque = true
        let resized = UIGraphicsImageRenderer(size: size, format: format).image { _ in image.draw(in: CGRect(origin: .zero, size: size)) }
        return resized.jpegData(compressionQuality: 0.85)
    }

    func picker(_ picker: PHPickerViewController, didFinishPicking results: [PHPickerResult]) {
        picker.dismiss(animated: true)
        guard let receiver, !results.isEmpty else { return }
        let group = DispatchGroup()
        let lock = NSLock()
        var dumps = [String?](repeating: nil, count: results.count)
        var jpegs = [Data?](repeating: nil, count: results.count)
        for (i, result) in results.enumerated() {
            group.enter()
            result.itemProvider.loadObject(ofClass: UIImage.self) { object, _ in
                let image = object as? UIImage
                let dump = image.flatMap { Self.cgImage($0) }.map { Self.recognize($0) }
                let jpeg = image.flatMap { Self.jpegForAi($0) }
                lock.lock(); dumps[i] = dump; jpegs[i] = jpeg; lock.unlock()
                group.leave()
            }
        }
        // Görüntüler sırasıyla gider (örtüşen ekran görüntüleri birleştirilirken sıra önemli)
        group.notify(queue: .main) { receiver.receive(dumps: dumps.compactMap { $0 }, images: jpegs.compactMap { $0 }) }
    }

    private static func cgImage(_ image: UIImage) -> CGImage? {
        if image.imageOrientation == .up, let cg = image.cgImage { return cg }
        let renderer = UIGraphicsImageRenderer(size: image.size)
        return renderer.image { _ in image.draw(at: .zero) }.cgImage
    }

    static func recognize(_ image: CGImage) -> String {
        let request = VNRecognizeTextRequest()
        request.recognitionLevel = .accurate
        request.usesLanguageCorrection = false
        let supported = (try? request.supportedRecognitionLanguages()) ?? []
        request.recognitionLanguages = ["tr-TR", "en-US"].filter { supported.contains($0) }
        try? VNImageRequestHandler(cgImage: image, options: [:]).perform([request])
        var out = ""
        for observation in request.results ?? [] {
            guard let text = observation.topCandidates(1).first?.string else { continue }
            let b = observation.boundingBox
            out += String(format: "%.4f\t%.4f\t%.4f\t%.4f\t", b.minX, 1 - b.maxY, b.width, b.height)
                + text.replacingOccurrences(of: "\n", with: " ") + "\n"
        }
        return out
    }

    private static func topController() -> UIViewController? {
        let window = UIApplication.shared.connectedScenes.compactMap { ($0 as? UIWindowScene)?.keyWindow }.first
        var top = window?.rootViewController
        while let next = top?.presentedViewController { top = next }
        return top
    }
}
