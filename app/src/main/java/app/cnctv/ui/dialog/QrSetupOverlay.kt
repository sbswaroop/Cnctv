package app.cnctv.ui.dialog

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import app.cnctv.R
import app.cnctv.data.prefs.QrConfigPayload
import app.cnctv.data.prefs.QrSetupServer
import app.cnctv.ui.AccentStyler
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter

class QrSetupOverlay(
    private val context: Context,
    private val rootView: View,
    private val onPayloadReceived: (QrConfigPayload) -> Unit,
    private val onClose: () -> Unit
) {
    private val qrImage: ImageView = rootView.findViewById(R.id.qrSetupImage)
    private val urlText: TextView = rootView.findViewById(R.id.qrSetupUrlText)
    private val closeBtn: TextView = rootView.findViewById(R.id.btnQrSetupClose)

    private val server = QrSetupServer { payload -> onPayloadReceived(payload) }

    init {
        closeBtn.setOnClickListener { hide(); onClose() }
    }

    fun applyAccent(color: Int) {
        val d = context.resources.displayMetrics.density
        closeBtn.background = AccentStyler.pillBackground(color, 16f * d, Color.parseColor("#26FFFFFF"))
        closeBtn.setTextColor(AccentStyler.pillTextColor(color))
    }

    fun isVisible(): Boolean = rootView.visibility == View.VISIBLE

    fun show() {
        rootView.visibility = View.VISIBLE
        val url = server.start()
        if (url != null) {
            urlText.text = url
            qrImage.setImageBitmap(generateQrBitmap(url, 380))
        } else {
            urlText.text = "No Wi-Fi / LAN IP address found"
            qrImage.setImageBitmap(null)
        }
        closeBtn.post { closeBtn.requestFocus() }
    }

    fun hide() {
        server.stop()
        rootView.visibility = View.GONE
    }

    fun handleBack(): Boolean {
        if (!isVisible()) return false
        hide()
        onClose()
        return true
    }

    fun release() { server.release() }

    private fun generateQrBitmap(content: String, sizePx: Int): Bitmap? {
        return try {
            val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx)
            val pixels = IntArray(sizePx * sizePx)
            for (y in 0 until sizePx) {
                val offset = y * sizePx
                for (x in 0 until sizePx) {
                    pixels[offset + x] = if (matrix.get(x, y)) Color.BLACK else Color.WHITE
                }
            }
            Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.RGB_565).apply {
                setPixels(pixels, 0, sizePx, 0, 0, sizePx, sizePx)
            }
        } catch (_: Exception) {
            null
        }
    }
}
