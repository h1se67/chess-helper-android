package com.chesshelper.mobile

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

object ChessEngineClient {

    data class AnalysisResult(
        val bestMove: String,
        val evalText: String,
        val whiteRatio: Float
    )

    private val engineMutex = Mutex()
    private var process: Process? = null
    private var writer: BufferedWriter? = null
    private var reader: BufferedReader? = null

    private fun findStockfishBinary(context: Context): File? {
        val nativeDir = context.applicationInfo.nativeLibraryDir ?: return null
        val candidates = listOf(
            File(nativeDir, "libstockfish.so"),
            File(nativeDir, "stockfish")
        )
        return candidates.firstOrNull { it.exists() && it.canExecute() }
    }

    private suspend fun readLineWithTimeout(inp: BufferedReader, timeoutMs: Long): String? {
        return withTimeoutOrNull(timeoutMs) {
            withContext(Dispatchers.IO) {
                try {
                    inp.readLine()
                } catch (_: Exception) {
                    null
                }
            }
        }
    }

    private suspend fun waitForToken(inp: BufferedReader, token: String, timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val remaining = (deadline - System.currentTimeMillis()).coerceAtLeast(50L)
            val line = readLineWithTimeout(inp, remaining) ?: return false
            if (line.trim() == token) {
                return true
            }
        }
        return false
    }

    private suspend fun ensureLocalEngine(context: Context): Boolean {
        val existingOut = writer
        val existingIn = reader
        val existingProc = process
        if (existingProc != null && existingOut != null && existingIn != null && existingProc.isAlive) {
            try {
                withContext(Dispatchers.IO) {
                    existingOut.write("isready\n")
                    existingOut.flush()
                }
                if (waitForToken(existingIn, "readyok", 800L)) {
                    return true
                }
            } catch (_: Exception) {
            }
            destroyLocalEngine()
        }

        val bin = findStockfishBinary(context) ?: return false

        return try {
            val pb = ProcessBuilder(bin.absolutePath)
            pb.redirectErrorStream(true)
            val proc = withContext(Dispatchers.IO) { pb.start() }
            val out = BufferedWriter(OutputStreamWriter(proc.outputStream))
            val inp = BufferedReader(InputStreamReader(proc.inputStream))

            withContext(Dispatchers.IO) {
                out.write("uci\n")
                out.write("setoption name Threads value 2\n")
                out.write("setoption name Hash value 16\n")
                out.flush()
            }
            if (!waitForToken(inp, "uciok", 1500L)) {
                proc.destroyForcibly()
                return false
            }

            withContext(Dispatchers.IO) {
                out.write("ucinewgame\n")
                out.write("isready\n")
                out.flush()
            }
            if (!waitForToken(inp, "readyok", 1500L)) {
                proc.destroyForcibly()
                return false
            }

            process = proc
            writer = out
            reader = inp
            Log.d("ChessHelper", "Local Stockfish ready: ${bin.absolutePath}")
            true
        } catch (e: Exception) {
            Log.e("ChessHelper", "Failed to start local Stockfish", e)
            destroyLocalEngine()
            false
        }
    }

    private fun destroyLocalEngine() {
        val procToKill = process
        val readerToClose = reader
        val writerToClose = writer

        process = null
        writer = null
        reader = null

        try {
            writerToClose?.write("stop\nquit\n")
            writerToClose?.flush()
        } catch (_: Exception) {
        }
        try {
            readerToClose?.close()
        } catch (_: Exception) {
        }
        try {
            writerToClose?.close()
        } catch (_: Exception) {
        }
        try {
            procToKill?.destroyForcibly()
        } catch (_: Exception) {
        }
    }

    private suspend fun analyzeWithLocalStockfish(
        context: Context,
        fen: String,
        depth: Int
    ): AnalysisResult? = engineMutex.withLock {
        val targetDepth = depth.coerceIn(5, 10)
        val moveTimeMs = 550L
        val isBlackTurn = fen.split(" ").getOrNull(1) == "b"

        if (!ensureLocalEngine(context)) return@withLock null

        val out = writer ?: return@withLock null
        val inp = reader ?: return@withLock null

        var lastCpPawns: Float? = null
        var lastMateMoves: Int? = null
        var bestMove = ""

        val completed = withTimeoutOrNull(1700L) {
            try {
                withContext(Dispatchers.IO) {
                    out.write("position fen $fen\n")
                    out.write("go movetime $moveTimeMs depth $targetDepth\n")
                    out.flush()
                }

                val deadline = System.currentTimeMillis() + 1500L
                while (System.currentTimeMillis() < deadline) {
                    val remaining = (deadline - System.currentTimeMillis()).coerceAtLeast(50L)
                    val line = readLineWithTimeout(inp, remaining) ?: break
                    val trimmed = line.trim()

                    if (trimmed.startsWith("info ")) {
                        val tokens = trimmed.split(" ")
                        val scoreIdx = tokens.indexOf("score")
                        if (scoreIdx >= 0 && scoreIdx + 2 < tokens.size) {
                            val scoreType = tokens[scoreIdx + 1]
                            val rawVal = tokens[scoreIdx + 2].toIntOrNull()
                            if (rawVal != null) {
                                val signedVal = if (isBlackTurn) -rawVal else rawVal
                                if (scoreType == "cp") {
                                    lastCpPawns = signedVal / 100f
                                    lastMateMoves = null
                                } else if (scoreType == "mate") {
                                    lastMateMoves = signedVal
                                    lastCpPawns = null
                                }
                            }
                        }
                    } else if (trimmed.startsWith("bestmove ")) {
                        val parts = trimmed.split(" ")
                        bestMove = parts.getOrNull(1).orEmpty().lowercase(Locale.ROOT)
                        return@withTimeoutOrNull true
                    }
                }
                false
            } catch (e: Exception) {
                Log.e("ChessHelper", "Local Stockfish analysis error", e)
                false
            }
        }

        if (completed != true || bestMove.length < 4 || bestMove == "(none)") {
            Log.w("ChessHelper", "Local Stockfish timeout/invalid move ($bestMove), resetting process")
            destroyLocalEngine()
            return@withLock null
        }

        val mate = lastMateMoves
        if (mate != null) {
            return@withLock AnalysisResult(
                bestMove = bestMove,
                evalText = "#$mate",
                whiteRatio = if (mate > 0) 0.97f else 0.03f
            )
        }

        val pawns = lastCpPawns ?: 0f
        val sign = if (pawns >= 0f) "+" else ""
        return@withLock AnalysisResult(
            bestMove = bestMove,
            evalText = "$sign${String.format(Locale.US, "%.1f", pawns)}",
            whiteRatio = (0.5f + pawns * 0.05f).coerceIn(0.03f, 0.97f)
        )
    }

    private fun fetchLichessCloud(encodedFen: String): AnalysisResult? {
        return try {
            val url = URL("https://lichess.org/api/cloud-eval?fen=$encodedFen&multiPv=1")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 1800
                readTimeout = 1800
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "ChessHelperAndroid/1.0")
            }

            try {
                if (conn.responseCode == 200) {
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    val json = JSONObject(body)
                    val pvs = json.optJSONArray("pvs")
                    if (pvs != null && pvs.length() > 0) {
                        val first = pvs.getJSONObject(0)
                        val moves = first.optString("moves", "").trim().split(" ")
                        val best = moves.firstOrNull().orEmpty().lowercase(Locale.ROOT)
                        if (best.length >= 4) {
                            if (first.has("mate")) {
                                val mate = first.getInt("mate")
                                return AnalysisResult(
                                    bestMove = best,
                                    evalText = "#$mate",
                                    whiteRatio = if (mate > 0) 0.97f else 0.03f
                                )
                            } else {
                                val cp = first.optInt("cp", 0)
                                val pawns = cp / 100f
                                val sign = if (pawns >= 0) "+" else ""
                                return AnalysisResult(
                                    bestMove = best,
                                    evalText = "$sign${String.format(Locale.US, "%.1f", pawns)}",
                                    whiteRatio = (0.5f + pawns * 0.05f).coerceIn(0.03f, 0.97f)
                                )
                            }
                        }
                    }
                }
            } finally {
                conn.disconnect()
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchStockfishOnline(encodedFen: String, depth: Int): AnalysisResult? {
        return try {
            val d = depth.coerceIn(6, 10)
            val url = URL("https://stockfish.online/api/s/v2.php?fen=$encodedFen&depth=$d")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 2200
                readTimeout = 2200
                setRequestProperty("User-Agent", "ChessHelperAndroid/1.0")
            }

            try {
                if (conn.responseCode == 200) {
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    val json = JSONObject(body)
                    if (json.optBoolean("success", false)) {
                        val bmRaw = json.optString("bestmove", "").trim()
                        val parts = bmRaw.split(" ")
                        val best = (if (parts.size >= 2) parts[1] else bmRaw).lowercase(Locale.ROOT)
                        if (best.length >= 4 && best != "(none)") {
                            val eval = json.optDouble("evaluation", 0.0).toFloat()
                            val sign = if (eval >= 0) "+" else ""
                            return AnalysisResult(
                                bestMove = best,
                                evalText = "$sign${String.format(Locale.US, "%.1f", eval)}",
                                whiteRatio = (0.5f + eval * 0.05f).coerceIn(0.03f, 0.97f)
                            )
                        }
                    }
                }
            } finally {
                conn.disconnect()
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    suspend fun analyzeFen(
        fen: String,
        depth: Int,
        context: Context? = null
    ): AnalysisResult? = withContext(Dispatchers.IO) {
        if (context != null) {
            val localResult = analyzeWithLocalStockfish(context.applicationContext, fen, depth)
            if (localResult != null) {
                Log.d("ChessHelper", "Engine source=local best=${localResult.bestMove}")
                return@withContext localResult
            }
        }

        val encodedFen = URLEncoder.encode(fen, "UTF-8")

        // Резерв 1: Lichess Cloud Eval
        val lichessResult = fetchLichessCloud(encodedFen)
        if (lichessResult != null) {
            return@withContext lichessResult
        }

        // Резерв 2: Stockfish Online API (только если нужен быстрый фолбэк)
        return@withContext coroutineScope {
            val onlineDeferred = async(Dispatchers.IO) {
                fetchStockfishOnline(encodedFen, depth)
            }
            withTimeoutOrNull(2400L) {
                onlineDeferred.await()
            } ?: run {
                onlineDeferred.cancel()
                null
            }
        }
    }
}
