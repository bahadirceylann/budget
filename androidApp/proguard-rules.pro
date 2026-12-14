# Budget — release kod küçültme kuralları (R8)

# PDFBox (Android uyarlaması): yazı tipi ve filtre sınıfları ekstre okurken dolaylı yüklenir; küçültme
# metin çıkarmayı bozmasın diye tamamı korunur. İsteğe bağlı JPEG2000 çözücüsü uygulamada yok.
-keep class com.tom_roush.pdfbox.** { *; }
-keep class com.tom_roush.fontbox.** { *; }
-keep class com.tom_roush.harmony.** { *; }
-dontwarn com.gemalto.jp2.JP2Decoder
-dontwarn com.tom_roush.**

# Hata raporlarında satır numaraları okunabilsin
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
