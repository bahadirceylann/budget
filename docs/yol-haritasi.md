# Budget — Yol Haritası

Tarih: 3 Aralık 2026 · Dal: `mobil`

Kararlar: önce iOS · arayüz Compose Multiplatform (masaüstü ekranları ortak) · tam uygulama ·
veri iCloud Drive'daki parolalı `.erpyedek` dosyasıyla taşınır, sunucu ve hesap yok.

## Adım 1 — İskelet (yapıldı)
- `core` ve `app` modüllerine `iosArm64` ve `iosSimulatorArm64` hedefleri eklendi. Çekirdeğin tamamı (ayrıştırıcılar
  hariç PDF okuma, bütçe, plan, hedefler, CSV) iOS'ta değişmeden derleniyor.
- Dar ekran düzeni: 760 dp'den dar pencerede kenar çubuğu yerine alt sekme çubuğu
  (Genel · Takvim · Bütçe · Hedefler · Daha fazla). `LocalCompact` ile sayfalar dar düzeni bilir.
- `iosApp/`: `project.yml`'den `xcodegen` ile üretilen Xcode projesi; Swift tarafı yalnızca Compose ekranını gösterir.
- ~~Veriler şimdilik bellekte, uydurma örnek verilerle~~ → örnek veriler kaldırıldı (bkz. "Telefonda veri").

Çalıştırma:
```bash
cd iosApp && xcodegen && open Budget.xcodeproj
```

**Bilinen sorun:** Kotlin/Native 2.5.0, proje yolunda "ş" gibi ASCII olmayan harf olunca modülün kendi kodunu
framework başlığına aktarmıyor. Geçici çözüm olarak iOS ara çıktısı `~/Library/Caches/Budget/klib` altına yazılıyor
(`app/build.gradle.kts`). Klasör adı ASCII yapılırsa (ör. `Budget`) bu satırlar kaldırılabilir.

## Adım 2 — Ekranları telefona uyarlama (yapıldı)
- `ResponsiveRow` + `Modifier.cell(pay)`: masaüstünde yan yana, telefonda alt alta; KPI'lar telefonda ikişerli.
  `HeroLayout`: renkli özetin dökümü telefonda ana tutarın altına iner. `adaptive(geniş, dar)` sabit genişlikler için.
- Sayfa başlığı telefonda tam genişlik; sayfa düğmeleri altında yana kayan bir sırada.
- Satır düğmeleri (`RowActions`): masaüstünde fareyle görünür, telefonda satır sonundaki üç nokta menüsünde.
  Satıra dokunmak ad / tutar gibi alanları yerinde düzenlemeye ayrılmış durumda.
- Takvim: telefonda gün kutuları sayı + olay türü noktaları; gün ayrıntısı altta.
- İşlemler: kategori ve rozetler adın altında; filtre seçenekleri yana kayan tek sırada.

## Ad ve simge (yapıldı)
- Uygulamanın görünen adı **Budget**. Veritabanı klasörü, Anahtar Zinciri servisi ve yedek klasörü eski adlarıyla kalır
  (mevcut veriler bozulmasın diye).
- Simge: geçişli zemin, bütçe paylarını gösteren üç parçalı halka ve ortada yükselen çubuklar. iOS
  (`iosApp/iosApp/Assets.xcassets`), masaüstü (`app/icons/Budget.icns`), Android (`androidApp/src/main/res/mipmap-*`)
  ve uygulama içi logo (`ui/Art.kt` → `drawLogo`) aynı çizimi kullanır.

## Android iskeleti (yapıldı)
- `core` ve `app` modüllerinde `com.android.kotlin.multiplatform.library` ile Android hedefi; uygulama kabuğu
  `androidApp` modülünde (`MainActivity`). AGP 9.5.3, compileSdk 37.2, minSdk 26. Veriler iOS'taki gibi bellekte, örnek verilerle.
- SDK: `brew install --cask android-commandlinetools`, `local.properties` içinde `sdk.dir`.

```bash
./gradlew :androidApp:assembleDebug   # androidApp/build/outputs/apk/debug/androidApp-debug.apk
```

