# Budget

Kişisel bütçe takip ve planlama uygulaması. Kotlin Multiplatform + Compose Multiplatform:
macOS masaüstü, iOS (TestFlight, dahili test) ve Android (APK) aynı ortak kodu kullanır. App Store'a çıkmaz;
yalnızca kendim ve arkadaşlarım için.

## Modüller
- `core/` — platformdan bağımsız iş mantığı: para tipi, ekstre modeli, banka okuyucuları
  (Garanti BBVA, İş Bankası, Enpara, genel CSV), harcama kategorileri, gelir/bütçe planı, istatistikler,
  faiz/borç kapatma analizleri. PDF okuma `jvmMain`'de (PDFBox). Yapay zekâ `core/.../ai/`: belge okuma
  (`DocumentAi`), asistan araçları (`Assistant`), aylık özet (`MonthlyDigest`).
- `app/` — Compose arayüzü (`commonMain`), masaüstü (`desktopMain`), iOS (`iosMain`) ve Android (`androidMain`) parçaları.
- `iosApp/` — iOS kabuğu (SwiftUI girişi, Kısayollar eylemi, `project.yml` → `xcodegen`).
- `androidApp/` — Android kabuğu (tek Activity).
- `scripts/` — Mac'e kurulum, TestFlight'a yükleme ve yapay zekâ okuma denemesi. `docs/` — yol haritası.

## Komutlar
```bash
./gradlew :app:run                 # uygulamayı başlat
./gradlew :core:jvmTest            # birim testleri
./gradlew :core:jvmTest -Dstatements.dir=/ekstre/klasoru   # gerçek PDF'lerle uçtan uca test
# Yapay zekâyla gerçek belgeler (ücretli, birkaç sent; OPENROUTER_API_KEY ortamda olmalı):
./gradlew :core:jvmTest --tests erp.core.RealAiDocumentsTest -Dstatements.dir=/ekstre/klasoru -Dai.groups=IMG_1843+IMG_1844
STATEMENTS_DIR=/ekstre/klasoru ./gradlew :app:desktopTest --tests erp.app.AiImportFlowTest   # içe aktarma akışı
./gradlew :app:desktopTest        # arayüz mantığı testleri
./gradlew :app:snapshot -Pout=/klasor -Ptheme=light|dark   # ekranları PNG olarak çiz
./gradlew :app:packageDmg          # paylaşılabilir DMG (app/build/compose/binaries/main/dmg)
```

## Masaüstü uygulaması olarak kurma (macOS)

```bash
./scripts/install-mac.sh
```

Uygulamayı paketler, `~/Applications/Budget.app` olarak kurar ve masaüstüne kısayol koyar. Kod değiştikten sonra aynı komutla güncellenir.

Arkadaşlara vermek için `./gradlew :app:packageDmg` ile DMG üretilir. Uygulama imzasız olduğundan ilk açılışta
macOS "doğrulanamayan geliştirici" uyarısı verir: Finder'da uygulamaya sağ tık → **Aç** ile bir kez onaylanır.

## Kısayollar

| Kısayol | İş |
|---|---|
| ⌘K / ⌘N | Komut paleti: ara, sayfaya git ya da "netflix 229,99", "elektrik 850", "Ali 500" yazarak hızlı kayıt |
| ⌘1 – ⌘9, ⌘0 | Sayfalar arasında geçiş (sıra kenar çubuğundaki gibi) |
| ⌘O | Ekstre yükle |
| ⌘H | Tutarları gizle / göster (ekran paylaşırken) |
| ⌘B | Yedek al / geri yükle |
| ⌘L | Tema (sistem / açık / koyu) |

Komut paletinde "geçen ay ne kadar harcadım?", "bu ay ne kadar harcayabilirim?" gibi sorular doğrudan cevaplanır;
son kullanılan işlemler en üstte çıkar. Satırlardaki düğmelere Tab ile de ulaşılır.

