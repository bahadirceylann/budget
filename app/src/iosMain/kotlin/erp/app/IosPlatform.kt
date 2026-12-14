@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package erp.app

import kotlinx.cinterop.*
import erp.core.text.tr
import platform.CoreCrypto.CCKeyDerivationPBKDF
import platform.CoreCrypto.kCCPBKDF2
import platform.CoreCrypto.kCCPRFHmacAlgSHA256
import platform.CoreCrypto.kCCSuccess
import platform.Foundation.*
import platform.Security.SecRandomCopyBytes
import platform.Security.kSecRandomDefault
import platform.CoreGraphics.CGRectMake
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerViewController
import platform.UIKit.UIUserInterfaceStyle
import platform.UIKit.UIViewController
import platform.UIKit.UIWindow
import platform.UIKit.popoverPresentationController
import platform.UniformTypeIdentifiers.UTType
import platform.UniformTypeIdentifiers.UTTypeCommaSeparatedText
import platform.UniformTypeIdentifiers.UTTypeData
import platform.UniformTypeIdentifiers.UTTypePlainText
import platform.UniformTypeIdentifiers.UTTypeTabSeparatedText
import platform.darwin.NSObject
import platform.posix.memcpy
import platform.zlib.*

/**
 * AES-GCM, Swift tarafında CryptoKit ile yapılır (Kotlin/Native CryptoKit'i doğrudan çağıramaz).
 * Swift'teki `CryptoKitGcm` sınıfı bu arayüzü uygular ve `MainViewController`'a verilir.
 */
/** PDF'ten düz metin (Swift'teki PDFKit). Birden çok sıralama döner; okuyucu en tutarlısını seçer. */
interface PdfTextBridge {
    fun texts(path: String): List<String>
    /** Metni olmayan (taranmış) PDF: sayfalar görüntüye çevrilip cihazda (Vision) okunur; sayfa başına bir döküm. */
    fun ocr(path: String): List<String>
}

/**
 * Fotoğraflar'dan ekran görüntüsü seçip cihazda (Vision) okur. Her görüntü için satır başına
 * "x<TAB>y<TAB>w<TAB>h<TAB>metin" dökümü [ScreenshotReceiver]'a iletilir; görüntü hiçbir yere gönderilmez.
 */
interface ScreenshotBridge {
    fun pick(receiver: ScreenshotReceiver)
    /** Dosyalar'dan seçilen görüntü dosyasının (JPEG, PNG, HEIC…) aynı biçimdeki dökümü; açılamazsa null. */
    fun read(path: String): String?
    /** Görüntüyü yapay zekâya gidecek JPEG'e çevirir (uzun kenar ≤ 2000 px); açılamazsa null. */
    fun jpeg(data: NSData): NSData?
}

/**
 * Fotoğraflar'dan seçilen görüntülerin sonucu: cihazdaki OCR dökümleri ve (yapay zekâ için) küçültülmüş JPEG'ler.
 * Anahtar yoksa JPEG'ler kullanılmaz, cihazdan çıkmaz.
 */
class ScreenshotReceiver(private val onResult: (List<String>, List<ByteArray>) -> Unit) {
    fun receive(dumps: List<String>) = onResult(dumps, emptyList())
    fun receive(dumps: List<String>, images: List<NSData>) = onResult(dumps, images.map { it.toByteArray() })
}

interface AesGcmBridge {
    /** Şifreli metin + 16 baytlık etiket; hata olursa null. */
    fun seal(key: NSData, iv: NSData, aad: NSData, plain: NSData): NSData?
    /** Etiket tutmazsa null. */
    fun open(key: NSData, iv: NSData, aad: NSData, sealed: NSData): NSData?
}

/** Veri dosyasının anahtarı için Keychain köprüsü (Swift'teki KeychainKey). */
interface KeychainBridge {
    /** Anahtar; yoksa ya da okunamadıysa null ([lastStatus] nedenini söyler). */
    fun loadKey(): NSData?
    /** Son [loadKey]'in OSStatus'u (0: bulundu, -25300: yok). */
    fun lastStatus(): Int
    /** Yeni anahtarı ekler; OSStatus döner. */
    fun storeKey(key: NSData): Int
}

