package com.chessbubble

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import java.io.ByteArrayOutputStream
import kotlin.math.abs

/** Size (in px) every board square is scaled to before comparing. */
const val G = 32

data class Piece(val type: Char, val white: Boolean)

class BoardRect(val x: Int, val y: Int, val size: Int, val screenW: Int, val screenH: Int)

class Template(val type: Char, val bits: BooleanArray) {
    val dil: BooleanArray = Vision.dilate(bits)
    val count: Int = bits.count { it }
}

/** board[0] is rank 8, board[7] is rank 1, column 0 is file a. */
class Position(val fen: String, val board: Array<Array<Piece?>>, val bottomWhite: Boolean)

object Store {
    private fun p(c: Context) = c.getSharedPreferences("cfg", Context.MODE_PRIVATE)

    fun apiKey(c: Context): String = p(c).getString("key", "") ?: ""
    fun setApiKey(c: Context, k: String) {
        p(c).edit().putString("key", k.trim()).apply()
    }

    fun saveRect(c: Context, r: BoardRect) {
        p(c).edit().putString("rect", "${r.x},${r.y},${r.size},${r.screenW},${r.screenH}").apply()
    }

    fun rect(c: Context): BoardRect? {
        val s = p(c).getString("rect", null) ?: return null
        val v = s.split(",").mapNotNull { it.toIntOrNull() }
        return if (v.size == 5) BoardRect(v[0], v[1], v[2], v[3], v[4]) else null
    }

    fun saveTemplates(c: Context, t: List<Template>) {
        val s = t.joinToString(";") { tp ->
            val bits = String(CharArray(tp.bits.size) { if (tp.bits[it]) '1' else '0' })
            "${tp.type}:$bits"
        }
        p(c).edit().putString("tpl", s).apply()
    }

    fun templates(c: Context): List<Template> {
        val s = p(c).getString("tpl", "") ?: ""
        if (s.isEmpty()) return emptyList()
        return s.split(";").mapNotNull { e ->
            val a = e.split(":")
            if (a.size == 2 && a[0].isNotEmpty() && a[1].length == G * G) {
                Template(a[0][0], BooleanArray(G * G) { a[1][it] == '1' })
            } else null
        }
    }
}

object Vision {

    /** Thicken a binary edge map by 2px so small misalignments still match. */
    fun dilate(b: BooleanArray): BooleanArray {
        val out = BooleanArray(G * G)
        for (y in 0 until G) for (x in 0 until G) {
            if (!b[y * G + x]) continue
            for (dy in -2..2) for (dx in -2..2) {
                val yy = y + dy
                val xx = x + dx
                if (yy in 0 until G && xx in 0 until G) out[yy * G + xx] = true
            }
        }
        return out
    }

    private class Cell(val bits: BooleanArray, val centerLum: Float, val count: Int) {
        val dil: BooleanArray by lazy { dilate(bits) }
    }

