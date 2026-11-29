package com.chesshelper.mobile

import android.content.Context
import kotlinx.coroutines.Dispatchers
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

    private fun ensureLocalEngine(context: Context): Boolean {
        if (process != null && writer != null && reader != null) {
            try {
                writer?.write("isready\n")
                writer?.flush()
                val deadline = System.currentTimeMillis() + 1500L
                while (System.currentTimeMillis() < deadline) {
                    val line = reader?.readLine() ?: break
                    if (line.trim() == "readyok") return true
                }
            } catch (_: Exception) {
                destroyLocalEngine()
            }
        }

        destroyLocalEngine()
        val bin = findStockfishBinary(context) ?: return false

        return try {
            val pb = ProcessBuilder(bin.absolutePath)
            pb.redirectErrorStream(true)
            val proc = pb.start()
            val out = BufferedWriter(OutputStreamWriter(proc.outputStream))
            val inp = BufferedReader(InputStreamReader(proc.inputStream))

            out.write("uci\n")
            out.write("isready\n")
            out.flush()

            var gotReady = false
            val deadline = System.currentTimeMillis() + 3000L
            while (System.currentTimeMillis() < deadline) {
                val line = inp.readLine() ?: break
                if (line.trim() == "readyok") {
                    gotReady = true
                    break
                }
            }

            if (!gotReady) {
                proc.destroyForcibly()
                return false
            }

            process = proc
            writer = out
            reader = inp
            true
        } catch (_: Exception) {
            destroyLocalEngine()
            false
        }
    }

    private fun destroyLocalEngine() {
        try {
            writer?.write("quit\n")
            writer?.flush()
        } catch (_: Exception) {
        }
        try {
            reader?.close()
        } catch (_: Exception) {
        }
        try {
            writer?.close()
        } catch (_: Exception) {
        }
        try {
            process?.destroyForcibly()
        } catch (_: Exception) {
        }
        process = null
        writer = null
        reader = null
    }

    private suspend fun analyzeWithLocalStockfish(
        context: Context,
        fen: String,
        depth: Int
    ): AnalysisResult? = engineMutex.withLock {
        withTimeoutOrNull(4500L) {
            if (!ensureLocalEngine(context)) return@withTimeoutOrNull null

            val out = writer ?: return@withTimeoutOrNull null
            val inp = reader ?: return@withTimeoutOrNull null
            val targetDepth = depth.coerceIn(6, 16)
            val isBlackTurn = fen.split(" ").getOrNull(1) == "b"

            var lastCpPawns: Float? = null
            var lastMateMoves: Int? = null
            var bestMove = ""

            try {
                out.write("stop\n")
                out.write("ucinewgame\n")
                out.write("position fen $fen\n")
                out.write("go depth $targetDepth\n")
                out.flush()

                val deadline = System.currentTimeMillis() + 3800L
                while (System.currentTimeMillis() < deadline) {
                    val line = inp.readLine() ?: break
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
                        break
                    }
                }
            } catch (_: Exception) {
                destroyLocalEngine()
                return@withTimeoutOrNull null
            }

            if (bestMove.length < 4 || bestMove == "(none)") return@withTimeoutOrNull null

            val mate = lastMateMoves
            if (mate != null) {
                return@withTimeoutOrNull AnalysisResult(
                    bestMove = bestMove,
                    evalText = "#$mate",
                    whiteRatio = if (mate > 0) 0.97f else 0.03f
                )
            }

            val pawns = lastCpPawns ?: 0f
            val sign = if (pawns >= 0f) "+" else ""
            return@withTimeoutOrNull AnalysisResult(
                bestMove = bestMove,
                evalText = "$sign${String.format(Locale.US, "%.1f", pawns)}",
                whiteRatio = (0.5f + pawns * 0.05f).coerceIn(0.03f, 0.97f)
            )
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
                return@withContext localResult
            }
        }

        val encodedFen = URLEncoder.encode(fen, "UTF-8")

        // Резерв 1: Lichess Cloud Eval
        try {
            val url = URL("https://lichess.org/api/cloud-eval?fen=$encodedFen&multiPv=1")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 4000
                readTimeout = 4000
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "ChessHelperAndroid/1.0")
            }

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
                            return@withContext AnalysisResult(
                                bestMove = best,
                                evalText = "#$mate",
                                whiteRatio = if (mate > 0) 0.97f else 0.03f
                            )
                        } else {
                            val cp = first.optInt("cp", 0)
                            val pawns = cp / 100f
                            val sign = if (pawns >= 0) "+" else ""
                            return@withContext AnalysisResult(
                                bestMove = best,
                                evalText = "$sign${String.format(Locale.US, "%.1f", pawns)}",
                                whiteRatio = (0.5f + pawns * 0.05f).coerceIn(0.03f, 0.97f)
                            )
                        }
                    }
                }
            }
            conn.disconnect()
        } catch (_: Exception) {
        }

        // Резерв 2: Stockfish Online API
        try {
            val d = depth.coerceIn(6, 14)
            val url = URL("https://stockfish.online/api/s/v2.php?fen=$encodedFen&depth=$d")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 6000
                readTimeout = 6000
                setRequestProperty("User-Agent", "ChessHelperAndroid/1.0")
            }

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
                        return@withContext AnalysisResult(
                            bestMove = best,
                            evalText = "$sign${String.format(Locale.US, "%.1f", eval)}",
                            whiteRatio = (0.5f + eval * 0.05f).coerceIn(0.03f, 0.97f)
                        )
                    }
                }
            }
            conn.disconnect()
        } catch (_: Exception) {
        }

        return@withContext null
    }
}
