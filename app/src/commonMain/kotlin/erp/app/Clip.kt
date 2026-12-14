package erp.app

import androidx.compose.ui.platform.ClipEntry

/** Panoya yazılacak düz metin; pano kaydının biçimi platforma özgüdür (AWT, ClipData, UIPasteboard). */
expect fun plainTextClip(text: String): ClipEntry