Listelerde ad ve tutarlar tıklanınca yerinde düzenlenir (Enter kaydeder, Esc vazgeçer). Silme ve benzeri işlemler alttaki bildirimden geri alınabilir.

## Veri ve gizlilik
- Her platformda aynı depo (`PayloadStore`, yedekle aynı JSON yapısı): Mac'te
  `~/Library/Application Support/KisiselERP/budget-veri.bin` + `ekstreler/` klasörü (her ekstre ayrı dosya).
  Dosyalar AES-256-GCM ile şifreli; 32 baytlık anahtar macOS **Anahtar Zinciri**'nde (`KisiselERP`), iOS'ta
  Keychain'de, Android'de Keystore ile sarılı.
- Eski sürümlerin SQLCipher veritabanı (`erp.db`) ilk açılışta yeni dosyaya taşınır ve `erp-sqlite-eski.db`
  adıyla kenarda bırakılır (silinmez).
- Ekstrelerin ham metni saklanır; okuyucular düzeltildiğinde (`StatementParsers.VERSION` artırılınca)
  eski ekstreler açılışta otomatik yeniden işlenir. Yapay zekâyla okunan ekstreler `#BUDGET-EKSTRE-JSON 1`
  başlıklı ham metin olarak saklanır (yedek biçimi 2; eski sürümler bu yedekleri açmayı reddeder).
- Gerçek ekstre PDF'leri repoya konmaz (`.gitignore`).

## Yapay zekâ (isteğe bağlı)
- Ayarlar › Yapay zekâ'ya kişisel OpenRouter anahtarı girilir (uygulamaya gömülü anahtar yok; her arkadaş kendi
  anahtarını kullanır). Anahtar cihazda veri anahtarıyla şifreli ayrı dosyada durur, yedeğe girmez.
- **Belge okuma:** ekstre PDF'leri, banka uygulaması ekran görüntüleri ve fişler `anthropic/claude-haiku-5.5`'e
  gönderilir (`provider.data_collection = deny`). Her banka okunur; işyeri adı sadeleşir, kategori seçilir,
  havale/EFT/maaş gibi hesap hareketleri kart harcaması sayılmaz. Ekstre toplamı cihazda doğrulanır; tutmazsa
  önizlemede uyarı çıkar. Excel/CSV önce cihazda okunur, tanınmazsa metin olarak gönderilir.
  Anahtar yoksa, bağlantı yoksa ya da model okuyamazsa cihazdaki okuyuculara dönülür.
  Maliyet: ekran görüntüsü ≈ 0,1 sent, tam ekstre ≈ 1 sent.
