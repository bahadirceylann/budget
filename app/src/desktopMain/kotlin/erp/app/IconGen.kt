package erp.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import erp.app.ui.drawLogo
import org.jetbrains.skia.EncodedImageFormat
import java.io.File

/**
 * Geliştirme aracı: uygulama simgesini macOS .iconset klasörü olarak çizer.
 * ./gradlew :app:iconset  →  iconutil ile .icns'e çevrilir.
 */
fun main(args: Array<String>) {
    val out = File(args.first()).apply { mkdirs() }
    for (base in listOf(16, 32, 128, 256, 512)) for (scale in listOf(1, 2)) {
        val px = base * scale
        // macOS simgelerinde kenarda ~%10 boşluk bırakılır
        val scene = ImageComposeScene(px, px, Density(1f)) {
            Canvas(Modifier.fillMaxSize().padding((px * 0.09f).dp)) { drawLogo() }
        }
        val name = if (scale == 1) "icon_${base}x$base.png" else "icon_${base}x$base@2x.png"
        File(out, name).writeBytes(scene.render().encodeToData(EncodedImageFormat.PNG)!!.bytes)
        scene.close()
    }
}
