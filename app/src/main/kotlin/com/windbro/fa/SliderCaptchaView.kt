package com.windbro.fa

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.Base64
import android.view.MotionEvent
import android.view.View
import kotlin.math.roundToInt

/**
 * Slider captcha: the user drags the loose piece into the matching gap.
 * Windscribe measures positions in a 221-unit-wide coordinate space, so the
 * view renders in that space and scales to the real width.
 */
class SliderCaptchaView(context: Context, private val challenge: CaptchaChallenge) : View(context) {

    private val background: Bitmap = decode(challenge.backgroundB64)
    private val piece: Bitmap = decode(challenge.pieceB64)
    private val unitScale = SPACE_WIDTH / background.width
    private val imageHeight = background.height * unitScale
    private val pieceWidth = piece.width * unitScale
    private val pieceHeight = piece.height * unitScale

    private var pieceX = 0f
    private var grabOffset = 0f

    val trailX = mutableListOf<Int>()
    val trailY = mutableListOf<Int>()
    val solution: Int get() = (pieceX / unitScale).roundToInt()

    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(45, 212, 191) }
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(30, 41, 59) }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val width = MeasureSpec.getSize(widthSpec)
        val height = ((imageHeight + TRACK_HEIGHT) * width / SPACE_WIDTH).toInt()
        setMeasuredDimension(width, height)
    }

    override fun onDraw(canvas: Canvas) {
        val factor = width / SPACE_WIDTH
        canvas.scale(factor, factor)
        canvas.drawBitmap(background, null, RectF(0f, 0f, SPACE_WIDTH, imageHeight), bitmapPaint)
        val pieceTop = challenge.top * unitScale
        canvas.drawBitmap(
            piece,
            null,
            RectF(pieceX, pieceTop, pieceX + pieceWidth, pieceTop + pieceHeight),
            bitmapPaint,
        )
        val trackY = imageHeight + TRACK_HEIGHT / 2f
        canvas.drawRoundRect(RectF(8f, trackY - 3f, SPACE_WIDTH - 8f, trackY + 3f), 3f, 3f, trackPaint)
        canvas.drawCircle(pieceX + HANDLE_RADIUS, trackY, HANDLE_RADIUS, handlePaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = event.x * SPACE_WIDTH / width
        val y = event.y * SPACE_WIDTH / width
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                grabOffset = x - pieceX
                trailX.clear()
                trailY.clear()
            }
            MotionEvent.ACTION_MOVE -> {
                pieceX = (x - grabOffset).coerceIn(0f, SPACE_WIDTH - pieceWidth)
                trailX.add(pieceX.roundToInt())
                trailY.add(y.roundToInt())
                if (trailX.size > MAX_TRAIL_POINTS) {
                    trailX.removeAt(0)
                    trailY.removeAt(0)
                }
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                parent?.requestDisallowInterceptTouchEvent(false)
        }
        return true
    }

    private fun decode(base64: String): Bitmap {
        val bytes = Base64.decode(base64, Base64.DEFAULT)
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }

    private companion object {
        const val SPACE_WIDTH = 221f
        const val TRACK_HEIGHT = 44f
        const val HANDLE_RADIUS = 15f
        const val MAX_TRAIL_POINTS = 60
    }
}