- **Asistan** sayfası (ya da ⌘K'de "Asistana sor"): "bu ay markete ne kadar harcadım?", "dün 250 TL benzin aldım".
  Asistan verileri araçlarla okur; ekleme/değiştirme yalnızca önerilir, "Uygula" denince kaydedilir.
- **Aylık özet:** genel bakışta limit, harcama hızı, olağandışı işlem, abonelik ve son ödeme uyarıları cihazda
  hesaplanır; "Yorumla" ile yapay zekâ kısa bir değerlendirme yazar (yalnızca rakamlar gider).

## Yedekleme
- Kenar çubuğundaki şifreli veri kutusuna tıklayın (ya da ⌘K → "Yedek al"). Yedek, kullanıcının belirlediği
  parolayla şifrelenmiş tek bir `.erpyedek` dosyasıdır: PBKDF2-HMAC-SHA256 (310.000 tur) + AES-256-GCM.
  Veritabanı anahtarından bağımsızdır; Mac değişse ya da Anahtar Zinciri kaybolsa da dosya + parola yeterlidir.
- İçerik: ekstrelerin ham metni (geri yüklenirken yeniden okunur), abonelikler, faturalar, kişiler,
  hesaplaşmalar, kart adları ve aktif/pasif durumları.
- Otomatik yedek: parola Anahtar Zinciri'nde hatırlanıyorsa haftada bir, uygulama açılırken
  varsayılan olarak `iCloud Drive/Kişisel ERP Yedekleri` klasörüne yazılır; son 8 otomatik yedek tutulur.
- Geri yükleme tüm veriyi değiştirir; önceki hâl uygulama klasörüne `geri-yukleme-oncesi-<tarih>.erpyedek` olarak kaydedilir.

## Pasif kartlar
Son ekstresi, yüklenen en yeni ekstreden 50 günden eski olan kart otomatik olarak pasif sayılır ve toplam borç,
yaklaşan ödemeler, faiz ve taksit hesaplarından çıkar. Ekstreler sayfasında her kart için Aktif / Pasif / Otomatik seçilebilir.

## Bütçe sayfaları
- **Aylık bütçe:** gelirler (maaş günü + tutar), sabit giderler (abonelik, fatura, taksit) ve kategori limitleri;
  "bu ay kalan harcanabilir tutar" = gelir − sabit giderler − harcanan. Aşılan limit sayısı kenar çubuğunda görünür.
- **Kategoriler:** işlemler iş yeri adına göre otomatik kategorilenir; işlem satırındaki kategori çipinden değiştirilen
  kategori aynı iş yerinin sonraki işlemlerine öğrenilir. İş yeri adı da yerinde düzeltilebilir (Enpara'daki harf kayıpları için).
- **Not ve etiket:** her işleme not ve etiket eklenir, işlemler etiketle süzülür.
- **Takvim:** kart, abonelik, fatura, gelir ve deneme bitişleri tek takvimde. Son ödemeye 2 gün kala
  macOS bildirimi gelir (uygulama açıkken; takvim sayfasından kapatılabilir).
- **İstatistik:** aylara göre kategori kırılımlı harcama, haftanın günleri, en çok artan iş yerleri, faiz maliyetinin seyri.
- **Satın alma planı:** mobilya, bilgisayar, sağlık gibi büyük harcamalar için hedef. Hedef tarih verilirse her ay
  ayrılması gereken tutar, aylık tutar verilirse alınabilecek ay hesaplanır; taksitle alınacaksa taksitler ilgili
  aylarda Aylık bütçe'ye eklenir. Hızlı ekleme: "Koltuk takımı 45.000 haziran", "Laptop 60000 6 ay".
- **Tarihleri düzenleme:** Ekstreler sayfasında kartın "Kesim ayın …'i" çipinden hesap kesim ve son ödeme günü
  değiştirilir (hafta sonuna düşen son ödeme pazartesiye kayar). Abonelik ve fatura satırlarında tarihe tıklayıp
  takvimden yeni gün seçilir; Takvim sayfasında da her olayın üzerine gelince tarih değiştirilebilir.
- **Kart ödemesi:** ekstre sonrası yapılan ödeme "Ödedim" ile kaydedilir; kart "ödendi / kısmen / bekliyor" olarak görünür.

## CSV
- İşlemler, abonelikler ve faturalar CSV olarak dışa aktarılır (Excel uyumlu, `;` ayraçlı, UTF-8).
- Okuyucusu olmayan bir bankanın ya da banka hesabının dökümü CSV olarak içe aktarılabilir (⌘K → "CSV içe aktar" ya da
  dosyayı pencereye sürükleyin). Sütunlar otomatik bulunur, önizlemede kontrol edilir. Bu ekstreler toplam kart borcuna katılmaz.

## Kilit
⌘K → "Uygulama kilidi": açılışta ve 10 dakika boşta kalınca Touch ID ya da Mac parolası istenir. İlk kullanımda
küçük bir yardımcı program derlenir (Xcode komut satırı araçları gerekir).

## Döviz kuru
Abonelikler sayfasındaki yenile düğmesi TCMB'nin herkese açık günlük kur dosyasını okur (döviz satış). İstek kişisel veri içermez.
