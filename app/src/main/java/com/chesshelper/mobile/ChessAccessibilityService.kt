package com.chesshelper.mobile

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.*
import kotlin.math.abs

class ChessAccessibilityService : AccessibilityService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var lastTurnKey = ""
    private var movedTurnKey = ""
    private var wasRunning = false
    private var moveJob: Job? = null

    private val pollRunnable = object : Runnable {
        override fun run() {
            val prefs = getSharedPreferences("chess_helper", Context.MODE_PRIVATE)
            if (prefs.getBoolean("running", false)) {
                evaluateCurrentScreen(force = false)
                mainHandler.postDelayed(this, 700L)
            }
        }
    }

    data class PieceItem(val color: Char, val type: Char, val rect: Rect)

    override fun onServiceConnected() {
        super.onServiceConnected()
        mainHandler.removeCallbacks(pollRunnable)
        mainHandler.postDelayed(pollRunnable, 400L)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val prefs = getSharedPreferences("chess_helper", Context.MODE_PRIVATE)
        val isRunning = prefs.getBoolean("running", false)

        if (!isRunning) {
            wasRunning = false
            lastTurnKey = ""
            moveJob?.cancel()
            OverlayHelperService.instance?.getOverlayView()?.clearArrow()
            return
        }

        // Если только что включили во время игры — принудительно пересчитываем текущую позицию
        val justStarted = !wasRunning
        wasRunning = true

        mainHandler.removeCallbacks(pollRunnable)
        mainHandler.postDelayed(pollRunnable, 700L)

        evaluateCurrentScreen(force = justStarted)
    }

    private fun evaluateCurrentScreen(force: Boolean) {
        val prefs = getSharedPreferences("chess_helper", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("running", false)) return

        val root = rootInActiveWindow ?: return
        val pkg = root.packageName?.toString().orEmpty()
        if (!pkg.contains("chess", ignoreCase = true) &&
            !pkg.contains("chrome", ignoreCase = true) &&
            !pkg.contains("kiwi", ignoreCase = true)
        ) {
            return
        }

        val rawPieces = mutableListOf<PieceItem>()
        collectPieces(root, rawPieces)
        if (rawPieces.size < 2) return

        val widths = rawPieces.map { it.rect.width().toFloat() }
            .filter { it in 28f..260f }
            .sorted()
        if (widths.isEmpty()) return
        val sqSize = widths[widths.size / 2]
        val boardSize = sqSize * 8f

        val medianTop = rawPieces.map { it.rect.top.toFloat() }.sorted()[rawPieces.size / 2]
        val pieces = rawPieces.filter { abs(it.rect.top - medianTop) <= boardSize * 1.15f }
        if (pieces.size < 2) return

        val screenWidth = resources.displayMetrics.widthPixels.toFloat()
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        for (p in pieces) {
            if (p.rect.left < minX) minX = p.rect.left.toFloat()
            if (p.rect.top < minY) minY = p.rect.top.toFloat()
        }

        val alignedLeft = if (minX in 0f..(sqSize * 0.6f) && screenWidth > 0f) 0f else minX
        val alignedBoardSize = if (alignedLeft == 0f && abs(screenWidth - boardSize) < sqSize * 0.6f) {
            screenWidth
        } else {
            boardSize
        }
        val effectiveSqSize = alignedBoardSize / 8f
        val boardRect = RectF(alignedLeft, minY, alignedLeft + alignedBoardSize, minY + alignedBoardSize)

        var whiteY = 0f
        var whiteCnt = 0
        var blackY = 0f
        var blackCnt = 0
        for (p in pieces) {
            if (p.color == 'w') {
                whiteY += p.rect.top
                whiteCnt++
            } else {
                blackY += p.rect.top
                blackCnt++
            }
        }
        val isFlipped = if (whiteCnt >= 2 && blackCnt >= 2) (whiteY / whiteCnt) < (blackY / blackCnt) else false
        val bottomColor = if (isFlipped) 'b' else 'w'

        val grid = Array(8) { CharArray(8) { '.' } }
        val posKeys = mutableListOf<String>()

        for (p in pieces) {
            val col = ((p.rect.centerX() - boardRect.left) / effectiveSqSize).toInt().coerceIn(0, 7)
            val row = ((p.rect.centerY() - boardRect.top) / effectiveSqSize).toInt().coerceIn(0, 7)
            val fileIdx = if (!isFlipped) col else (7 - col)
            val rankIdx = if (!isFlipped) (7 - row) else row
            val ch = if (p.color == 'w') p.type.uppercaseChar() else p.type.lowercaseChar()
            grid[rankIdx][fileIdx] = ch
            posKeys.add("${p.color}${p.type}${'a' + fileIdx}${rankIdx + 1}")
        }

        posKeys.sort()
        val posKey = posKeys.joinToString(",")
        val turnKey = "$posKey|$bottomColor"

        if (!force && turnKey == lastTurnKey) return
        lastTurnKey = turnKey

        val fenBoard = buildString {
            for (r in 7 downTo 0) {
                var empty = 0
                for (f in 0..7) {
                    val c = grid[r][f]
                    if (c == '.') empty++
                    else {
                        if (empty > 0) {
                            append(empty)
                            empty = 0
                        }
                        append(c)
                    }
                }
                if (empty > 0) append(empty)
                if (r > 0) append('/')
            }
        }

        val fen = "$fenBoard $bottomColor KQkq - 0 1"
        val depth = prefs.getInt("depth", 12)
        val delayMs = prefs.getInt("delay", 350).toLong()
        val showArrow = prefs.getBoolean("showArrow", true)
        val autoMove = prefs.getBoolean("autoMove", true)

        moveJob?.cancel()
        moveJob = scope.launch(Dispatchers.IO) {
            val result = try {
                ChessEngineClient.analyzeFen(fen, depth)
            } catch (_: Exception) {
                null
            } ?: return@launch

            withContext(Dispatchers.Main) {
                if (lastTurnKey != turnKey) return@withContext

                val overlay = OverlayHelperService.instance?.getOverlayView()
                if (showArrow) {
                    overlay?.updateState(boardRect, result.bestMove, isFlipped, result.evalText, result.whiteRatio)
                } else {
                    overlay?.clearArrow()
                }

                if (autoMove && movedTurnKey != turnKey) {
                    delay(delayMs)
                    if (lastTurnKey == turnKey && movedTurnKey != turnKey) {
                        movedTurnKey = turnKey
                        performSwipeMove(result.bestMove, boardRect, effectiveSqSize, isFlipped)
                    }
                }
            }
        }
    }

    private fun collectPieces(node: AccessibilityNodeInfo?, out: MutableList<PieceItem>) {
        if (node == null) return
        val desc = "${node.contentDescription ?: ""} ${node.text ?: ""} ${node.viewIdResourceName ?: ""}".lowercase()
        val parsed = parsePieceLabel(desc)
        if (parsed != null) {
            val r = Rect()
            node.getBoundsInScreen(r)
            if (r.width() in 28..260 && abs(r.width() - r.height()) < r.width() * 0.3) {
                out.add(PieceItem(parsed.first, parsed.second, r))
            }
        }
        for (i in 0 until node.childCount) {
            collectPieces(node.getChild(i), out)
        }
    }

    private fun parsePieceLabel(text: String): Pair<Char, Char>? {
        val color = when {
            text.contains("white") || text.contains("бел") -> 'w'
            text.contains("black") || text.contains("черн") || text.contains("чёрн") -> 'b'
            else -> return null
        }
        val type = when {
            text.contains("pawn") || text.contains("пешк") -> 'p'
            text.contains("rook") || text.contains("ладь") -> 'r'
            text.contains("knight") || text.contains("кон") -> 'n'
            text.contains("bishop") || text.contains("слон") -> 'b'
            text.contains("queen") || text.contains("ферз") -> 'q'
            text.contains("king") || text.contains("корол") -> 'k'
            else -> return null
        }
        return color to type
    }

    private fun performSwipeMove(uci: String, boardRect: RectF, sqSize: Float, isFlipped: Boolean) {
        if (uci.length < 4) return
        val from = ArrowOverlayView.squareCenter(uci.substring(0, 2), boardRect, sqSize, isFlipped)
        val to = ArrowOverlayView.squareCenter(uci.substring(2, 4), boardRect, sqSize, isFlipped)

        val path = Path().apply {
            moveTo(from.x, from.y)
            lineTo(to.x, to.y)
        }

        val stroke = GestureDescription.StrokeDescription(path, 0L, 140L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        dispatchGesture(gesture, null, null)
    }

    override fun onInterrupt() {
        moveJob?.cancel()
        mainHandler.removeCallbacks(pollRunnable)
        OverlayHelperService.instance?.getOverlayView()?.clearArrow()
    }

    override fun onDestroy() {
        super.onDestroy()
        moveJob?.cancel()
        mainHandler.removeCallbacks(pollRunnable)
        scope.cancel()
        OverlayHelperService.instance?.getOverlayView()?.clearArrow()
    }
}