## Gezinme ve kenar çubuğu (yapıldı)
- Geri: başlıktaki geri düğmesi, sol kenardan sağa kaydırma (dokunmatik), ⌘[ ve Android'in sistem geri hareketi.
  Önce açık pencereyi kapatır, sonra önceki sayfaya döner (`AppState.back`, en çok 30 sayfa).
- Sekmeler masaüstündeki gibi solda: telefonda menü düğmesiyle açılan çekmece (karartılmış zemine dokunup ya da sola
  kaydırıp kapanır); masaüstünde kenar çubuğu simge şeridine daraltılabilir (⌘\, seçim hatırlanır). Alt sekme çubuğu kalktı.
- Sayfa kısayolları (`screenShortcuts`): her sayfanın başlığı altında o sayfayla ilgili işlemler ve ilişkili sayfalar.
  ⌘N açık sayfaya göre yeni kayıt açar (Faturalar → fatura, Abonelikler → abonelik, Hedefler → hedef, Bütçe → gelir).

## Telefonda veri (yapıldı, Adım 3 ve 4'ün yerine)
- Veriler `Application Support/budget-veri.json` içinde, yedekle aynı yapıda (`PayloadStore`); iOS Veri Koruması
  (tam) ile şifreli: cihaz kilitliyken okunamaz. SQLCipher'a geçiş gerekirse aynı arayüz korunur.
- `.erpyedek` telefonda açılır ve yazılır: biçim ortak kodda (`BackupFormat`), PBKDF2 CommonCrypto, AES-GCM Swift'teki
  CryptoKit köprüsü (`CryptoKitGcm`), gzip zlib. Masaüstü yedeğiyle birebir uyumlu (`MobileDataTest`).
- Yedek yükleme: boş ekrandaki "Yedekten geri yükle", kenar çubuğundaki yedek kartı, "Dosya yükle" ya da Dosyalar'da
  dosyaya dokunup "Budget ile aç". Telefonda alınan yedek Dosyalar › Bu iPhone'da › Budget klasörüne yazılır.
- Masaüstünde de "Ekstre / yedek yükle" (⌘O) ve sürükle-bırak `.erpyedek` kabul eder.
- PDF ekstre telefonda henüz okunmuyor (PDFBox yok); ekstreler Mac'te yüklenip yedekle taşınır.
- Android: aynı `PayloadStore` uygulamanın özel klasöründe; yedek açma henüz yok.

## TestFlight
```bash
scripts/testflight.sh
```
App Store Connect'te bir kez `tr.kisiselerp.app` kimlikli uygulama kaydı açılmış olmalı.
Yüklemeden önce kök klasördeki `version.xcconfig` içinde `CURRENT_PROJECT_VERSION` (derleme numarası) bir artırılır; yeni sürümde `MARKETING_VERSION` da değişir. Uygulama içindeki sürüm, Mac ve Android paketleri bu dosyadan üretilir.

## Adım 3 — Şifreli yerel depolama (SQLCipher, ileride)
- SQLDelight'ın yerel (native) sürücüsü + SQLCipher; anahtar iOS Anahtar Zinciri'nde.
- Masaüstüyle aynı şema ve göçler (`*.sq`, `*.sqm`) kullanılır.

## Adım 4 — `.erpyedek` ile veri taşıma
- Yedek biçimi: PBKDF2-HMAC-SHA256 + AES-256-GCM + gzip. iOS'ta CommonCrypto (PBKDF2) ve CryptoKit (AES-GCM)
  Swift tarafında küçük bir köprüyle çağrılır; biçim masaüstüyle birebir aynı kalır.
- Dosyalar uygulamasından / iCloud Drive'dan yedek seçme ve telefonda yedek alma.

## Adım 5 — İki cihaz arası birleştirme (tam uygulama için)
Her iki cihaz da değişiklik yapabildiği için yedeği olduğu gibi üzerine yazmak veri kaybettirir. Öneri:
- Her kayda (abonelik, fatura, hedef, gelir…) değişiklik zamanı ve cihaz kimliği eklenir; silinenler "silindi" izi bırakır.
- Cihazlar iCloud Drive'daki ortak klasöre şifreli değişiklik dosyası yazar, açılışta karşı tarafınkini okur;
  aynı kayıtta çakışma olursa en son değişiklik kazanır ve kullanıcıya bildirilir.
- Ekstreler ham metinleriyle taşınır, her cihaz kendisi ayrıştırır.

## Adım 6 — Telefona özgü
- Face ID kilidi, ödeme hatırlatma bildirimleri (yerel bildirim), Dosyalar'dan PDF ekstre alma
  (PDFKit ile metin çıkarma; masaüstündeki PDFBox iOS'ta yok), paylaşım menüsünden ekstre açma.
- Android: aynı ortak kodla `androidTarget` eklenir; Android SDK kurulumu gerekir.


---

## Masaüstü için açık öneriler (3 Aralık 2026 raporundan)

| # | Öneri | Neden | İş |
|---|---|---|---|
| N1 | **Bütçe aşım bildirimi** — kategori limitinin %80'i ve %100'ü aşılınca macOS bildirimi | Rozet var ama uygulamaya bakmadan haber gelmiyor; bildirim altyapısı hazır. | S |
| N2 | **Ekstreyi klasörden otomatik alma** — İndirilenler'e düşen banka PDF'ini tanıyıp "içe aktarılsın mı?" sorusu | Her ay ⌘O ile yükleme adımı kalkar. | S/M |
| N3 | **Birikim hedefleri** — "Tatil 30.000 TL, Haziran" gibi hedef + bütçe sayfasında aylık ayrılması gereken tutar | Planlama yalnızca gideri değil hedefi de görür. | M |
| N4 | **Kart bazlı harcama limiti** — kart başına aylık üst sınır, ekstre dönemine göre doluluk | Kartlar arasında harcamayı dağıtmak isteyenler için. | S |
| N5 | **Düzenli gelir/gider tespiti** — CSV ile gelen banka hesabı dökümlerinden maaş ve kira gibi tekrarlayanları bulup "gelir olarak ekle" önerisi | Abonelik önerisinin gelir tarafı. | M |
| N6 | **Aylık rapor PDF'i** — ay sonunda tek sayfalık özet (harcama, kategori, faiz, bütçe sonucu) | Arşiv ve paylaşım için. | M |
| N7 | **Fiş / fatura fotoğrafı** — işleme ya da faturaya görsel ekleme (şifreli veritabanında) | Garanti / iade takibi. | M |
| N8 | **Taksitli alışveriş planlayıcı** — "12 taksitle 24.000 TL alırsam" senaryosunun bütçeye ve taksit yüküne etkisi | Büyük alım kararlarında. | S |
| N9 | **Kategori kuralları yönetim ekranı** — öğrenilen kuralları ve iş yeri adlarını tek listede görme / silme | Kurallar şu an yalnızca işlem satırından değişiyor. | S |
| N10 | **Mobil eşlikçi (salt okunur)** — Kotlin Multiplatform sayesinde aynı çekirdekle iOS; veri `.erpyedek` dosyasıyla taşınır, sunucu yok | Ödeme günü telefonda bakmak için. | L |
| N11 | **Döviz harcamaları için kur farkı** — yurt dışı işlemlerinde bankanın uyguladığı kur ile TCMB kurunu karşılaştırma | Kart komisyonunu görünür kılar. | S |
| N12 | **Kod imzalama** — Apple Developer hesabı alınırsa DMG'yi imzalayıp noter onayından geçirme | Arkadaşlarda Gatekeeper uyarısı kalkar. | S (hesap ücretli) |

Bu tablo yazıldıktan sonra mobil uygulama (N10) ve hedefler (N3) yapıldı; diğerlerinin durumu yeniden gözden geçirilmeli.

## Bilerek ertelenenler
- **F4 — Yerel Keychain API:** JNI / Swift köprüsü gerekir ve mevcut anahtarı okunamaz hâle getirme riski taşır.
- **B3 — Windows / Linux anahtar deposu:** bu makinede denenemedi.

Geçmiş raporlar (`iyilestirme-raporu.md`, `uygulama-raporu.md`) git geçmişinde duruyor: `git log -- docs/`.
