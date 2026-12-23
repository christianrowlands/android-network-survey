package com.craxiom.networksurvey.car

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.craxiom.networksurvey.R
import kotlin.math.roundToInt

/**
 * What the app writes over the map: a card that says why the map is empty, and the map data credit. Stays inside the area no panel or button ever covers.
 *
 * @param scale the car display's pixels per dp
 */
@SuppressLint("ViewConstructor") // Only made in code
class CarMapOverlay(context: Context, private val scale: Float) : FrameLayout(context) {
    private val title = text(CarCardStyle.TITLE_DP).apply { typeface = Typeface.DEFAULT_BOLD }
    private val detail = text(CarCardStyle.DETAIL_DP)
    private val card = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val padding = px(CarCardStyle.PADDING_DP)
        setPadding(padding, padding, padding, padding)
        addView(title)
        addView(detail)
        visibility = View.GONE
    }
    private val credit = text(CREDIT_DP).apply {
        text = context.getString(R.string.car_map_credit)
        val inset = px(CREDIT_INSET_DP)
        setPadding(inset, inset, inset, inset)
    }

    init {
        // The free area is in screen pixels, so left stays left in every language
        addView(card, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, TOP_LEFT))
        // The lower right corner belongs to the car's map buttons
        addView(credit, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, BOTTOM_LEFT))
        applyTheme(CarMapTheme.LIGHT)
    }

    /** Moves everything inside [area] of a map that is [mapHeight] pixels high. */
    fun place(area: CarArea, mapHeight: Int) {
        val edge = px(EDGE_DP)
        (card.layoutParams as LayoutParams).setMargins(area.left.toInt() + edge, area.top.toInt() + edge, 0, 0)
        (credit.layoutParams as LayoutParams).setMargins(area.left.toInt(), 0, 0, (mapHeight - area.bottom.toInt()).coerceAtLeast(0))
        val textWidth = (area.width.toInt() - 2 * (edge + card.paddingLeft)).coerceIn(0, px(CARD_MAX_DP))
        title.maxWidth = textWidth
        detail.maxWidth = textWidth
        credit.maxWidth = area.width.toInt()
        requestLayout()
    }

    fun applyTheme(theme: CarMapTheme) {
        card.background = CarCardStyle.background(theme, scale)
        title.setTextColor(CarCardStyle.ink(theme))
        detail.setTextColor(CarCardStyle.quietInk(theme))
        credit.setTextColor(CarCardStyle.quietInk(theme))
    }

    /** Shows [notice], or takes the card away. */
    fun showNotice(notice: CarMapNotice?) {
        card.visibility = if (notice == null) View.GONE else View.VISIBLE
        if (notice == null) return
        title.setText(notice.title)
        detail.visibility = if (notice.detail == null) View.GONE else View.VISIBLE
        notice.detail?.let(detail::setText)
    }

    /** True when the card hides the map at [x] and [y], so a tap there means no tower. */
    fun covers(x: Float, y: Float): Boolean = 
        card.visibility == View.VISIBLE && CarArea(card.x, card.y, card.x + card.width, card.y + card.height).contains(x, y)

    private fun text(sizeDp: Float) = TextView(context).apply { setTextSize(TypedValue.COMPLEX_UNIT_PX, sizeDp * scale) }

    private fun px(dp: Float): Int = (dp * scale).roundToInt()

    private companion object {
        @SuppressLint("RtlHardcoded")
        const val TOP_LEFT = Gravity.TOP or Gravity.LEFT

        @SuppressLint("RtlHardcoded")
        const val BOTTOM_LEFT = Gravity.BOTTOM or Gravity.LEFT
        const val EDGE_DP = 8f
        const val CARD_MAX_DP = 300f
        const val CREDIT_DP = 9f
        const val CREDIT_INSET_DP = 5f
    }
}
