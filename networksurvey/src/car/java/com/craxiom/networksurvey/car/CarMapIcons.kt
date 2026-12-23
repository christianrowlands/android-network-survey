package com.craxiom.networksurvey.car

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.createBitmap
import com.craxiom.networksurvey.R
import com.craxiom.networksurvey.util.PlmnColorMapper
import com.craxiom.networksurvey.util.SignalBuckets

/** Draws the round tower markers, the car's marker and its beam, for the map and for the list rows. */
object CarMapIcons {
    private const val SHADOW = 0x59000000
    private val BLUE = Color.rgb(0x1A, 0x73, 0xE8)
    private val BLUE_LIGHT = Color.rgb(0x5C, 0xB2, 0xFF)
    private val BLUE_DARK = Color.rgb(0x0B, 0x57, 0xD0)

    /** A white tower on the operator's color, the same color the phone's map uses. */
    fun tower(context: Context, tower: CarTower, sizePx: Int, ring: Boolean = true): Bitmap =
        badge(context, PlmnColorMapper.getColorArgb(tower.mcc, tower.mnc), R.drawable.ic_cell_tower_map_sdf, sizePx, ring)

    /** A white [icon] on a [color] circle lit from above, with a white ring on the map and none in a list. */
    fun badge(context: Context, color: Int, icon: Int, sizePx: Int, ring: Boolean = true): Bitmap {
        val bitmap = createBitmap(sizePx, sizePx)
        val canvas = Canvas(bitmap)
        val center = sizePx / 2f
        val shadow = sizePx * 0.06f
        val outer = center - shadow
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = if (ring) Color.WHITE else color
        paint.setShadowLayer(shadow, 0f, shadow / 2, SHADOW)
        canvas.drawCircle(center, center, outer, paint)
        paint.clearShadowLayer()
        paint.shader = LinearGradient(
            0f, center - outer, 0f, center + outer,
            ColorUtils.blendARGB(color, Color.WHITE, 0.22f), ColorUtils.blendARGB(color, Color.BLACK, 0.18f), Shader.TileMode.CLAMP
        )
        canvas.drawCircle(center, center, if (ring) outer * 0.9f else outer, paint)
        AppCompatResources.getDrawable(context, icon)?.mutate()?.run {
            setTint(Color.WHITE)
            val half = (outer * 0.56f).toInt()
            setBounds(center.toInt() - half, center.toInt() - half, center.toInt() + half, center.toInt() + half)
            draw(canvas)
        }
        return bitmap
    }

    /** The row [number] of a [tower] in the open list: black on a white disc, with a ring in the operator's color. */
    fun numbered(tower: CarTower, number: Int, sizePx: Int): Bitmap {
        val bitmap = createBitmap(sizePx, sizePx)
        val canvas = Canvas(bitmap)
        val center = sizePx / 2f
        val shadow = sizePx * 0.05f
        val outer = center - shadow
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = PlmnColorMapper.getColorArgb(tower.mcc, tower.mnc)
        paint.setShadowLayer(shadow, 0f, shadow / 2, SHADOW)
        canvas.drawCircle(center, center, outer, paint)
        paint.clearShadowLayer()
        paint.color = Color.WHITE
        canvas.drawCircle(center, center, outer * 0.82f, paint)
        paint.color = Color.BLACK
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = sizePx * DIGITS_DP / NUMBERED_DP
        canvas.drawText(number.toString(), center, center - (paint.ascent() + paint.descent()) / 2, paint)
        return bitmap
    }

    /** Rising signal bars in the colors of the survey line, from weak to strong. */
    fun signalColors(sizePx: Int): Bitmap {
        val bitmap = createBitmap(sizePx, sizePx)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val buckets = SignalBuckets.VERY_WEAK..SignalBuckets.STRONG
        val step = sizePx / buckets.count().toFloat()
        val round = step * 0.25f
        buckets.forEachIndexed { index, bucket ->
            paint.color = CarLineStyle.color(bucket)
            val height = sizePx * (0.3f + 0.6f * index / (buckets.count() - 1))
            canvas.drawRoundRect(step * (index + 0.1f), sizePx * 0.95f - height, step * (index + 0.9f), sizePx * 0.95f, round, round, paint)
        }
        return bitmap
    }

    /** The car's position: a folded arrow pointing up when [moving], which the map turns, or a glowing dot. */
    fun position(sizePx: Int, moving: Boolean): Bitmap {
        val bitmap = createBitmap(sizePx, sizePx)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        if (moving) drawArrow(canvas, paint, sizePx.toFloat()) else drawDot(canvas, paint, sizePx.toFloat())
        return bitmap
    }

    /** The light the car throws ahead of it: a cone from the middle of the image up, fading out. */
    fun beam(sizePx: Int): Bitmap {
        val bitmap = createBitmap(sizePx, sizePx)
        val center = sizePx / 2f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = RadialGradient(
            center, center, center,
            intArrayOf(ColorUtils.setAlphaComponent(BLUE_LIGHT, 170), ColorUtils.setAlphaComponent(BLUE_LIGHT, 70), Color.TRANSPARENT),
            floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP
        )
        Canvas(bitmap).drawArc(0f, 0f, sizePx.toFloat(), sizePx.toFloat(), -90f - BEAM_DEGREES / 2, BEAM_DEGREES, true, paint)
        return bitmap
    }

    private fun drawArrow(canvas: Canvas, paint: Paint, size: Float) {
        val center = size / 2
        val tip = size * 0.12f
        val wing = size * 0.84f
        val notch = size * 0.68f
        val outline = Path().apply {
            moveTo(center, tip); lineTo(size * 0.82f, wing); lineTo(center, notch); lineTo(size * 0.18f, wing); close()
        }
        paint.color = Color.WHITE
        paint.style = Paint.Style.FILL_AND_STROKE
        paint.strokeWidth = size * 0.09f
        paint.strokeJoin = Paint.Join.ROUND
        paint.setShadowLayer(size * 0.06f, 0f, size * 0.02f, SHADOW)
        canvas.drawPath(outline, paint)
        paint.clearShadowLayer()
        paint.style = Paint.Style.FILL
        // Two sides in two blues read as a raised fold
        paint.color = BLUE_LIGHT
        canvas.drawPath(Path().apply { moveTo(center, tip); lineTo(center, notch); lineTo(size * 0.18f, wing); close() }, paint)
        paint.color = BLUE_DARK
        canvas.drawPath(Path().apply { moveTo(center, tip); lineTo(size * 0.82f, wing); lineTo(center, notch); close() }, paint)
    }

    private fun drawDot(canvas: Canvas, paint: Paint, size: Float) {
        val center = size / 2
        paint.shader = RadialGradient(
            center, center, center, ColorUtils.setAlphaComponent(BLUE, 150), Color.TRANSPARENT, Shader.TileMode.CLAMP
        )
        canvas.drawCircle(center, center, center, paint)
        paint.shader = null
        paint.color = Color.WHITE
        canvas.drawCircle(center, center, size * 0.28f, paint)
        paint.color = BLUE
        canvas.drawCircle(center, center, size * 0.21f, paint)
    }

    private const val BEAM_DEGREES = 56f

    /** The size of a numbered marker, and of its digits: Google's smallest text for a marker. */
    const val NUMBERED_DP = 44
    private const val DIGITS_DP = 24f
}
