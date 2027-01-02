package id.arunika.citra.core

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/** Jarak kamera dari kanvas. Makin dekat, makin terasa dalamnya. */
fun depthOf(width: Float, height: Float): Float = 1.2f * max(width, height)

/**
 * Bentuk layer yang miring 3D atau yang sudutnya digeser, sebagai matriks 3 x 3 per baris. Masukannya jarak dari tengah layer dalam piksel,
 * dan hasilnya x, y, serta pembaginya, juga dari tengah layer. Null kalau layernya tetap datar.
 * [hinge] membuatnya berputar seperti sisi kubus, bukan di tempat.
 */
fun warp(w: Float, h: Float, tiltX: Float, tiltY: Float, corners: List<Float>, depth: Float, hinge: Boolean = false): FloatArray? {
    val bent = corners.size == 8 && corners.any { it != 0f } && convex(corners)
    if (tiltX == 0f && tiltY == 0f && !bent || w <= 0f || h <= 0f) return null
    val a = Math.toRadians(tiltX.toDouble())
    val b = Math.toRadians(tiltY.toDouble())
    val (sa, ca) = sin(a).toFloat() to cos(a).toFloat()
    val (sb, cb) = sin(b).toFloat() to cos(b).toFloat()
    val x = if (hinge) w / 2 * sb else 0f
    val y = if (hinge) -h / 2 * sa else 0f
    val z = if (hinge) w / 2 * (cb - 1) + h / 2 * (ca - 1) else 0f
    val tilt = floatArrayOf(cb, sa * sb, x, 0f, ca, y, sb / depth, -sa * cb / depth, 1 - z / depth)
    return if (bent) times(tilt, bend(w, h, corners)) else tilt
}

/** Memindahkan persegi panjang ke empat sudut yang digeser (rumus Heckbert). */
private fun bend(w: Float, h: Float, c: List<Float>): FloatArray {
    val (x0, y0) = (c[0] - 0.5f) * w to (c[1] - 0.5f) * h
    val (x1, y1) = (c[2] + 0.5f) * w to (c[3] - 0.5f) * h
    val (x3, y3) = (c[4] - 0.5f) * w to (c[5] + 0.5f) * h
    val (x2, y2) = (c[6] + 0.5f) * w to (c[7] + 0.5f) * h
    val (ax, ay) = x1 - x2 to y1 - y2
    val (bx, by) = x3 - x2 to y3 - y2
    val (sx, sy) = x0 - x1 + x2 - x3 to y0 - y1 + y2 - y3
    val det = ax * by - bx * ay
    val g = (sx * by - bx * sy) / det
    val k = (ax * sy - sx * ay) / det
    val quad = floatArrayOf(x1 - x0 + g * x1, x3 - x0 + k * x3, x0, y1 - y0 + g * y1, y3 - y0 + k * y3, y0, g, k, 1f)
    return times(quad, floatArrayOf(1 / w, 0f, 0.5f, 0f, 1 / h, 0.5f, 0f, 0f, 1f))
}

private fun times(a: FloatArray, b: FloatArray) = FloatArray(9) { i -> (0..2).sumOf { (a[i / 3 * 3 + it] * b[it * 3 + i % 3]).toDouble() }.toFloat() }

/** Titik hasil [m], atau null kalau ada di belakang kamera. */
fun through(m: FloatArray, x: Float, y: Float): Pair<Float, Float>? {
    val w = m[6] * x + m[7] * y + m[8]
    return if (w <= 1e-4f) null else (m[0] * x + m[1] * y + m[2]) / w to (m[3] * x + m[4] * y + m[5]) / w
}

/** Titik yang jaraknya [x] dan [y] dari tengah layer, setelah dimiringkan oleh [m] lalu diputar [rotation] derajat. Null kalau ada di belakang kamera. */
fun placed(m: FloatArray?, rotation: Float, x: Float, y: Float): Pair<Float, Float>? {
    val (u, v) = if (m == null) x to y else through(m, x, y) ?: return null
    val a = Math.toRadians(rotation.toDouble())
    return (u * cos(a) - v * sin(a)).toFloat() to (u * sin(a) + v * cos(a)).toFloat()
}

/** Kebalikan dari [m]. Null kalau layernya sedang terlihat tepat dari samping. */
fun inverse(m: FloatArray): FloatArray? {
    fun minor(r: Int, c: Int): Float {
        val (r1, r2) = (r + 1) % 3 to (r + 2) % 3
        val (c1, c2) = (c + 1) % 3 to (c + 2) % 3
        return m[r1 * 3 + c1] * m[r2 * 3 + c2] - m[r1 * 3 + c2] * m[r2 * 3 + c1]
    }
    val det = (0..2).sumOf { (m[it] * minor(0, it)).toDouble() }.toFloat()
    return if (abs(det) < 1e-3f) null else FloatArray(9) { minor(it % 3, it / 3) / det }
}

/** Keempat sudutnya masih membentuk bidang yang wajar: tidak bersilang, tidak penyok ke dalam, dan tidak gepeng. */
private fun convex(c: List<Float>): Boolean {
    val round = listOf(c[0] to c[1], c[2] + 1 to c[3], c[6] + 1 to c[7] + 1, c[4] to c[5] + 1)
    return round.indices.all { i ->
        val (ax, ay) = round[i]
        val (bx, by) = round[(i + 1) % 4]
        val (cx, cy) = round[(i + 2) % 4]
        (bx - ax) * (cy - by) - (by - ay) * (cx - bx) > 0.02f
    }
}

/** Menggeser sudut ke-[i] sejauh [x] dan [y] dari tempat asalnya. Kalau bentuknya jadi tidak wajar, sudutnya tetap di tempat lama. */
fun Layer.withCorner(i: Int, x: Float, y: Float): Layer {
    val new = (corners.takeIf { it.size == 8 } ?: List(8) { 0f }).toMutableList()
    new[i * 2] = x.coerceIn(-4f, 4f); new[i * 2 + 1] = y.coerceIn(-4f, 4f)
    return if (convex(new)) copy(corners = new) else this
}
