package com.chesshelper.mobile

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.round

class ChessAccessibilityService : AccessibilityService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var lastTurnKey = ""
    private var movedTurnKey = ""
    private var wasRunning = false
    private var moveJob: Job? = null
    private var activeRequestKey = ""
    private var lastServiceLaunchMs = 0L

    private val pollRunnable = object : Runnable {
        override fun run() {
            val prefs = getSharedPreferences("chess_helper", Context.MODE_PRIVATE)
            if (prefs.getBoolean("running", true)) {
                bindOverlayRescan()
                evaluateCurrentScreen(force = false)
                mainHandler.postDelayed(this, 600L)
            }
        }
    }

    data class PieceItem(val color: Char, val type: Char, val rect: Rect)

    private fun bindOverlayRescan() {
        val overlay = OverlayHelperService.instance ?: return
        if (overlay.onForceRescan == null) {
            overlay.onForceRescan = { forceRescanCurrentPosition() }
        }
    }

    private fun ensureOverlayServiceStarted(pkg: String) {
        if (!Settings.canDrawOverlays(this)) return
        if (OverlayHelperService.instance != null) return

        val prefs = getSharedPreferences("chess_helper", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("auto_start", true)) return
        if (!prefs.getBoolean("running", true)) return

        val now = System.currentTimeMillis()
        if (now - lastServiceLaunchMs < 3000L) return
        lastServiceLaunchMs = now

        Log.d("ChessHelper", "Auto-starting OverlayHelperService for pkg=$pkg")
        try {
            val intent = Intent(this, OverlayHelperService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
        } catch (e: Exception) {
            Log.e("ChessHelper", "Failed to auto-start OverlayHelperService", e)
        }
    }

    fun forceRescanCurrentPosition() {
        mainHandler.post {
            Log.d("ChessHelper", "Force rescan triggered")
            lastTurnKey = ""
            movedTurnKey = ""
            activeRequestKey = ""
            moveJob?.cancel()
            moveJob = null
            OverlayHelperService.instance?.getOverlayView()?.clearArrow()
            mainHandler.removeCallbacks(pollRunnable)
            mainHandler.postDelayed(pollRunnable, 600L)
            evaluateCurrentScreen(force = true)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.d("ChessHelper", "Service connected")
        bindOverlayRescan()
        mainHandler.removeCallbacks(pollRunnable)
        mainHandler.postDelayed(pollRunnable, 400L)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val prefs = getSharedPreferences("chess_helper", Context.MODE_PRIVATE)
        val isRunning = prefs.getBoolean("running", true)

        if (!isRunning) {
            wasRunning = false
            lastTurnKey = ""
            movedTurnKey = ""
            activeRequestKey = ""
            moveJob?.cancel()
            moveJob = null
            OverlayHelperService.instance?.getOverlayView()?.clearArrow()
            return
        }

        val eventPkg = event?.packageName?.toString().orEmpty()
        if (isChessPackage(eventPkg)) {
            ensureOverlayServiceStarted(eventPkg)
        }

        bindOverlayRescan()

        val justStarted = !wasRunning
        wasRunning = true

        mainHandler.removeCallbacks(pollRunnable)
        mainHandler.postDelayed(pollRunnable, 600L)

        evaluateCurrentScreen(force = justStarted)
    }

    private fun isChessPackage(pkg: String): Boolean {
        return pkg.contains("chess", ignoreCase = true) ||
            pkg.contains("chrome", ignoreCase = true) ||
            pkg.contains("kiwi", ignoreCase = true) ||
            pkg.contains("firefox", ignoreCase = true) ||
            pkg.contains("brave", ignoreCase = true)
    }

    private fun evaluateCurrentScreen(force: Boolean) {
        val prefs = getSharedPreferences("chess_helper", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("running", true)) return

        val root = rootInActiveWindow ?: return
        val pkg = root.packageName?.toString().orEmpty()
        if (!isChessPackage(pkg)) return

        ensureOverlayServiceStarted(pkg)

        val rawPieces = mutableListOf<PieceItem>()
        collectPieces(root, rawPieces)
        if (rawPieces.size < 2) return

        val widths = rawPieces.map { it.rect.width().toFloat() }
            .filter { it in 28f..320f }
            .sorted()
        if (widths.isEmpty()) return

        val medianSq = widths[widths.size / 2]
        val screenWidth = resources.displayMetrics.widthPixels.toFloat()

        val fullWidth = screenWidth > 0f && medianSq * 8f >= screenWidth * 0.72f
        val boardLeft = 0f
        val boardSize = if (fullWidth) screenWidth else medianSq * 8f
        val sqSize = boardSize / 8f

        val tops = rawPieces.map { it.rect.top.toFloat() }.sorted()
        val medianTop = tops[tops.size / 2]
        val pieces = rawPieces.filter { abs(it.rect.centerY() - medianTop) <= boardSize * 0.85f }
        if (pieces.size < 2) return

        val estimatedTops = pieces.map { p ->
            val approxRow = ((p.rect.centerY() - (medianTop - boardSize * 0.45f)) / sqSize)
                .toInt()
                .coerceIn(0, 7)
            p.rect.centerY() - (approxRow + 0.5f) * sqSize
        }.sorted()
        val boardTop = estimatedTops[estimatedTops.size / 2]
        val boardRect = RectF(boardLeft, boardTop, boardLeft + boardSize, boardTop + boardSize)

        var whiteY = 0f
        var whiteCnt = 0
        var blackY = 0f
        var blackCnt = 0
        for (p in pieces) {
            if (p.color == 'w') {
                whiteY += p.rect.centerY()
                whiteCnt++
            } else {
                blackY += p.rect.centerY()
                blackCnt++
            }
        }
        val isFlipped = if (whiteCnt >= 1 && blackCnt >= 1) {
            (whiteY / whiteCnt) < (blackY / blackCnt)
        } else {
            false
        }
        val bottomColor = if (isFlipped) 'b' else 'w'

        val grid = Array(8) { CharArray(8) { '.' } }
        val posKeys = mutableListOf<String>()
        var whiteKings = 0
        var blackKings = 0

        for (p in pieces) {
            val col = round(((p.rect.centerX() - boardRect.left) / sqSize) - 0.5f).toInt().coerceIn(0, 7)
            val row = round(((p.rect.centerY() - boardRect.top) / sqSize) - 0.5f).toInt().coerceIn(0, 7)
            val fileIdx = if (!isFlipped) col else (7 - col)
            val rankIdx = if (!isFlipped) (7 - row) else row
            val ch = if (p.color == 'w') p.type.uppercaseChar() else p.type.lowercaseChar()
            if (ch == 'K') whiteKings++
            if (ch == 'k') blackKings++
            grid[rankIdx][fileIdx] = ch
            posKeys.add("${p.color}${p.type}${'a' + fileIdx}${rankIdx + 1}")
        }

        // Если доска в середине анимации хода и короли не считались ровно по 1 — ждём следующий тик
        if (whiteKings != 1 || blackKings != 1) {
            Log.d("ChessHelper", "Skip invalid board state: wK=$whiteKings bK=$blackKings pieces=${pieces.size}")
            return
        }

        posKeys.sort()
        val posKey = posKeys.joinToString(",")
        val turnKey = "$posKey|$bottomColor"

        if (!force && turnKey == activeRequestKey && moveJob?.isActive == true) return
        if (!force && turnKey == lastTurnKey && moveJob?.isActive != true) return

        Log.d("ChessHelper", "New valid position! pieces=${pieces.size} flipped=$isFlipped")
        lastTurnKey = turnKey
        activeRequestKey = turnKey
        OverlayHelperService.instance?.getOverlayView()?.clearArrow()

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

        val fen = "$fenBoard $bottomColor - - 0 1"
        Log.d("ChessHelper", "Analyzing FEN: $fen")

        val depth = prefs.getInt("depth", 12)
        val delayMs = prefs.getInt("delay", 350).toLong()
        val showArrow = prefs.getBoolean("showArrow", true)
        val autoMove = prefs.getBoolean("autoMove", true)

        moveJob?.cancel()
        moveJob = scope.launch(Dispatchers.IO) {
            val result = try {
                ChessEngineClient.analyzeFen(fen, depth, this@ChessAccessibilityService)
            } catch (e: Exception) {
                Log.e("ChessHelper", "analyzeFen error", e)
                null
            }

            withContext(Dispatchers.Main) {
                if (activeRequestKey == turnKey) {
                    activeRequestKey = ""
                }
                if (lastTurnKey != turnKey) return@withContext

                if (result == null) {
                    // Не блокируем эту позицию, если движок/сеть сорвались — повторим на следующем тике
                    Log.w("ChessHelper", "Result is null, will retry on next poll")
                    lastTurnKey = ""
                    return@withContext
                }

                val overlay = OverlayHelperService.instance?.getOverlayView()
                Log.d("ChessHelper", "Result=${result.bestMove} (${result.evalText}) overlay=${overlay != null}")

                if (showArrow) {
                    overlay?.updateState(boardRect, result.bestMove, isFlipped, result.evalText, result.whiteRatio)
                } else {
                    overlay?.clearArrow()
                }

                if (autoMove && movedTurnKey != turnKey) {
                    delay(delayMs)
                    if (lastTurnKey == turnKey && movedTurnKey != turnKey) {
                        movedTurnKey = turnKey
                        Log.d("ChessHelper", "Performing swipe: ${result.bestMove}")
                        performSwipeMove(result.bestMove, boardRect, sqSize, isFlipped)
                        delay(200L)
                        overlay?.clearArrow()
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
            if (r.width() in 28..320 && abs(r.width() - r.height()) < r.width() * 0.35) {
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
        if (uci.length < 4 || sqSize <= 0f) return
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
        Log.d("ChessHelper", "Service interrupted")
        activeRequestKey = ""
        moveJob?.cancel()
        mainHandler.removeCallbacks(pollRunnable)
        OverlayHelperService.instance?.getOverlayView()?.clearArrow()
    }

    override fun onDestroy() {
        super.onDestroy()
        Log.d("ChessHelper", "Service destroyed")
        OverlayHelperService.instance?.onForceRescan = null
        activeRequestKey = ""
        moveJob?.cancel()
        mainHandler.removeCallbacks(pollRunnable)
        scope.cancel()
        OverlayHelperService.instance?.getOverlayView()?.clearArrow()
    }
}
