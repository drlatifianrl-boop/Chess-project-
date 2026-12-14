package com.chessbubble

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.abs

class EngineResult(val uci: String, val eval: String)

/** Runs the bundled Stockfish binary and talks UCI to it. */
object Engine {
    private var proc: Process? = null
    private var rd: BufferedReader? = null
    private var wr: BufferedWriter? = null

    private fun send(s: String) {
        wr!!.write(s)
        wr!!.write("\n")
        wr!!.flush()
    }

    private fun waitFor(token: String): Boolean {
        while (true) {
            val l = rd!!.readLine() ?: return false
            if (l.startsWith(token)) return true
        }
    }

    @Synchronized
    private fun ensure(ctx: Context): Boolean {
        if (proc?.isAlive == true) return true
        return try {
            val path = ctx.applicationInfo.nativeLibraryDir + "/libstockfish.so"
            val p = ProcessBuilder(path).redirectErrorStream(true).start()
            proc = p
            rd = p.inputStream.bufferedReader()
            wr = p.outputStream.bufferedWriter()
            send("uci")
            if (!waitFor("uciok")) return false
            send("setoption name Threads value 2")
            send("setoption name Hash value 64")
            send("isready")
            waitFor("readyok")
        } catch (t: Throwable) {
            false
        }
    }

    @Synchronized
    fun best(ctx: Context, fen: String, ms: Int = 1000): EngineResult? {
        if (!ensure(ctx)) return null
        var result: EngineResult? = null
        try {
            send("position fen $fen")
            send("go movetime $ms")
            var eval = ""
            var line = rd!!.readLine()
            while (line != null) {
                if (line.startsWith("info") && line.contains(" score ")) {
                    val m = Regex("score (cp|mate) (-?\\d+)").find(line)
                    if (m != null) {
                        val v = m.groupValues[2].toInt()
                        eval = if (m.groupValues[1] == "cp") {
                            String.format(Locale.US, "%+.1f", v / 100.0)
                        } else {
                            "mate in ${abs(v)}" + if (v < 0) " (against you)" else ""
                        }
                    }
                } else if (line.startsWith("bestmove")) {
                    val mv = line.split(" ").getOrNull(1)
                    if (mv != null && mv != "(none)") result = EngineResult(mv, eval)
                    break
                }
                line = rd!!.readLine()
            }
        } catch (t: Throwable) {
            result = null
        }
        return result
    }

    /** "e2e4" -> "Pawn e4   (e2→e4)" using the parsed board to name the piece. */
    fun describe(pos: Position, r: EngineResult): String {
        val u = r.uci
        val from = u.substring(0, 2)
        val to = u.substring(2, 4)
        val p = pos.board[8 - (from[1] - '0')][from[0] - 'a']
        val name = when (p?.type) {
            'P' -> "Pawn"; 'N' -> "Knight"; 'B' -> "Bishop"
            'R' -> "Rook"; 'Q' -> "Queen"; 'K' -> "King"
            else -> "Piece"
        }
        val main = if (p?.type == 'K' && abs(from[0] - to[0]) == 2) {
            if (to[0] > from[0]) "Castle kingside" else "Castle queenside"
        } else {
            var s = "$name $to"
            if (u.length > 4) {
                s += " = " + when (u[4]) {
                    'q' -> "Queen"; 'r' -> "Rook"; 'b' -> "Bishop"; 'n' -> "Knight"; else -> ""
                }
            }
            s
        }
        return "$main   ($from→$to)" + if (r.eval.isNotEmpty()) "\nEval ${r.eval}" else ""
    }
}

/** Backup: send the screenshot straight to Claude when local detection fails. */
object ClaudeFallback {
    private const val PROMPT =
        "This is a screenshot of a chess game. I am the player at the BOTTOM of the board " +
            "and it is my turn. Read the position carefully piece by piece, then find the best " +
            "move for me. Reply in exactly this format and nothing else:\n" +
            "MOVE: <Piece> <destination square> (<from>→<to>)\n" +
            "WHY: <one short sentence>\n" +
            "If no chess board is visible, reply: MOVE: none - board not visible"

    fun ask(key: String, jpeg: ByteArray): String {
        val image = JSONObject().apply {
            put("type", "image")
            put("source", JSONObject().apply {
                put("type", "base64")
                put("media_type", "image/jpeg")
                put("data", Base64.encodeToString(jpeg, Base64.NO_WRAP))
            })
        }
        val text = JSONObject().apply {
            put("type", "text")
            put("text", PROMPT)
        }
        val body = JSONObject().apply {
            put("model", "claude-sonnet-5-5")
            put("max_tokens", 2000)
            put("messages", JSONArray().put(JSONObject().apply {
                put("role", "user")
                put("content", JSONArray().put(image).put(text))
            }))
        }

        val conn = (URL("https://api.anthropic.com/v1/messages").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15000
            readTimeout = 90000
            doOutput = true
            setRequestProperty("x-api-key", key)
            setRequestProperty("anthropic-version", "2023-06-01")
            setRequestProperty("content-type", "application/json")
        }
        conn.outputStream.use { it.write(body.toString().toByteArray()) }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val resp = stream?.bufferedReader()?.readText() ?: ""
        if (code !in 200..299) return "Claude error $code: " + resp.take(150)

        val arr = JSONObject(resp).getJSONArray("content")
        val sb = StringBuilder()
        for (i in 0 until arr.length()) {
            val b = arr.getJSONObject(i)
            if (b.optString("type") == "text") sb.append(b.getString("text"))
        }
        return sb.toString().trim()
    }
}
