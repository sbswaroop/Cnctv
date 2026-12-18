package app.cnctv.ui.dialog

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.GridLayout
import android.widget.TextView
import app.cnctv.R
import app.cnctv.data.model.Channel
import app.cnctv.ui.AccentStyler

class NumberPadOverlay(
    private val context: Context,
    private val rootView: View,
    private val lookupPreview: (Int) -> Channel?,
    private val onSubmitNumber: (Int) -> Unit,
    private val onClose: () -> Unit
) {

    private val display: TextView = rootView.findViewById(R.id.numPadDisplay)
    private val preview: TextView = rootView.findViewById(R.id.numPadPreview)
    private val grid: GridLayout = rootView.findViewById(R.id.numPadGrid)

    private val keys = ArrayList<TextView>()
    private val buffer = StringBuilder()
    private var accentColor = Color.parseColor("#0A84FF")

    init {
        buildButtons()
    }

    private fun buildButtons() {
        val labels = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "DEL", "0", "GO")
        val density = context.resources.displayMetrics.density
        val margin = (4 * density).toInt()
        grid.removeAllViews()
        keys.clear()
        labels.forEachIndexed { idx, label ->
            val tv = TextView(context).apply {
                text = label
                textSize = 18f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                isFocusable = true
                isClickable = true
                layoutParams = GridLayout.LayoutParams().apply {
                    width = 0
                    height = (48 * density).toInt()
                    columnSpec = GridLayout.spec(idx % 3, 1f)
                    rowSpec = GridLayout.spec(idx / 3)
                    setMargins(margin, margin, margin, margin)
                }
                setOnClickListener { onPadPress(label) }
            }
            keys.add(tv)
            grid.addView(tv)
        }
        applyAccent(accentColor)
    }

    fun applyAccent(color: Int) {
        accentColor = color
        val density = context.resources.displayMetrics.density
        val r = 10f * density
        val normalBg = Color.parseColor("#24FFFFFF")
        keys.forEach { tv ->
            tv.background = AccentStyler.pillBackground(color, r, normalBg)
            tv.setTextColor(AccentStyler.pillTextColor(color))
        }
    }

    fun isVisible(): Boolean = rootView.visibility == View.VISIBLE

    fun show() {
        buffer.setLength(0)
        updateDisplay()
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
        onClose()
        return true
    }

    private fun onPadPress(label: String) {
        when (label) {
            "DEL" -> {
                if (buffer.isNotEmpty()) buffer.deleteCharAt(buffer.length - 1)
                updateDisplay()
            }
            "GO" -> {
                val num = buffer.toString().toIntOrNull()
                if (num != null) {
                    hide()
                    onSubmitNumber(num)
                }
            }
            else -> {
                if (buffer.length < 4) {
                    buffer.append(label)
                    updateDisplay()
                }
            }
        }
    }

    private fun updateDisplay() {
        if (buffer.isEmpty()) {
            display.text = "Enter #"
            preview.text = ""
            return
        }
        display.text = buffer.toString()
        val num = buffer.toString().toIntOrNull()
        val match = num?.let(lookupPreview)
        preview.text = match?.let { "${it.number}. ${it.name}" } ?: "No channel #$num"
    }
}
