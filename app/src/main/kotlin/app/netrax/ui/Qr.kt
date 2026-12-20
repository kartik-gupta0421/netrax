package app.netrax.ui

import androidx.core.graphics.createBitmap
import androidx.core.graphics.set
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter

@Composable
fun QrCode(text: String, modifier: Modifier = Modifier) {
    val bmp = remember(text) {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 2))
        val b = createBitmap(m.width, m.height)
        for (y in 0 until m.height) for (x in 0 until m.width) b[x, y] = if (m[x, y]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        b.asImageBitmap()
    }
    Image(bmp, contentDescription = "QR code", modifier = modifier, filterQuality = FilterQuality.None)
}