    /** Cut one square out of the screenshot and turn it into an edge map. */
    private fun cell(src: Bitmap, r: BoardRect, row: Int, col: Int): Cell {
        val cs = r.size / 8f
        val x = (r.x + col * cs).toInt().coerceIn(0, src.width - 2)
        val y = (r.y + row * cs).toInt().coerceIn(0, src.height - 2)
        val w = cs.toInt().coerceIn(1, src.width - x)
        val h = cs.toInt().coerceIn(1, src.height - y)
        val crop = Bitmap.createBitmap(src, x, y, w, h)
        val sc = Bitmap.createScaledBitmap(crop, G, G, true)
        val px = IntArray(G * G)
        sc.getPixels(px, 0, G, 0, 0, G, G)
        val lum = FloatArray(G * G) {
            val c = px[it]
            0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)
        }
        val bits = BooleanArray(G * G)
        var n = 0
        for (yy in 1 until G - 1) for (xx in 1 until G - 1) {
            // ignore the corners where chess.com draws rank/file letters
            if ((xx < 8 && yy < 9) || (xx > 23 && yy > 22)) continue
            val gx = lum[yy * G + xx + 1] - lum[yy * G + xx - 1]
            val gy = lum[(yy + 1) * G + xx] - lum[(yy - 1) * G + xx]
            if (abs(gx) + abs(gy) > 70f) {
                bits[yy * G + xx] = true
                n++
            }
        }
        var s = 0f
        var k = 0
        for (yy in 11..20) for (xx in 11..20) {
            s += lum[yy * G + xx]
            k++
        }
        return Cell(bits, s / k, n)
    }

    private fun score(c: Cell, t: Template): Float {
        if (c.count == 0 || t.count == 0) return 0f
        var a = 0
        var b = 0
        for (i in 0 until G * G) {
            if (c.bits[i] && t.dil[i]) a++
            if (t.bits[i] && c.dil[i]) b++
        }
        return (a + b).toFloat() / (c.count + t.count)
    }

    /**
     * Learn what each piece looks like from a screenshot of the START position.
     * [white] = true if you are playing white (white pieces at the bottom).
     */
    fun calibrate(src: Bitmap, r: BoardRect, white: Boolean): List<Template>? {
        val back = if (white) "RNBQKBNR" else "RNBKQBNR"
        val out = ArrayList<Template>()
        for (row in listOf(0, 1, 6, 7)) for (col in 0..7) {
            val c = cell(src, r, row, col)
            if (c.count < 30) return null
            val type = if (row == 1 || row == 6) 'P' else back[col]
            out.add(Template(type, c.bits))
        }
        return out
    }

    /** Read the 8x8 screen grid. Returns null if any square can't be recognised. */
    fun parse(src: Bitmap, r: BoardRect, tpl: List<Template>): Array<Array<Piece?>>? {
        val grid = Array(8) { arrayOfNulls<Piece>(8) }
        for (row in 0..7) for (col in 0..7) {
            val c = cell(src, r, row, col)
            if (c.count < 30) continue // empty square
            var best = 0f
            var bt = '?'
            for (t in tpl) {
                val s = score(c, t)
                if (s > best) {
                    best = s
                    bt = t.type
                }
            }
            if (best < 0.6f) return null
            grid[row][col] = Piece(bt, c.centerLum > 128f)
        }
        return grid
    }

    /**
     * Turn the screen grid into a FEN. The player at the bottom of the screen is
     * assumed to be you, and it is assumed to be your turn.
     */
    fun position(g: Array<Array<Piece?>>): Position? {
        var wp = 0.0; var wpN = 0; var bp = 0.0; var bpN = 0
        var wa = 0.0; var wN = 0; var ba = 0.0; var bN = 0
        for (r in 0..7) for (c in 0..7) {
            val p = g[r][c] ?: continue
            if (p.white) {
                wa += r; wN++
                if (p.type == 'P') { wp += r; wpN++ }
            } else {
                ba += r; bN++
                if (p.type == 'P') { bp += r; bpN++ }
            }
        }
        if (wN == 0 || bN == 0) return null
        // White pieces sit lower on screen (bigger row index) if white is at the bottom.
        val bottomWhite = if (wpN > 0 && bpN > 0) wp / wpN > bp / bpN else wa / wN > ba / bN

        val b = Array(8) { i -> Array(8) { j -> if (bottomWhite) g[i][j] else g[7 - i][7 - j] } }

        var wk = 0; var bk = 0; var wpc = 0; var bpc = 0; var wt = 0; var bt = 0
        for (i in 0..7) for (j in 0..7) {
            val p = b[i][j] ?: continue
            if (p.type == 'P' && (i == 0 || i == 7)) return null
            if (p.white) {
                wt++
                if (p.type == 'K') wk++
                if (p.type == 'P') wpc++
            } else {
                bt++
                if (p.type == 'K') bk++
                if (p.type == 'P') bpc++
            }
        }
        if (wk != 1 || bk != 1 || wpc > 8 || bpc > 8 || wt > 16 || bt > 16) return null

        val sb = StringBuilder()
        for (i in 0..7) {
            var e = 0
            for (j in 0..7) {
                val p = b[i][j]
                if (p == null) {
                    e++
                } else {
                    if (e > 0) { sb.append(e); e = 0 }
                    sb.append(if (p.white) p.type else p.type.lowercaseChar())
                }
            }
            if (e > 0) sb.append(e)
            if (i < 7) sb.append('/')
        }

        fun at(i: Int, j: Int, t: Char, w: Boolean): Boolean {
            val p = b[i][j] ?: return false
            return p.type == t && p.white == w
        }
        var cast = ""
        if (at(7, 4, 'K', true) && at(7, 7, 'R', true)) cast += "K"
        if (at(7, 4, 'K', true) && at(7, 0, 'R', true)) cast += "Q"
        if (at(0, 4, 'K', false) && at(0, 7, 'R', false)) cast += "k"
        if (at(0, 4, 'K', false) && at(0, 0, 'R', false)) cast += "q"
        if (cast.isEmpty()) cast = "-"

        val fen = "$sb ${if (bottomWhite) "w" else "b"} $cast - 0 1"
        return Position(fen, b, bottomWhite)
    }

    /** JPEG of the board (or whole screen) to send to Claude as a backup. */
    fun jpegForClaude(src: Bitmap, r: BoardRect?): ByteArray {
        var bmp = src
        if (r != null && r.screenW == src.width && r.screenH == src.height) {
            val m = (r.size * 0.03f).toInt()
            val x = (r.x - m).coerceAtLeast(0)
            val y = (r.y - m).coerceAtLeast(0)
            val w = (r.size + 2 * m).coerceAtMost(src.width - x)
            val h = (r.size + 2 * m).coerceAtMost(src.height - y)
            if (w > 10 && h > 10) bmp = Bitmap.createBitmap(src, x, y, w, h)
        }
        val maxSide = 1400
        val sc = maxSide.toFloat() / maxOf(bmp.width, bmp.height)
        if (sc < 1f) {
            bmp = Bitmap.createScaledBitmap(bmp, (bmp.width * sc).toInt(), (bmp.height * sc).toInt(), true)
        }
        val bos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 88, bos)
        return bos.toByteArray()
    }
}