class IosKeychain(private val k: KeychainBridge) : DataFileCipher.KeyStore {
    override fun load(): DataFileCipher.KeyStore.Result {
        val key = k.loadKey()
        val status = k.lastStatus()
        return when {
            key != null && status == 0 -> DataFileCipher.KeyStore.Result.Found(key.toByteArray())
            status == ERR_NOT_FOUND -> DataFileCipher.KeyStore.Result.Missing
            else -> DataFileCipher.KeyStore.Result.Unavailable("Keychain $status")
        }
    }

    override fun create(key: ByteArray) {
        val status = k.storeKey(key.toNSData())
        check(status == 0) { tr("Anahtar Keychain'e kaydedilemedi ($status)", "Could not save the key to the Keychain ($status)") }
    }

    private companion object { const val ERR_NOT_FOUND = -25300 }
}

fun ByteArray.toNSData(): NSData = if (isEmpty()) NSData() else usePinned { NSData.create(bytes = it.addressOf(0), length = size.toULong()) }

fun NSData.toByteArray(): ByteArray {
    val n = length.toInt()
    if (n == 0) return ByteArray(0)
    return ByteArray(n).also { out -> out.usePinned { memcpy(it.addressOf(0), bytes, length) } }
}

class IosCrypto(private val gcm: AesGcmBridge) : CryptoPrimitives {
    override fun random(size: Int): ByteArray {
        val out = ByteArray(size)
        out.usePinned { check(SecRandomCopyBytes(kSecRandomDefault, size.toULong(), it.addressOf(0)) == 0) { "Rastgele sayı üretilemedi" } }
        return out
    }

    override fun pbkdf2(password: CharArray, salt: ByteArray, iterations: Int, keyBytes: Int): ByteArray {
        val pw = password.concatToString().encodeToByteArray()
        val out = ByteArray(keyBytes)
        val rc = pw.usePinned { p ->
            salt.usePinned { s ->
                out.usePinned { o ->
                    CCKeyDerivationPBKDF(
                        kCCPBKDF2, if (pw.isEmpty()) null else p.addressOf(0).reinterpret(), pw.size.toULong(),
                        s.addressOf(0).reinterpret(), salt.size.toULong(), kCCPRFHmacAlgSHA256, iterations.toUInt(),
                        o.addressOf(0).reinterpret(), keyBytes.toULong(),
                    )
                }
            }
        }
        pw.fill(0)
        check(rc == kCCSuccess) { "Anahtar türetilemedi ($rc)" }
        return out
    }

    override fun aesGcmSeal(key: ByteArray, iv: ByteArray, aad: ByteArray, plain: ByteArray): ByteArray =
        gcm.seal(key.toNSData(), iv.toNSData(), aad.toNSData(), plain.toNSData())?.toByteArray() ?: error("Şifrelenemedi")

    override fun aesGcmOpen(key: ByteArray, iv: ByteArray, aad: ByteArray, sealed: ByteArray): ByteArray? =
        gcm.open(key.toNSData(), iv.toNSData(), aad.toNSData(), sealed.toNSData())?.toByteArray()

    override fun gzip(data: ByteArray): ByteArray = zlibRun(data, compress = true)
    override fun gunzip(data: ByteArray): ByteArray = zlibRun(data, compress = false)
    override fun gunzipLimited(data: ByteArray, maxBytes: Long): ByteArray = zlibRun(data, compress = false, maxBytes)

    /** zlib ile gzip (windowBits 16 + 15) sıkıştırma / açma; açılan veri [maxBytes]'ı aşarsa durur. */
    private fun zlibRun(input: ByteArray, compress: Boolean, maxBytes: Long = 256L * 1024 * 1024): ByteArray = memScoped {
        val strm = alloc<z_stream>()
        val init = if (compress) deflateInit2_(strm.ptr, Z_DEFAULT_COMPRESSION, Z_DEFLATED, 16 + 15, 8, Z_DEFAULT_STRATEGY, ZLIB_VERSION, sizeOf<z_stream>().toInt())
        else inflateInit2_(strm.ptr, 16 + 15, ZLIB_VERSION, sizeOf<z_stream>().toInt())
        check(init == Z_OK) { "zlib başlatılamadı ($init)" }
        val out = mutableListOf<ByteArray>()
        val chunk = ByteArray(64 * 1024)
        try {
            input.usePinned { inp ->
                strm.next_in = if (input.isEmpty()) null else inp.addressOf(0).reinterpret()
                strm.avail_in = input.size.toUInt()
                chunk.usePinned { buf ->
                    while (true) {
                        strm.next_out = buf.addressOf(0).reinterpret()
                        strm.avail_out = chunk.size.toUInt()
                        val rc = if (compress) deflate(strm.ptr, Z_FINISH) else inflate(strm.ptr, Z_NO_FLUSH)
                        val produced = chunk.size - strm.avail_out.toInt()
                        if (produced > 0) out += chunk.copyOf(produced)
                        if (rc == Z_STREAM_END) break
                        // Açılan veri sınırı: bozuk / kötü niyetli yedek belleği doldurmasın (zip bombası)
                        if (!compress && out.sumOf { it.size.toLong() } > maxBytes) throw BackupTooLargeException()
                        check(rc == Z_OK || rc == Z_BUF_ERROR && produced > 0) { "Yedek açılamadı (zlib $rc)" }
                    }
                }
            }
        } finally {
            if (compress) deflateEnd(strm.ptr) else inflateEnd(strm.ptr)
        }
        val total = ByteArray(out.sumOf { it.size })
        var p = 0
        out.forEach { it.copyInto(total, p); p += it.size }
        total
    }
}

