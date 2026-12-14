package erp.app

import androidx.compose.ui.platform.ClipEntry

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
actual fun plainTextClip(text: String): ClipEntry = ClipEntry(java.awt.datatransfer.StringSelection(text))
