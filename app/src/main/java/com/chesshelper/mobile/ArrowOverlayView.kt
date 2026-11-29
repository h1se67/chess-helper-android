package com.chesshelper.mobile

import android.content.Context
import android.graphics.*
import android.view.View
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

class ArrowOverlayView(context: Context) : View(context) {

    private var fromCol: Int? = null
    private var fromRow: Int? = null
    private var toCol: Int? = null
    private var toRow: Int? = null

    // Подстрой под высоту блока над доской на твоём экране (например, 0.25f..0.33f от высоты экрана)
    var boardTopRatio: Float = 0.28f
    var boardTopOffsetPx: Float = 0f

    private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(215, 255, 170, 0)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val headPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(235, 255, 140, 0)
        style = Paint.Style.FILL
    }

    fun setMoveCells(fCol: Int, fRow: Int, tCol: Int, tRow: Int) {
        if (fCol !in 0..7 || fRow !in 0..7 || tCol !in 0..7 || tRow !in 0..7) {
            clearMove()
            return
        }
        fromCol = fCol
        fromRow = fRow
        toCol = tCol
        toRow = tRow
        invalidate()
    }

    fun clearMove() {
        fromCol = null
        fromRow = null
        toCol = null
        toRow = null
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val fc = fromCol ?: return
        val fr = fromRow ?: return
        val tc = toCol ?: return
        val tr = toRow ?: return

        val boardLeft = 0f
        val boardSize = width.toFloat()
        val cellSize = boardSize / 8f
        val boardTop = (height * boardTopRatio) + boardTopOffsetPx

        val startX = boardLeft + (fc + 0.5f) * cellSize
        val startY = boardTop + (fr + 0.5f) * cellSize
        val endX = boardLeft + (tc + 0.5f) * cellSize
        val endY = boardTop + (tr + 0.5f) * cellSize

        arrowPaint.strokeWidth = cellSize * 0.14f
        canvas.drawLine(startX, startY, endX, endY, arrowPaint)

        val angle = atan2((endY - startY).toDouble(), (endX - startX).toDouble())
        val headLen = cellSize * 0.36f
        val spread = Math.toRadians(28.0)

        val x1 = (endX - headLen * cos(angle - spread)).toFloat()
        val y1 = (endY - headLen * sin(angle - spread)).toFloat()
        val x2 = (endX - headLen * cos(angle + spread)).toFloat()
        val y2 = (endY - headLen * sin(angle + spread)).toFloat()

        val headPath = Path().apply {
            moveTo(endX, endY)
            lineTo(x1, y1)
            lineTo(x2, y2)
            close()
        }
        canvas.drawPath(headPath, headPaint)
    }
}
