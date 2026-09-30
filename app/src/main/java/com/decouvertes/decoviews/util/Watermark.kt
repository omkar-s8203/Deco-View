package com.decouvertes.decoviews.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import com.decouvertes.decoviews.R
import kotlin.math.roundToInt

/** Decouvertes brand watermark applied to captured photos and recorded videos. */
object Watermark {

    /** Watermark width as a fraction of the frame width. */
    private const val WIDTH_FRACTION = 0.24f

    /** Gap between the watermark and the frame edges, as a fraction of the frame width. */
    const val MARGIN_FRACTION = 0.02f

    /**
     * Builds the watermark badge (logo on a translucent dark plate so it reads on any
     * background), sized for a frame [frameWidth] pixels wide.
     */
    fun createBadge(context: Context, frameWidth: Int): Bitmap {
        val logo = BitmapFactory.decodeResource(context.resources, R.drawable.brand_wordmark)
        val logoWidth = (frameWidth * WIDTH_FRACTION).roundToInt().coerceAtLeast(120)
        val logoHeight = (logo.height * logoWidth / logo.width.toFloat()).roundToInt()
        val pad = (logoWidth * 0.06f).roundToInt()

        val badge = Bitmap.createBitmap(logoWidth + pad * 2, logoHeight + pad * 2, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(badge)
        val platePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(90, 0, 0, 0) }
        canvas.drawRoundRect(RectF(0f, 0f, badge.width.toFloat(), badge.height.toFloat()), pad.toFloat(), pad.toFloat(), platePaint)
        val logoPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { alpha = 235 }
        canvas.drawBitmap(logo, null, Rect(pad, pad, pad + logoWidth, pad + logoHeight), logoPaint)
        logo.recycle()
        return badge
    }

    /** Draws the watermark in the bottom-right corner of [bitmap], which must be mutable. */
    fun applyTo(context: Context, bitmap: Bitmap) {
        val badge = createBadge(context, bitmap.width)
        val margin = bitmap.width * MARGIN_FRACTION
        Canvas(bitmap).drawBitmap(
            badge,
            bitmap.width - badge.width - margin,
            bitmap.height - badge.height - margin,
            Paint(Paint.FILTER_BITMAP_FLAG)
        )
        badge.recycle()
    }
}
