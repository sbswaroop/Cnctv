package app.cnctv.ui

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable

data class AccentPreset(val name: String, val hex: String)

object AccentStyler {
    val PRESETS = listOf(
        AccentPreset("Ocean Blue", "#0A84FF"),
        AccentPreset("Crimson Red", "#E53935"),
        AccentPreset("Emerald", "#10B981"),
        AccentPreset("Amber Gold", "#F59E0B"),
        AccentPreset("Violet", "#8B5CF6"),
        AccentPreset("Coral Pink", "#FF375F"),
        AccentPreset("Teal", "#14B8A6"),
        AccentPreset("Indigo", "#6366F1"),
        AccentPreset("Sunset Orange", "#FF6B35"),
        AccentPreset("Pure White", "#F1F5F9")
    )

    fun parseColor(hex: String): Int = try {
        Color.parseColor(hex)
    } catch (_: Exception) {
        Color.parseColor("#0A84FF")
    }

    fun isLightColor(color: Int): Boolean {
        val luminance = (0.299 * Color.red(color) + 0.587 * Color.green(color) + 0.114 * Color.blue(color)) / 255.0
        return luminance > 0.62
    }

    fun focusedTextColor(accentColor: Int): Int =
        if (isLightColor(accentColor)) Color.parseColor("#0B0E13") else Color.WHITE

    fun pillBackground(accentColor: Int, radiusPx: Float, normalColor: Int = Color.TRANSPARENT): StateListDrawable {
        val focused = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(accentColor)
        }
        val selected = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(Color.argb(56, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)))
        }
        val normal = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(normalColor)
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), focused)
            addState(intArrayOf(android.R.attr.state_selected), selected)
            addState(intArrayOf(), normal)
        }
    }

    fun squareButtonBackground(
        accentColor: Int,
        radiusPx: Float,
        strokePx: Int = 2,
        normalColor: Int = Color.parseColor("#24FFFFFF"),
        normalStrokeColor: Int = Color.parseColor("#38FFFFFF")
    ): StateListDrawable {
        val focused = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(accentColor)
            setStroke(strokePx, Color.parseColor("#99FFFFFF"))
        }
        val selected = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(Color.argb(64, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)))
            setStroke(strokePx, accentColor)
        }
        val normal = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(normalColor)
            setStroke(strokePx, normalStrokeColor)
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), focused)
            addState(intArrayOf(android.R.attr.state_selected), selected)
            addState(intArrayOf(), normal)
        }
    }

    fun pillTextColor(accentColor: Int, normalColor: Int = Color.WHITE): ColorStateList {
        val focusedColor = focusedTextColor(accentColor)
        val states = arrayOf(
            intArrayOf(android.R.attr.state_focused),
            intArrayOf(android.R.attr.state_pressed),
            intArrayOf()
        )
        val colors = intArrayOf(
            focusedColor,
            focusedColor,
            normalColor
        )
        return ColorStateList(states, colors)
    }
}
