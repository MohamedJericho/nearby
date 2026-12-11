package chat.jericho.nearby.ui

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter

/** Renders a QR code for a pairing payload. */
object Qr {
    fun bitmap(text: String, sizePx: Int): Bitmap? = try {
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, sizePx, sizePx)
        val bitmap = Bitmap.createBitmap(matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
        for (x in 0 until matrix.width) {
            for (y in 0 until matrix.height) {
                bitmap.setPixel(x, y, if (matrix[x, y]) Color.BLACK else Color.WHITE)
            }
        }
        bitmap
    } catch (error: Exception) {
        null
    }

    const val PREFIX = "JNB1:"

    fun payload(identityHex: String): String = PREFIX + identityHex

    fun identityFromPayload(payload: String): String? =
        if (payload.startsWith(PREFIX)) payload.removePrefix(PREFIX).trim().lowercase() else null
}
