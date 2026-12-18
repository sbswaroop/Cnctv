package app.cnctv.ui.dialog

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import app.cnctv.R
import app.cnctv.ui.AccentStyler
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors

class DonateOverlay(
    private val context: Context,
    private val rootView: View,
    private val onToast: (String) -> Unit,
    private val onClose: () -> Unit
) {

    private data class CryptoOption(
        val id: String,
        val shortLabel: String,
        val title: String,
        val network: String,
        val address: String
    )

    private val backBtn: ImageView = rootView.findViewById(R.id.donateBackBtn)
    private val monthText: TextView = rootView.findViewById(R.id.donateMonthText)
    private val goalText: TextView = rootView.findViewById(R.id.donateGoalText)
    private val progressBar: ProgressBar = rootView.findViewById(R.id.donateProgressBar)
    private val supportersText: TextView = rootView.findViewById(R.id.donateSupportersText)
    private val btnBmc: TextView = rootView.findViewById(R.id.btnDonateBmc)
    private val btnUpi: TextView = rootView.findViewById(R.id.btnDonateUpi)
    private val btnSite: TextView = rootView.findViewById(R.id.btnDonateSite)
    private val cryptoTabsContainer: LinearLayout = rootView.findViewById(R.id.cryptoTabsContainer)
    private val cryptoQrImage: ImageView = rootView.findViewById(R.id.cryptoQrImage)
    private val cryptoNetworkLabel: TextView = rootView.findViewById(R.id.cryptoNetworkLabel)
    private val cryptoAddressText: TextView = rootView.findViewById(R.id.cryptoAddressText)
    private val cryptoWarningText: TextView = rootView.findViewById(R.id.cryptoWarningText)

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val tabViews = ArrayList<TextView>()
    private var selectedCrypto = CRYPTO_OPTIONS.first()
    private var accentColor = Color.parseColor("#0A84FF")

    init {
        backBtn.setOnClickListener { hideAndNotify() }
        btnBmc.setOnClickListener { openUrl(BMC_URL) }
        btnUpi.setOnClickListener { openUrl(UPI_URL) }
        btnSite.setOnClickListener { openUrl(DONATE_PAGE_URL) }
        buildCryptoTabs()
    }

    fun applyAccent(color: Int) {
        accentColor = color
        val density = context.resources.displayMetrics.density
        val r = 18f * density
        val normalBg = Color.parseColor("#26FFFFFF")
        listOf(btnBmc, btnUpi, btnSite).forEach { btn ->
            btn.background = AccentStyler.pillBackground(color, r, normalBg)
            btn.setTextColor(AccentStyler.pillTextColor(color))
        }
        backBtn.background = AccentStyler.pillBackground(color, 14f * density)
        progressBar.progressTintList = ColorStateList.valueOf(color)
        updateTabStyles()
    }

    fun isVisible(): Boolean = rootView.visibility == View.VISIBLE

    fun show() {
        rootView.visibility = View.VISIBLE
        selectCrypto(selectedCrypto)
        fetchLiveStats()
        btnBmc.post { btnBmc.requestFocus() }
    }

    fun hide() {
        rootView.visibility = View.GONE
    }

    fun handleBack(): Boolean {
        if (!isVisible()) return false
        hideAndNotify()
        return true
    }

    private fun hideAndNotify() {
        hide()
        onClose()
    }

    private fun buildCryptoTabs() {
        cryptoTabsContainer.removeAllViews()
        tabViews.clear()
        val density = context.resources.displayMetrics.density
        for (opt in CRYPTO_OPTIONS) {
            val tv = TextView(context).apply {
                text = opt.shortLabel
                textSize = 12f
                gravity = Gravity.CENTER
                isFocusable = true
                isClickable = true
                val hPad = (10 * density).toInt()
                val vPad = (6 * density).toInt()
                setPadding(hPad, vPad, hPad, vPad)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = (6 * density).toInt() }
                setOnClickListener { selectCrypto(opt) }
            }
            tabViews.add(tv)
            cryptoTabsContainer.addView(tv)
        }
        updateTabStyles()
    }

    private fun updateTabStyles() {
        val density = context.resources.displayMetrics.density
        val r = 12f * density
        tabViews.forEachIndexed { idx, tv ->
            val opt = CRYPTO_OPTIONS[idx]
            val selected = opt.id == selectedCrypto.id
            tv.isSelected = selected
            tv.background = AccentStyler.pillBackground(accentColor, r, Color.parseColor("#22FFFFFF"))
            tv.setTextColor(AccentStyler.pillTextColor(accentColor))
        }
    }

    private fun selectCrypto(opt: CryptoOption) {
        selectedCrypto = opt
        cryptoNetworkLabel.text = opt.title
        cryptoAddressText.text = opt.address
        cryptoWarningText.text = "Only send on ${opt.network} network."
        updateTabStyles()
        cryptoQrImage.setImageBitmap(generateQrBitmap(opt.address, 360))
    }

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

    private fun fetchLiveStats() {
        monthText.text = "Fetching live donation goal..."
        executor.execute {
            try {
                val conn = (URL(STATS_API_URL).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8_000
                    readTimeout = 10_000
                    setRequestProperty("User-Agent", "cnc-tv/1.0")
                }
                val body = try {
                    if (conn.responseCode !in 200..299) throw IllegalStateException("HTTP ${conn.responseCode}")
                    conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                } finally {
                    conn.disconnect()
                }
                val json = JSONObject(body)
                val month = json.optString("month", "This Month")
                val total = json.optDouble("totalUsd", 0.0)
                val goal = json.optDouble("targetGoalUsd", 200.0)
                val pct = json.optInt("percent", 0)
                val supporters = json.optInt("supporterCount", 0)

                mainHandler.post {
                    monthText.text = "$month · Live Goal"
                    goalText.text = String.format(
                        Locale.US, "$%.2f of $%.0f (%d%%)", total, goal, pct
                    )
                    progressBar.progress = pct.coerceIn(0, 100)
                    supportersText.text = "$supporters supporter${if (supporters == 1) "" else "s"} this month"
                }
            } catch (_: Exception) {
                mainHandler.post {
                    monthText.text = "Unable to reach live stats"
                    goalText.text = "Visit cncverse.pages.dev"
                }
            }
        }
    }

    private fun openUrl(url: String) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            onToast("No browser found. Open: $url")
        }
    }

    fun release() {
        executor.shutdownNow()
    }

    companion object {
        private const val STATS_API_URL = "https://cncverse.pages.dev/api/stats"
        private const val DONATE_PAGE_URL = "https://cncverse.pages.dev/"
        private const val BMC_URL = "https://www.buymeacoffee.com/nivincnc"
        private const val UPI_URL = "https://pages.razorpay.com/pl_TZUW4pqPkOerGa/view"

        private val CRYPTO_OPTIONS = listOf(
            CryptoOption(
                id = "bep20",
                shortLabel = "BEP20",
                title = "USDT / BNB · BEP20",
                network = "BNB Smart Chain (BEP20)",
                address = "0x4FDB20965B47fB240EFed5B0CA38476882eAE5be"
            ),
            CryptoOption(
                id = "trc20",
                shortLabel = "TRC20",
                title = "USDT · TRC20",
                network = "Tron (TRC20)",
                address = "TXumrtUC57WPhyTE5QKFWvZXXYsbeHukLY"
            ),
            CryptoOption(
                id = "erc20",
                shortLabel = "ERC20",
                title = "USDT / ETH · ERC20",
                network = "Ethereum (ERC20)",
                address = "0x4FDB20965B47fB240EFed5B0CA38476882eAE5be"
            ),
            CryptoOption(
                id = "sol",
                shortLabel = "SOL",
                title = "USDT / SOL · Solana",
                network = "Solana",
                address = "E4G6JgXXkc3zypDneps9AvA1CAE7qojvhrnF46eLqvBr"
            ),
            CryptoOption(
                id = "btc",
                shortLabel = "BTC",
                title = "Bitcoin (BTC)",
                network = "Bitcoin",
                address = "bc1qnzsu2v4qpj0hq02lgz4wfxpvc5pjxw0pza9q59"
            )
        )
    }
}
