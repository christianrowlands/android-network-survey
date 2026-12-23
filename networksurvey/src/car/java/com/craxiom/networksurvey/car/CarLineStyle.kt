package com.craxiom.networksurvey.car

import com.craxiom.networksurvey.ui.cellular.towermap.SurveyedPointPalette
import com.craxiom.networksurvey.util.SignalBuckets

/**
 * The look of the survey line, shared by the line on the map and the button that explains it. The
 * colors are the phone's. A stronger signal is also a thicker line, for drivers who cannot tell the
 * colors apart. A bucket is a [SignalBuckets] value, or [SURVEYED].
 */
object CarLineStyle {
    /** The bucket of a road surveyed without anything to color it by. */
    const val SURVEYED = -1

    /** Readable on the light and the dark map without an outline. Drawn dashed. */
    val NO_READING_COLOR: Int = 0xFF7A8391.toInt()

    /** Not a signal color, and lighter than any road on the dark map. Drawn solid. */
    val SURVEYED_COLOR: Int = 0xFFAEBBD0.toInt()

    /** The outline on each side of a solid line. */
    const val OUTLINE_DP = 1.4f

    /** The dashes and gaps of "No reading", as multiples of its width. */
    const val DASH = 1.8f
    const val DASH_GAP = 1.2f

    private const val DAY_OUTLINE = 0xFF1F2937.toInt()
    private const val NIGHT_OUTLINE = 0xFF05080D.toInt()

    /** The line's width at street level, indexed by bucket. */
    private val WIDTHS_DP = floatArrayOf(4f, 4f, 5f, 6f, 7.2f, 8.5f)
    private const val SURVEYED_WIDTH_DP = 6f

    fun color(bucket: Int): Int = when (bucket) {
        SURVEYED -> SURVEYED_COLOR
        SignalBuckets.UNKNOWN -> NO_READING_COLOR
        else -> SurveyedPointPalette.bucket(bucket)
    }

    fun widthDp(bucket: Int): Float = WIDTHS_DP.getOrElse(bucket) { SURVEYED_WIDTH_DP }

    fun outline(theme: CarMapTheme): Int = when (theme) {
        CarMapTheme.LIGHT -> DAY_OUTLINE
        CarMapTheme.DARK -> NIGHT_OUTLINE
    }
}