object IosFiles {
    private val fm get() = NSFileManager.defaultManager

    private fun dir(kind: NSSearchPathDirectory): String {
        val d = NSSearchPathForDirectoriesInDomains(kind, NSUserDomainMask, true).first() as String
        fm.createDirectoryAtPath(d, withIntermediateDirectories = true, attributes = null, error = null)
        return d
    }

    /** Uygulamanın veri dosyası (Dosyalar'da görünmez). */
    val dataFile get() = dir(NSApplicationSupportDirectory) + "/budget-veri.json"

    /** Yapay zekâ anahtarı (veri anahtarıyla şifreli; Dosyalar'da görünmez, yedeğe girmez). */
    val aiKeyFile get() = dir(NSApplicationSupportDirectory) + "/yz-anahtari.bin"

    /** Ham ekstrelerin (her biri kendi şifreli dosyasında) klasörü; Dosyalar'da görünmez. */
    val statementsDir: String get() = (dir(NSApplicationSupportDirectory) + "/ekstreler").also {
        fm.createDirectoryAtPath(it, withIntermediateDirectories = true, attributes = null, error = null)
    }

    /** [statementsDir] içindeki ".bin" dosyaları; klasör okunamazsa hata fırlatır. */
    fun listBlobs(): List<String> {
        val all = fm.contentsOfDirectoryAtPath(statementsDir, null) ?: error(tr("Ekstre klasörü okunamadı", "Could not read the statements folder"))
        return all.filterIsInstance<String>().filter { it.endsWith(".bin") }
    }

    fun remove(path: String) {
        if (fm.fileExistsAtPath(path)) check(fm.removeItemAtPath(path, null)) { tr("Dosya silinemedi", "Could not delete file") }
    }

    /** Dosyalar › Bu iPhone'da › Budget klasörü. */
    val documents get() = dir(NSDocumentDirectory)

    /**
     * [path] dosyasını uygulamanın kendi (Dosyalar'da görünmeyen) kurtarma klasörüne [name] adıyla, Veri Koruması
     * (tam) ile kopyalar; başarırsa true.
     */
    fun copyToRecovery(path: String, name: String): Boolean {
        val dir = dir(NSApplicationSupportDirectory) + "/kurtarilan"
        val protection = mapOf<Any?, Any?>(platform.Foundation.NSFileProtectionKey to platform.Foundation.NSFileProtectionComplete)
        fm.createDirectoryAtPath(dir, withIntermediateDirectories = true, attributes = protection, error = null)
        val target = "$dir/$name"
        if (!fm.copyItemAtPath(path, toPath = target, error = null)) return false
        fm.setAttributes(protection, ofItemAtPath = target, error = null)
        return true
    }

    /**
     * Dışarıdan açılan dosyanın uygulamaya alınmış geçici kopyası mı (Dosyalar'dan seçilen ya da "Budget ile aç"
     * ile gelen)? Bunlar okunduktan sonra silinir: ekstre ve CSV şifresiz metindir, geçici klasörde kalmasın.
     */
    fun isTransientCopy(path: String) = path.startsWith(platform.Foundation.NSTemporaryDirectory().trimEnd('/')) || "-Inbox/" in path

    fun discardTransient(path: String) {
        if (isTransientCopy(path)) fm.removeItemAtPath(path, null)
    }

