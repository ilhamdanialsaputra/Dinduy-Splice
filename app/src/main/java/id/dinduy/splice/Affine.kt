package id.dinduy.splice

import kotlin.math.*

/* =====================================================================================
 * Affine.kt — matematika transform 2x2 murni (tanpa Android), dipakai render, hit-test, group, dan unit test.
 *
 * Model transform satu objek:   L = R(r) · K(skx, sky) · S(sx, sy)
 *   sx = s            (skala X; properti "s", kompatibel dengan proyek lama)
 *   sy = s · ar       (skala Y = skala X × rasio; properti "ar", default 1 = proporsional)
 *   K  = [[1, tan skx], [tan sky, 1]]   (skew, derajat)
 * Matriks disimpan sebagai [a, b, c, d]:  dunia = (a·u + c·v,  b·u + d·v).
 * Karena Y = s · ar, setiap kode lama yang hanya mengubah "s" (pinch, handle sudut, multi-select) otomatis
 * tetap proporsional meskipun objek sudah diregangkan.
 * ===================================================================================== */

const val SKEW_MAX = 75.0

fun tanDeg(d: Double): Double = tan(Math.toRadians(d.coerceIn(-SKEW_MAX, SKEW_MAX)))

fun linId(): DoubleArray = doubleArrayOf(1.0, 0.0, 0.0, 1.0)

/** R(rDeg) · K(skx, sky) · S(sx, sy) */
fun linOf(sx: Double, sy: Double, skx: Double, sky: Double, rDeg: Double): DoubleArray {
    val a0 = sx; val b0 = tanDeg(sky) * sx
    val c0 = tanDeg(skx) * sy; val d0 = sy
    val th = Math.toRadians(rDeg); val cs = cos(th); val sn = sin(th)
    return doubleArrayOf(cs * a0 - sn * b0, sn * a0 + cs * b0, cs * c0 - sn * d0, sn * c0 + cs * d0)
}

fun linOf(p: Props): DoubleArray = linOf(p.s, p.s * p.ar, p.skx, p.sky, p.r)

/** P · Q (Q dikerjakan lebih dulu). */
fun linMul(p: DoubleArray, q: DoubleArray): DoubleArray = doubleArrayOf(
    p[0] * q[0] + p[2] * q[1], p[1] * q[0] + p[3] * q[1],
    p[0] * q[2] + p[2] * q[3], p[1] * q[2] + p[3] * q[3],
)

fun linApply(m: DoubleArray, u: Double, v: Double): Pair<Double, Double> = (m[0] * u + m[2] * v) to (m[1] * u + m[3] * v)

fun linDet(m: DoubleArray): Double = m[0] * m[3] - m[1] * m[2]

/** Kebalikan matriks; null bila singular. */
fun linInv(m: DoubleArray): DoubleArray? {
    val det = linDet(m); if (abs(det) < 1e-12) return null
    return doubleArrayOf(m[3] / det, -m[1] / det, -m[2] / det, m[0] / det)
}

/** Skala terbesar sumbu lokal di dunia (untuk memilih resolusi raster). */
fun linMag(m: DoubleArray): Double = max(hypot(m[0], m[1]), hypot(m[2], m[3]))

/** Hasil uraian matriks jadi parameter transform: skala X, rasio Y/X, skew X (derajat; skew Y = 0), rotasi (derajat). */
class Decomp(val s: Double, val ar: Double, val skx: Double, val r: Double)

/**
 * Uraikan matriks (det > 0) jadi R · K(skx, 0) · S(sx, sy) lewat dekomposisi QR. Eksak selama |skx| <= SKEW_MAX.
 * [near] = rotasi nominal (derajat): hasil dipilih paling dekat dengannya supaya tidak melompat 360 derajat.
 */
fun linDecompose(m: DoubleArray, near: Double = 0.0): Decomp {
    val sx = max(hypot(m[0], m[1]), 1e-9)
    var r = Math.toDegrees(atan2(m[1], m[0]))
    r = near + wrap180(r - near)
    val det = linDet(m)
    val sy = max(det / sx, 1e-9)
    val u12 = (m[0] * m[2] + m[1] * m[3]) / sx
    val kx = Math.toDegrees(atan(u12 / sy)).coerceIn(-SKEW_MAX, SKEW_MAX)
    return Decomp(sx, sy / sx, kx, r)
}

/** Bungkus selisih sudut ke (-180, 180]. */
fun wrap180(d: Double): Double { var x = d % 360.0; if (x > 180.0) x -= 360.0; if (x <= -180.0) x += 360.0; return x }

/** Transform tidak seragam? (ada regangan atau skew) */
fun Props.isUniform(): Boolean = abs(ar - 1.0) < 1e-9 && abs(skx) < 1e-9 && abs(sky) < 1e-9
