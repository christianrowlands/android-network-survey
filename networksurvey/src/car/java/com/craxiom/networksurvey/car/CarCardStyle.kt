package com.craxiom.networksurvey.car

import android.graphics.drawable.GradientDrawable
import androidx.compose.ui.graphics.toArgb
import com.craxiom.networksurvey.ui.theme.NsPalette

/** The look the cards on the map share, by day and by night. Sizes are in dp. */
object CarCardStyle {
    const val TITLE_DP = 20f
    const val DETAIL_DP = 17f
    const val PADDING_DP = 12f
    private const val CORNER_DP = 12f

    fun ink(theme: CarMapTheme): Int = if (theme == CarMapTheme.DARK) NsPalette.Dark.Ink.toArgb() else NsPalette.Light.Ink.toArgb()

    fun quietInk(theme: CarMapTheme): Int = if (theme == CarMapTheme.DARK) NsPalette.Dark.Ink2.toArgb() else NsPalette.Light.Ink2.toArgb()

    fun background(theme: CarMapTheme, scale: Float) = GradientDrawable().apply {
        setColor(if (theme == CarMapTheme.DARK) NsPalette.Dark.Panel.toArgb() else NsPalette.Light.Panel.toArgb())
        setStroke(scale.toInt().coerceAtLeast(1), if (theme == CarMapTheme.DARK) NsPalette.Dark.Rule.toArgb() else NsPalette.Light.Rule.toArgb())
        cornerRadius = CORNER_DP * scale
    }
}
