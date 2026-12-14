package erp.core

import erp.core.backup.BackupPayload
import erp.core.budget.UserData
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.StructureKind
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Yedek / veri dosyasının alan listesini sürüm numarasına kilitler. Bir alan eklenip [UserData.VERSION] ya da
 * [BackupPayload.FORMAT] artırılmazsa eski uygulama yeni dosyayı reddetmek yerine bilmediği alanları sessizce
 * düşürür ve sonraki kayıtta siler. Bu test kırmızıysa: sürümü artır, ardından [PINNED]'e yeni satırı ekle.
 */
class BackupSchemaTest {
    private companion object {
        /** "FORMAT.VERSION" → o sürümdeki alan listesinin parmak izi. */
        val PINNED = mapOf(
            "1.2" to 1607668800,
            // 2: yapay zekâyla okunan ekstreler (#BUDGET-EKSTRE-JSON ham metni); alanlar aynı
            "2.2" to 1607668800,
        )
    }

    @OptIn(ExperimentalSerializationApi::class)
    private fun fields(d: SerialDescriptor, seen: MutableSet<String> = mutableSetOf(), out: MutableList<String> = mutableListOf()): List<String> {
        when (d.kind) {
            StructureKind.CLASS, StructureKind.OBJECT -> {
                val name = d.serialName.removeSuffix("?").substringAfterLast('.')
                if (!seen.add(name)) return out
                for (i in 0 until d.elementsCount) {
                    out += "$name.${d.getElementName(i)}"
                    fields(d.getElementDescriptor(i), seen, out)
                }
            }
            StructureKind.LIST, StructureKind.MAP -> for (i in 0 until d.elementsCount) fields(d.getElementDescriptor(i), seen, out)
            else -> if (d.isNullable && d.elementsCount > 0) for (i in 0 until d.elementsCount) fields(d.getElementDescriptor(i), seen, out)
        }
        return out
    }

    @Test fun addingAFieldRequiresAVersionBump() {
        val list = fields(BackupPayload.serializer().descriptor).sorted()
        val print = list.joinToString("\n").hashCode()
        val key = "${BackupPayload.FORMAT}.${UserData.VERSION}"
        assertEquals(PINNED[key], print,
            "Yedek alanları değişti ($key). UserData.VERSION ya da BackupPayload.FORMAT'ı artırıp PINNED'e \"yeni\" to $print ekleyin.\n" +
                list.joinToString("\n"))
    }

    @Test fun olderVersionNumbersAreUpgradedOnRead() {
        val text = """{"format":1,"createdAt":"2026-12-08","statements":[],"userData":{"version":1}}"""
        assertEquals(UserData.VERSION, BackupPayload.decode(text).userData.version)
        assertEquals(UserData.VERSION, UserData.decode("""{"version":1}""").version)
    }
}
