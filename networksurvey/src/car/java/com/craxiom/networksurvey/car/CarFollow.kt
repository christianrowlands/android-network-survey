package com.craxiom.networksurvey.car

/**
 * Decides when the map moves with the car. A drag or a pinch stops it, and only the position button
 * starts it again, never time. A screen that shows towers "frames" them together with the car, and
 * closing it follows again at the zoom from before.
 */
class CarFollow {
    private enum class Frame {
        NONE,

        /** The map fits the framed towers and the car, and is fitted again when needed. */
        FITTED,

        /** The driver moved the map while it was framed, so it is left alone. */
        TOUCHED,
    }

    private var frame = Frame.NONE
    private var following = true

    /** The zoom outside a frame: the driver's own, kept while a frame uses another one. */
    var zoom = STREET_ZOOM
        private set

    /** True while the map moves with the car. */
    val follows: Boolean get() = following && !framed
    val framed: Boolean get() = frame != Frame.NONE

    /** True while the map should fit the frame, so not after the driver moved it. */
    val fitsFrame: Boolean get() = frame == Frame.FITTED

    fun onDrag() {
        if (framed) frame = Frame.TOUCHED else following = false
    }

    fun onPinch(levels: Double) {
        onDrag()
        onZoomButton(levels)
    }

    /** The + and - buttons, which never stop the map from following. */
    fun onZoomButton(levels: Double) {
        if (framed) frame = Frame.TOUCHED else zoom = (zoom + levels).coerceIn(MIN_ZOOM, MAX_ZOOM)
    }

    /** The position button: fits an open frame again, or follows the car at street level. */
    fun recenter() {
        if (framed) {
            frame = Frame.FITTED
            return
        }
        following = true
        zoom = STREET_ZOOM
    }

    fun openFrame() {
        frame = Frame.FITTED
    }

    /** @return true when a frame was open, so the map has to go back to the car. */
    fun closeFrame(): Boolean {
        if (!framed) return false
        frame = Frame.NONE
        following = true
        return true
    }

    /** True when the car, at [x] and [y] on the screen, is within [edge] pixels of leaving the [visible] part of a frame. */
    fun needsRefit(x: Float, y: Float, visible: CarArea, edge: Float): Boolean =
        fitsFrame && !visible.inset(edge).contains(x, y)

    companion object {
        const val STREET_ZOOM = 14.8
        const val MIN_ZOOM = 1.0
        const val MAX_ZOOM = 20.0
    }
}

/** A part of the car screen, in pixels. */
data class CarArea(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top

    fun inset(by: Float) = CarArea(left + by, top + by, right - by, bottom - by)

    fun contains(x: Float, y: Float): Boolean = x in left..right && y in top..bottom
}
