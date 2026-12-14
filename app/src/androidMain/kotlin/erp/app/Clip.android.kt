package erp.app

import androidx.compose.ui.platform.ClipEntry

actual fun plainTextClip(text: String): ClipEntry = ClipEntry(android.content.ClipData.newPlainText("Budget", text))
