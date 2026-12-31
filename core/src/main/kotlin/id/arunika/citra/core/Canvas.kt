package id.arunika.citra.core

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private val SIDES = 128.0..3840.0

/** Encoder video butuh sisi genap. */
private fun even(v: Double): Int = (v / 2).roundToInt() * 2

/**
 * Membaca ukuran kanvas yang diketik. Angka mulai dari 128 berarti piksel.
 * Dua angka kecil berarti rasio, misalnya 21 dan 9, dengan sisi pendek 1080 piksel.
 */
fun canvasSize(width: String, height: String): Pair<Int, Int>? {
    val w = width.replace(',', '.').toDoubleOrNull() ?: return null
    val h = height.replace(',', '.').toDoubleOrNull() ?: return null
    if (w in SIDES && h in SIDES) return even(w) to even(h)
    if (w <= 0 || h <= 0 || max(w, h) >= SIDES.start) return null
    val k = min(1080 / min(w, h), SIDES.endInclusive / max(w, h))
    return if (min(w, h) * k < SIDES.start) null else even(w * k) to even(h * k)
}

/**
 * Mengganti ukuran kanvas. Semua layer diperkecil atau diperbesar bersama sampai muat, jadi susunannya tetap dan tidak ada yang gepeng.
 * Composition dan adjustment tetap seukuran kanvas, karena isinya sudah ikut disesuaikan.
 */
fun Project.resized(newWidth: Int, newHeight: Int): Project {
    val k = min(newWidth.toFloat() / width, newHeight.toFloat() / height)
    val kx = width * k / newWidth
    val ky = height * k / newHeight
    fun fit(l: Layer): Layer {
        val full = l.type == LayerType.COMPOSITION || l.type == LayerType.ADJUSTMENT
        fun move(p: Prop, v: Float) = when (p) {
            Prop.X -> 0.5f + (v - 0.5f) * kx
            Prop.Y -> 0.5f + (v - 0.5f) * ky
            Prop.WIDTH -> if (full) v else v * kx
            Prop.HEIGHT -> if (full) v else v * ky
            else -> v
        }
        return l.copy(
            x = move(Prop.X, l.x), y = move(Prop.Y, l.y), width = move(Prop.WIDTH, l.width), height = move(Prop.HEIGHT, l.height),
            text = l.text?.let { it.copy(size = it.size * ky, strokeWidth = it.strokeWidth * ky) },
            shape = l.shape?.let { it.copy(strokeWidth = it.strokeWidth * kx) },
            keyframes = l.keyframes.map { it.copy(value = move(it.prop, it.value)) },
        )
    }
    return copy(width = newWidth, height = newHeight, compositions = compositions.map { it.mapLayers(::fit) })
}
