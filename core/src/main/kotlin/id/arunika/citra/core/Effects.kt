package id.arunika.citra.core

import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.sin

/** Efek jenis [type] yang berlaku di gambar ini. Saat transisi, yang dipakai yang lebih kuat. */
fun DrawItem.effect(type: EffectType): Effect? = effects.filter { it.type == type && it.amount > 0f }.maxByOrNull { it.amount }

/** Efek yang sudah ada diganti di tempatnya, dan null menghapusnya. */
fun Layer.withEffect(type: EffectType, effect: Effect?): Layer = copy(
    effects = if (effects.any { it.type == type }) effects.mapNotNull { if (it.type == type) effect else it } else effects + listOfNotNull(effect),
)

/** Detik untuk efek yang bergerak. Dihitung dari awal isi aslinya, bukan dari awal klip, supaya gerakannya tetap bersambung saat klip dipotong. */
val DrawItem.clock: Double get() = (layer.sourceIn * 100.0 / layer.speedPercent + local) / SECOND

/** Gerakan gambar karena efek shake dan pulse. [x] dan [y] dalam bagian dari ukuran layernya, dan [zoom] menutup tepi yang akan terbuka. */
class Shake(val x: Float, val y: Float, val turn: Float, val zoom: Float)

fun DrawItem.shake(): Shake? {
    // Dihitung dari waktu, bukan dari nomor frame, supaya preview dan export dengan fps berbeda bergoyang sama.
    val beat = effect(EffectType.PULSE)?.let { e -> (clock * e.speed * 2).let { exp(-5 * (it - floor(it))) }.toFloat() * e.amount * 0.3f }
    val e = effect(EffectType.SHAKE) ?: return beat?.let { Shake(0f, 0f, 0f, 1 + it) }
    val t = clock * e.speed * 9
    return Shake(wander(1, t) * e.amount * 0.06f, wander(2, t) * e.amount * 0.06f, wander(3, t) * e.amount * 2f, 1 + e.amount * 0.2f + (beat ?: 0f))
}

/** Angka acak -1 sampai 1 yang berubah halus mengikuti [t]. Selalu sama untuk [seed] dan waktu yang sama. */
private fun wander(seed: Int, t: Double): Float {
    fun at(i: Double) = sin(i * 12.9898 + seed * 78.233).let { it * 43758.5453 }.let { (it - floor(it)) * 2 - 1 }
    val i = floor(t)
    val k = (t - i).let { it * it * (3 - 2 * it) }
    return (at(i) + (at(i + 1) - at(i)) * k).toFloat()
}
