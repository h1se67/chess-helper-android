package com.chesshelper.mobile

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

object ChessEngineClient {

    data class AnalysisResult(
        val bestMove: String,
        val evalText: String,
        val whiteRatio: Float
    )

    // Быстрый облачный Stockfish 16+ / Lichess Cloud Eval (работает мгновенно на любом телефоне без нагрузки на батарею)
    suspend fun analyzeFen(fen: String, depth: Int): AnalysisResult? = withContext(Dispatchers.IO) {
        try {
            val encodedFen = URLEncoder.encode(fen, "UTF-8")
            val url = URL("https://lichess.org/api/cloud-eval?fen=$encodedFen&multiPv=1")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 2500
                readTimeout = 2500
                setRequestProperty("Accept", "application/json")
            }

            if (conn.responseCode == 200) {
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(body)
                val pvs = json.optJSONArray("pvs")
                if (pvs != null && pvs.length() > 0) {
                    val first = pvs.getJSONObject(0)
                    val moves = first.optString("moves", "").trim().split(" ")
                    val best = moves.firstOrNull().orEmpty()
                    if (best.length >= 4) {
                        val hasMate = first.has("mate")
                        return@withContext if (hasMate) {
                            val mate = first.getInt("mate")
                            AnalysisResult(
                                bestMove = best,
                                evalText = "#$mate",
                                whiteRatio = if (mate > 0) 0.97f else 0.03f
                            )
                        } else {
                            val cp = first.optInt("cp", 0)
                            val pawns = cp / 100f
                            val sign = if (pawns >= 0) "+" else ""
                            AnalysisResult(
                                bestMove = best,
                                evalText = "$sign${String.format("%.1f", pawns)}",
                                whiteRatio = (0.5f + pawns * 0.05f).coerceIn(0.03f, 0.97f)
                            )
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }

        // Резервный API Stockfish Online (для редких миттельшпильных/эндшпильных позиций)
        try {
            val encodedFen = URLEncoder.encode(fen, "UTF-8")
            val d = depth.coerceIn(6, 15)
            val url = URL("https://stockfish.online/api/s/v2.php?fen=$encodedFen&depth=$d")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 3500
                readTimeout = 3500
            }
            if (conn.responseCode == 200) {
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(body)
                if (json.optBoolean("success", false)) {
                    val bmRaw = json.optString("bestmove", "")
                    val parts = bmRaw.split(" ")
                    val best = if (parts.size >= 2) parts[1] else ""
                    if (best.length >= 4) {
                        val eval = json.optDouble("evaluation", 0.0).toFloat()
                        val sign = if (eval >= 0) "+" else ""
                        return@withContext AnalysisResult(
                            bestMove = best,
                            evalText = "$sign${String.format("%.1f", eval)}",
                            whiteRatio = (0.5f + eval * 0.05f).coerceIn(0.03f, 0.97f)
                        )
                    }
                }
            }
        } catch (_: Exception) {
        }

        return@withContext null
    }
}
