package com.chesshelper.mobile

import android.content.Context
import android.graphics.*
import android.view.View
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

class ArrowOverlayView(context: Context) : View(context) {

    private var boardRect: RectF? = null
    private var bestMove: String? = null
    private var isFlipped: Boolean = false
    private var evalText: String = ""
    private var whiteRatio: Float = 0.5f

    // Дополнительная ручная подстройка вверх/вниз в пикселях (если понадобится докрутить)
    var verticalOffsetPx: Float = 0f

    private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(225, 255, 170, 0)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val headPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(245, 255, 130, 0)
        style = Paint.Style.FILL
    }

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 36f
        setShadowLayer(4f, 0f, 2f, Color.BLACK)
    }

    fun updateState(
        rect: RectF,
        move: String?,
        flipped: Boolean,
        evaluation: String = "",
        ratio: Float = 0.5f
    ) {
        boardRect = RectF(rect)
        bestMove = move?.trim()?.lowercase()
        isFlipped = flipped
        evalText = evaluation
        whiteRatio = ratio.coerceIn(0f, 1f)
        invalidate()
    }

    fun clearArrow() {
        bestMove = null
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val rect = boardRect ?: return
        val move = bestMove ?: return
        if (move.length < 4) return

        val screenW = width.toFloat()
        val fullWidthBoard = rect.width() >= screenW * 0.85f
        val drawLeft = if (fullWidthBoard && screenW > 0f) 0f else rect.left
        val drawSize = if (fullWidthBoard && screenW > 0f) screenW else rect.width()
        val sqSize = drawSize / 8f

        // Поднимаем стрелку вверх на 1 клетку (-sqSize) + ручная поправка verticalOffsetPx
        val drawTop = rect.top - sqSize + verticalOffsetPx
        val adjustedBoard = RectF(drawLeft, drawTop, drawLeft + drawSize, drawTop + drawSize)

        val fromPt = squareCenter(move.substring(0, 2), adjustedBoard, sqSize, isFlipped)
        val toPt = squareCenter(move.substring(2, 4), adjustedBoard, sqSize, isFlipped)

        arrowPaint.strokeWidth = sqSize * 0.14f
        canvas.drawLine(fromPt.x, fromPt.y, toPt.x, toPt.y, arrowPaint)

        val angle = atan2((toPt.y - fromPt.y).toDouble(), (toPt.x - fromPt.x).toDouble())
        val headLen = sqSize * 0.36f
        val spread = Math.toRadians(28.0)

        val x1 = (toPt.x - headLen * cos(angle - spread)).toFloat()
        val y1 = (toPt.y - headLen * sin(angle - spread)).toFloat()
        val x2 = (toPt.x - headLen * cos(angle + spread)).toFloat()
        val y2 = (toPt.y - headLen * sin(angle + spread)).toFloat()

        val headPath = Path().apply {
            moveTo(toPt.x, toPt.y)
            lineTo(x1, y1)
            lineTo(x2, y2)
            close()
        }
        canvas.drawPath(headPath, headPaint)

        if (evalText.isNotBlank()) {
            val badgeY = (adjustedBoard.top - 14f).coerceAtLeast(48f)
            canvas.drawText(evalText, adjustedBoard.left + 16f, badgeY, textPaint)
        }
    }

    companion object {
        fun squareCenter(uciSquare: String, boardRect: RectF, sqSize: Float, isFlipped: Boolean): PointF {
            val fileChar = uciSquare.getOrNull(0) ?: 'e'
            val rankChar = uciSquare.getOrNull(1) ?: '2'

            val fileIdx = (fileChar - 'a').coerceIn(0, 7)
            val rankIdx = (rankChar - '1').coerceIn(0, 7)

            val col = if (!isFlipped) fileIdx else (7 - fileIdx)
            val row = if (!isFlipped) (7 - rankIdx) else rankIdx

            val x = boardRect.left + (col + 0.5f) * sqSize
            val y = boardRect.top + (row + 0.5f) * sqSize
            return PointF(x, y)
        }
    }
}