    /** Dosya yoksa null; var ama okunamıyorsa (cihaz kilitli) hata fırlatır. */
    fun readBytesOrNull(path: String): ByteArray? = if (!fm.fileExistsAtPath(path)) null else readBytes(path)

    fun readBytes(path: String): ByteArray = NSData.dataWithContentsOfFile(path)?.toByteArray() ?: error(tr("Dosya okunamadı", "Could not read file"))

    /** Atomik yazar; cihaz kilitliyken dosya okunamaz (Veri Koruması: tam). */
    fun writeProtected(path: String, bytes: ByteArray) {
        val ok = bytes.toNSData().writeToFile(path, options = NSDataWritingAtomic or NSDataWritingFileProtectionComplete, error = null)
        check(ok) { tr("Dosya yazılamadı", "Could not write file") }
    }
}

/** Şu anki yerel zaman, masaüstündeki gibi "2026-12-03T11:08:42". */
fun nowStamp(): String {
    val f = NSDateFormatter().apply {
        dateFormat = "yyyy-MM-dd'T'HH:mm:ss"
        locale = NSLocale(localeIdentifier = "en_US_POSIX")
    }
    return f.stringFromDate(NSDate())
}

/** Belge seçici. Temsilci (delegate) zayıf tutulduğu için burada saklanır. */
object IosPicker {
    private var delegate: NSObject? = null

    private class Delegate(val onPick: (List<String>) -> Unit) : NSObject(), UIDocumentPickerDelegateProtocol {
        override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
            onPick(didPickDocumentsAtURLs.mapNotNull { (it as? NSURL)?.path })
            delegate = null
        }
        override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) { delegate = null }
    }

    private fun topController(): UIViewController? {
        var vc = UIApplication.sharedApplication.keyWindow?.rootViewController
            ?: UIApplication.sharedApplication.windows.firstOrNull()?.let { (it as platform.UIKit.UIWindow).rootViewController }
        while (vc?.presentedViewController != null) vc = vc.presentedViewController
        return vc
    }

    /** Tek dosya seçtirir (ör. geri yüklenecek yedek); seçilen dosyanın kopyasının yolunu verir. */
    fun pick(onPick: (String) -> Unit) = present(multiple = false) { it.firstOrNull()?.let(onPick) }

    /** Birden çok dosya seçtirir (aynı anda birkaç PDF ekstre). */
    fun pickMany(onPick: (List<String>) -> Unit) = present(multiple = true, onPick)

    private fun present(multiple: Boolean, onPick: (List<String>) -> Unit) {
        val types = listOfNotNull(
            UTType.typeWithFilenameExtension("erpyedek"), UTTypeCommaSeparatedText, UTTypeTabSeparatedText, UTTypePlainText,
            UTType.typeWithFilenameExtension("pdf"), UTTypeData,
        )
        val picker = UIDocumentPickerViewController(forOpeningContentTypes = types, asCopy = true)
        val d = Delegate(onPick)
        delegate = d
        picker.delegate = d
        picker.allowsMultipleSelection = multiple
        topController()?.presentViewController(picker, animated = true, completion = null)
    }

    /** Kaydedilen dosyayı iOS paylaşım menüsüyle (AirDrop, Dosyalar, Mesajlar…) paylaşır. */
    fun share(path: String) {
        val vc = topController() ?: return
        val sheet = UIActivityViewController(activityItems = listOf(NSURL.fileURLWithPath(path)), applicationActivities = null)
        sheet.popoverPresentationController?.let { pop ->
            pop.sourceView = vc.view
            pop.sourceRect = CGRectMake(0.0, 0.0, 1.0, 1.0)
            pop.permittedArrowDirections = 0UL
        }
        vc.presentViewController(sheet, animated = true, completion = null)
    }
}

object IosSystemUi {
    /** Uygulama içi tema seçimine göre iOS durum çubuğu (saat/pil) ve sistem pencerelerinin stilini günceller. */
    fun applyTheme(mode: ThemeMode) {
        val style = when (mode) {
            ThemeMode.DARK -> UIUserInterfaceStyle.UIUserInterfaceStyleDark
            ThemeMode.LIGHT -> UIUserInterfaceStyle.UIUserInterfaceStyleLight
            ThemeMode.SYSTEM -> UIUserInterfaceStyle.UIUserInterfaceStyleUnspecified
        }
        UIApplication.sharedApplication.windows.forEach { w ->
            (w as? UIWindow)?.overrideUserInterfaceStyle = style
        }
    }
}
