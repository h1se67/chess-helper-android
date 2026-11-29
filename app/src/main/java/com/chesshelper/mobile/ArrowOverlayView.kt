package com.chesshelper.mobile

import android.content.Context
import android.graphics.*
import android.view.View
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class ArrowOverlayView(context: Context) : View(context) {

    private var boardRect: RectF? = null
    private var bestMoveUci: String = ""
    private var isFlipped: Boolean = false
    private var evalText: String = "0.0"
    private var whiteRatio: Float = 0.5f

    private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(235, 0, 220, 90)
        style = Paint.Style.FILL
    }

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(235, 0, 220, 90)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val evalBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.FILL
    }

    private val evalWhitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.GREEN
        textSize = 30f
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }

    fun updateState(rect: RectF?, uci: String, flipped: Boolean, eval: String, ratio: Float) {
        boardRect = rect
        bestMoveUci = uci
        isFlipped = flipped
        evalText = eval
        whiteRatio = ratio.coerceIn(0.03f, 0.97f)
        postInvalidate()
    }

    fun clearArrow() {
        bestMoveUci = ""
        postInvalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val rect = boardRect ?: return
        if (rect.width() < 100f) return

        // Шкала оценки слева/сверху от доски
        val barWidth = 22f
        val barLeft = (rect.left - barWidth - 6f).coerceAtLeast(4f)
        canvas.drawRect(barLeft, rect.top, barLeft + barWidth, rect.bottom, evalBgPaint)
        val whiteTop = rect.bottom - rect.height() * whiteRatio
        canvas.drawRect(barLeft, whiteTop, barLeft + barWidth, rect.bottom, evalWhitePaint)
        canvas.drawText(evalText, barLeft + barWidth / 2f, rect.top - 10f, textPaint)

        if (bestMoveUci.length < 4) return

        val sq = rect.width() / 8f
        val from = squareCenter(bestMoveUci.substring(0, 2), rect, sq, isFlipped)
        val to = squareCenter(bestMoveUci.substring(2, 4), rect, sq, isFlipped)

        val dx = to.x - from.x
        val dy = to.y - from.y
        val len = sqrt(dx * dx + dy * dy)
        if (len < 5f) return

        val ux = dx / len
        val uy = dy / len
        val headLen = sq * 0.42f
        val headWidth = sq * 0.52f

        linePaint.strokeWidth = sq * 0.24f
        canvas.drawLine(from.x, from.y, to.x - ux * headLen, to.y - uy * headLen, linePaint)

        val angle = atan2(dy.toDouble(), dx.toDouble())
        val p1 = PointF(to.x, to.y)
        val p2 = PointF(
            (to.x - headLen * cos(angle - Math.PI / 6)).toFloat(),
            (to.y - headLen * sin(angle - Math.PI / 6)).toFloat()
        )
        val p3 = PointF(
            (to.x - headLen * cos(angle + Math.PI / 6)).toFloat(),
            (to.y - headLen * sin(angle + Math.PI / 6)).toFloat()
        )

        val path = Path().apply {
            moveTo(p1.x, p1.y)
            lineTo(p2.x, p2.y)
            lineTo(p3.x, p3.y)
            close()
        }
        canvas.drawPath(path, arrowPaint)
        canvas.drawCircle(from.x, from.y, sq * 0.14f, arrowPaint)
    }

    companion object {
        fun squareCenter(sqName: String, rect: RectF, sqSize: Float, flipped: Boolean): PointF {
            val file = (sqName[0].lowercaseChar() - 'a').coerceIn(0, 7)
            val rank = (sqName[1].digitToIntOrNull()?.minus(1) ?: 0).coerceIn(0, 7)
            val col = if (!flipped) file else (7 - file)
            val row = if (!flipped) (7 - rank) else rank
            return PointF(
                rect.left + col * sqSize + sqSize / 2f,
                rect.top + row * sqSize + sqSize / 2f
            )
        }
    }
}
