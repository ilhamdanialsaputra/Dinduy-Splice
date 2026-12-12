package id.dinduy.splice

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/* =====================================================================================
 * TextAnim.kt — matematika animasi teks (PURE). Satu "unit" = satu karakter, kata, atau baris.
 * Tiap unit punya keadaan (alpha, geser, skala, tampil) pada waktu lokal klip; Painter menerapkannya saat menggambar.
 * Preview = export: dihitung dari waktu klip yang sama, tanpa state.
 * ===================================================================================== */

class UnitAnim(val alpha: Float, val dx: Float, val dy: Float, val scale: Float, val show: Boolean) {
    val identity: Boolean get() = alpha >= .999f && abs(dx) < .01f && abs(dy) < .01f && abs(scale - 1f) < .001f
}

private fun hashRank(i: Int): Long = ((i + 1L) * 2654435761L) and 0xFFFFFFFFL

/** Peringkat tampil tiap unit: 0 = pertama muncul. fwd (kiri->kanan), rev, mid (dari tengah ke tepi), rand (acak tetap). */
fun orderRanks(order: String, n: Int): IntArray {
    val idx = (0 until n).toMutableList()
    when (order) {
        "rev" -> idx.reverse()
        "mid" -> { val c = (n - 1) / 2.0; idx.sortWith(compareBy<Int>({ abs(it - c) }, { it })) }
        "rand" -> idx.sortBy { hashRank(it) }
    }
    val rank = IntArray(n)
    idx.forEachIndexed { r, i -> rank[i] = r }
    return rank
}

/**
 * Keadaan satu unit. rank = urutan tampil, n = jumlah unit, tl = waktu lokal klip, clipDur = durasi klip, size = ukuran huruf (px).
 * Masuk: unit ke-rank mulai di rank·stagger, berjalan dur detik dengan kurva ease (kurva overshoot / spring = pantulan alami).
 * Keluar (out): urutan sama, unit terakhir selesai tepat di ujung klip.
 */
fun unitAnim(a: TextAnim, rank: Int, n: Int, tl: Double, clipDur: Double, size: Float): UnitAnim {
    val dur = max(a.dur, .001)
    val delay = rank * a.stagger
    val eIn = evalEase(a.ease, ((tl - delay) / dur).coerceIn(0.0, 1.0))
    var eOut = 0.0; var outStart = Double.POSITIVE_INFINITY
    if (a.out) {
        val span = (n - 1).coerceAtLeast(0) * a.stagger + dur
        outStart = clipDur - span + rank * a.stagger
        eOut = evalEase(a.ease, ((tl - outStart) / dur).coerceIn(0.0, 1.0))
    }
    val inA = eIn.coerceIn(0.0, 1.0); val outA = eOut.coerceIn(0.0, 1.0)
    return when (a.style) {
        "type" -> UnitAnim(1f, 0f, 0f, 1f, tl >= delay - 1e-9 && tl < outStart)
        "slide" -> {
            val d = a.dist * size
            val sx = when (a.dir) { "left" -> d; "right" -> -d; else -> 0.0 }
            val sy = when (a.dir) { "up" -> d; "down" -> -d; else -> 0.0 }
            val k = 1 - eIn
            val alpha = (inA * (1 - outA)).toFloat()
            UnitAnim(alpha, (sx * k - sx * eOut).toFloat(), (sy * k - sy * eOut).toFloat(), 1f, alpha > .002f)
        }
        "pop" -> {
            val sc = max(0.0, eIn * (1 - eOut)).toFloat()
            val alpha = (min(1.0, inA * 4) * (1 - min(1.0, outA * 4))).toFloat()
            UnitAnim(alpha, 0f, 0f, sc, alpha > .002f && sc > .002f)
        }
        else -> { val alpha = (inA * (1 - outA)).toFloat(); UnitAnim(alpha, 0f, 0f, 1f, alpha > .002f) }
    }
}
