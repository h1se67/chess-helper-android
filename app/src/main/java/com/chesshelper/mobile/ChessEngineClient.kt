package com.chesshelper.mobile

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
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

    suspend fun analyzeFen(fen: String, depth: Int): AnalysisResult? = withContext(Dispatchers.IO) {
        val encodedFen = URLEncoder.encode(fen, "UTF-8")

        // 1. Быстрый облачный анализ Lichess
        try {
            val url = URL("https://lichess.org/api/cloud-eval?fen=$encodedFen&multiPv=1")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 4500
                readTimeout = 4500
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

        // 2. Резервный Stockfish Online API
        try {
            val d = depth.coerceIn(6, 14)
            val url = URL("https://stockfish.online/api/s/v2.php?fen=$encodedFen&depth=$d")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 7000
                readTimeout = 7000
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
