package com.coretask.monitor.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Einheitliches AMOLED-Dark-Designsystem für CoreTask (reines Android SDK, null Framework-Overhead).
 */
object CoreTheme {
    val BG = Color.parseColor("#0A0C10")
    val SURFACE = Color.parseColor("#12161E")
    val SURFACE_ELEVATED = Color.parseColor("#1A202C")
    val BORDER = Color.parseColor("#222B3B")

    val ACCENT = Color.parseColor("#00E5A0")      // Mint-Grün (OK / Aktiv)
    val CYAN = Color.parseColor("#38BDF8")        // Cyan (RAM / Info)
    val PURPLE = Color.parseColor("#A78BFA")      // Violett (ZRAM / Services)
    val WARN = Color.parseColor("#F59E0B")        // Bernstein (Warnung)
    val DANGER = Color.parseColor("#F43F5E")      // Korallenrot (Kritisch / Force-Stop)

    val TEXT_PRIMARY = Color.parseColor("#F1F5F9")
    val TEXT_SECONDARY = Color.parseColor("#94A3B8")
    val TEXT_MUTED = Color.parseColor("#64748B")

    fun dp(ctx: Context, value: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), ctx.resources.displayMetrics).toInt()

    fun dpF(ctx: Context, value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, ctx.resources.displayMetrics)

    fun roundedBg(
        ctx: Context,
        fillColor: Int,
        radiusDp: Int = 14,
        strokeColor: Int? = null,
        strokeWidthDp: Int = 1
    ): GradientDrawable = GradientDrawable().apply {
        setColor(fillColor)
        cornerRadius = dpF(ctx, radiusDp.toFloat())
        if (strokeColor != null) {
            setStroke(dp(ctx, strokeWidthDp).coerceAtLeast(1), strokeColor)
        }
    }

    fun card(ctx: Context, paddingDp: Int = 14): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = roundedBg(ctx, SURFACE, radiusDp = 14, strokeColor = BORDER, strokeWidthDp = 1)
        val p = dp(ctx, paddingDp)
        setPadding(p, p, p, p)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            bottomMargin = dp(ctx, 12)
        }
    }

    fun sectionTitle(ctx: Context, text: String): TextView = TextView(ctx).apply {
        this.text = text.uppercase()
        setTextColor(TEXT_MUTED)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        letterSpacing = 0.08f
    }

    fun label(
        ctx: Context,
        text: String = "",
        sizeSp: Float = 13f,
        color: Int = TEXT_PRIMARY,
        bold: Boolean = false,
        mono: Boolean = false
    ): TextView = TextView(ctx).apply {
        this.text = text
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        typeface = Typeface.create(
            if (mono) Typeface.MONOSPACE else Typeface.DEFAULT,
            if (bold) Typeface.BOLD else Typeface.NORMAL
        )
    }

    fun pillBadge(ctx: Context, text: String, accentColor: Int): TextView = TextView(ctx).apply {
        this.text = text
        setTextColor(accentColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        background = roundedBg(ctx, Color.argb(38, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)), radiusDp = 20, strokeColor = accentColor)
        setPadding(dp(ctx, 10), dp(ctx, 4), dp(ctx, 10), dp(ctx, 4))
    }

    fun actionButton(
        ctx: Context,
        text: String,
        bgColor: Int = SURFACE_ELEVATED,
        textColor: Int = TEXT_PRIMARY,
        strokeColor: Int? = BORDER,
        onClick: () -> Unit
    ): Button = Button(ctx).apply {
        this.text = text
        isAllCaps = false
        setTextColor(textColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        background = roundedBg(ctx, bgColor, radiusDp = 10, strokeColor = strokeColor)
        setPadding(dp(ctx, 14), dp(ctx, 10), dp(ctx, 14), dp(ctx, 10))
        minHeight = dp(ctx, 40)
        minimumHeight = dp(ctx, 40)
        setOnClickListener { onClick() }
    }

    fun darkInput(ctx: Context, hint: String, inputType: Int): EditText = EditText(ctx).apply {
        this.hint = hint
        this.inputType = inputType
        setTextColor(TEXT_PRIMARY)
        setHintTextColor(TEXT_MUTED)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        typeface = Typeface.MONOSPACE
        background = roundedBg(ctx, BG, radiusDp = 10, strokeColor = BORDER)
        setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10))
        isSingleLine = true
    }

    fun row(ctx: Context, gravity: Int = Gravity.CENTER_VERTICAL): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        this.gravity = gravity
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    fun spacer(ctx: Context, heightDp: Int): View = View(ctx).apply {
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, heightDp))
    }

    fun loadColor(percent: Float): Int = when {
        percent >= 85f -> DANGER
        percent >= 60f -> WARN
        else -> ACCENT
    }

    fun tempColor(tempC: Float, limitC: Float?): Int {
        val ratio = if (limitC != null && limitC > 0f) tempC / limitC else tempC / 75f
        return when {
            ratio >= 0.85f || tempC >= 60f -> DANGER
            ratio >= 0.65f || tempC >= 43f -> WARN
            else -> ACCENT
        }
    }
}
