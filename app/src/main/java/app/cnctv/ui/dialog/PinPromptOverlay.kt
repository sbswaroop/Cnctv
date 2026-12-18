package app.cnctv.ui.dialog

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.GridLayout
import android.widget.TextView
import app.cnctv.R
import app.cnctv.ui.AccentStyler

class PinPromptOverlay(
    private val context: Context,
    private val rootView: View
) {
    private val titleView: TextView = rootView.findViewById(R.id.pinTitle)
    private val subtitleView: TextView = rootView.findViewById(R.id.pinSubtitle)
    private val dotsDisplay: TextView = rootView.findViewById(R.id.pinDotsDisplay)
    private val grid: GridLayout = rootView.findViewById(R.id.pinPadGrid)

    private val keys = ArrayList<TextView>()
    private val buffer = StringBuilder()
    private var accentColor = Color.parseColor("#0A84FF")

    private var onPinEntered: ((String) -> Boolean)? = null
    private var onCancelCallback: (() -> Unit)? = null

    init { buildKeys() }

    private fun buildKeys() {
        val labels = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "DEL", "0", "CANCEL")
        val d = context.resources.displayMetrics.density
        val margin = (4 * d).toInt()
        grid.removeAllViews()
        keys.clear()
        labels.forEachIndexed { idx, label ->
            val tv = TextView(context).apply {
                text = label
                textSize = if (label.length > 3) 13f else 18f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                isFocusable = true
                isClickable = true
                layoutParams = GridLayout.LayoutParams().apply {
                    width = 0
                    height = (48 * d).toInt()
                    columnSpec = GridLayout.spec(idx % 3, 1f)
                    rowSpec = GridLayout.spec(idx / 3)
                    setMargins(margin, margin, margin, margin)
                }
                setOnClickListener { onKeyPress(label) }
            }
            keys.add(tv)
            grid.addView(tv)
        }
        applyAccent(accentColor)
    }

    fun applyAccent(color: Int) {
        accentColor = color
        val r = 10f * context.resources.displayMetrics.density
        val normalBg = Color.parseColor("#24FFFFFF")
        keys.forEach { tv ->
            tv.background = AccentStyler.pillBackground(color, r, normalBg)
            tv.setTextColor(AccentStyler.pillTextColor(color))
        }
    }

    fun isVisible(): Boolean = rootView.visibility == View.VISIBLE

    fun show(title: String, subtitle: String, onVerify: (String) -> Boolean, onCancel: () -> Unit = {}) {
        titleView.text = title
        subtitleView.text = subtitle
        onPinEntered = onVerify
        onCancelCallback = onCancel
        buffer.setLength(0)
        updateDots()
        rootView.visibility = View.VISIBLE
        keys.firstOrNull()?.post { keys.firstOrNull()?.requestFocus() }
    }

    fun hide() {
        rootView.visibility = View.GONE
        buffer.setLength(0)
    }

    fun handleBack(): Boolean {
        if (!isVisible()) return false
        hide()
        onCancelCallback?.invoke()
        return true
    }

    private fun onKeyPress(label: String) {
        when (label) {
            "DEL" -> {
                if (buffer.isNotEmpty()) buffer.deleteCharAt(buffer.length - 1)
                updateDots()
            }
            "CANCEL" -> {
                hide()
                onCancelCallback?.invoke()
            }
            else -> {
                if (buffer.length < 4) {
                    buffer.append(label)
                    updateDots()
                    if (buffer.length == 4) {
                        val pin = buffer.toString()
                        val accepted = onPinEntered?.invoke(pin) ?: false
                        if (accepted) hide()
                        else {
                            buffer.setLength(0)
                            subtitleView.text = "Incorrect PIN — try again"
                            updateDots()
                        }
                    }
                }
            }
        }
    }

    private fun updateDots() {
        val filled = buffer.length
        dotsDisplay.text = (0 until 4).joinToString(" ") { idx -> if (idx < filled) "●" else "○" }
    }
}
