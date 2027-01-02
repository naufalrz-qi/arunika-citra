package id.arunika.citra.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.max

private val SPRING = Curve.Bezier(0.34f, 1.56f, 0.64f, 1f)

/** Cara sebuah klip muncul atau menghilang. Yang [letters] menggerakkan teks huruf demi huruf, dan yang [aims] bisa dipilih arahnya. */
@Serializable
enum class MotionType(val aims: Boolean = false, val letters: Boolean = false, val flow: Curve = Curve.EaseOut) {
    @SerialName("fade") FADE(flow = Curve.Linear), @SerialName("slide") SLIDE(aims = true), @SerialName("drift") DRIFT(aims = true),
    @SerialName("zoomIn") ZOOM_IN, @SerialName("zoomOut") ZOOM_OUT, @SerialName("pop") POP(flow = SPRING), @SerialName("spin") SPIN, @SerialName("roll") ROLL(aims = true),
    @SerialName("flip") FLIP(aims = true), @SerialName("whip") WHIP(aims = true), @SerialName("wipe") WIPE(aims = true), @SerialName("circle") CIRCLE,
    @SerialName("blur") BLUR, @SerialName("glitch") GLITCH(flow = Curve.Linear), @SerialName("pixelate") PIXELATE(flow = Curve.Linear),
    @SerialName("typewriter") TYPEWRITER(letters = true, flow = Curve.Linear), @SerialName("words") WORDS(letters = true), @SerialName("letters") LETTERS(aims = true, letters = true),
    @SerialName("letterPop") LETTER_POP(letters = true, flow = SPRING), @SerialName("letterSpin") LETTER_SPIN(letters = true), @SerialName("spread") SPREAD(letters = true),
}

/** Satu animasi di awal atau akhir klip. [direction] adalah arah geraknya, dan [curve] yang null berarti bawaan jenisnya. */
@Serializable
data class Motion(val type: MotionType, val duration: Long = SECOND / 2, val curve: Curve? = null, val direction: Direction = Direction.UP)

/** Cepat lambatnya dari awal sampai akhir gerakan. Saat keluar, bawaannya dibalik supaya gerakannya dipercepat ke luar. */
fun Motion.flow(leaving: Boolean): Curve = curve ?: type.flow.let { if (leaving && it is Curve.Bezier) Curve.Bezier(1 - it.x2, 1 - it.y2, 1 - it.x1, 1 - it.y1) else it }

/** Animasi teks yang sedang berjalan. [time] bergerak dari 0 sampai 1, dan [leaving] berarti teksnya sedang menghilang. */
data class Letters(val type: MotionType, val time: Float, val flow: Curve, val direction: Direction, val leaving: Boolean) {
    /** Seberapa jauh bagian ke-[i] dari [n] masih dari tempatnya: 0 berarti sudah di tempat, dan 1 berarti belum terlihat. */
    fun away(i: Int, n: Int): Float {
        if (type == MotionType.TYPEWRITER) {
            val shown = (if (leaving) 1 - flow.at(time.toDouble()) else flow.at(time.toDouble())) * n
            return if (i < shown) 0f else 1f
        }
        // Setiap bagian bergerak selama 40% waktunya, dan mulainya bergantian. Yang menyebar bergerak bersamaan.
        val own = if (type == MotionType.SPREAD || n < 2) time.toDouble() else ((time - i.toDouble() / (n - 1) * 0.6) / 0.4).coerceIn(0.0, 1.0)
        return flow.at(own).toFloat().let { if (leaving) it else 1 - it }
    }
}

/**
 * Menambahkan animasi awal dan akhir klipnya. Di sisi yang punya transisi, animasinya tidak dipakai:
 * [before] dan [after] adalah panjang transisi di dalam klip ini.
 */
internal fun DrawItem.animated(length: Long, before: Long, after: Long): DrawItem {
    val start = layer.animIn?.takeIf { before == 0L }
    val end = layer.animOut?.takeIf { after == 0L }
    val first = (start?.duration ?: 0).coerceAtMost(length - after)
    val last = (end?.duration ?: 0).coerceAtMost(length - maxOf(first, before))
    return when {
        start != null && local < first -> moved(start, local.toFloat() / first, false)
        end != null && local >= length - last && last > 0 -> moved(end, (local - length + last).toFloat() / last, true)
        else -> this
    }
}

private fun DrawItem.moved(m: Motion, time: Float, leaving: Boolean): DrawItem {
    val flow = m.flow(leaving)
    if (m.type.letters) return if (layer.text == null) this else copy(letters = Letters(m.type, time, flow, m.direction, leaving))
    // Boleh melewati 0 supaya gerakannya memantul, tapi opacity dan efek tidak.
    val away = flow.at(time.toDouble()).toFloat().let { if (leaving) it else 1 - it }
    val p = away.coerceIn(0f, 1f)
    val side = if (leaving) 1 else -1
    val to = m.direction
    fun size(prop: Prop) = layer.valueAt(prop, local) * layer.valueAt(Prop.SCALE, local)
    fun DrawItem.pushed(far: Float) = copy(slide = to.x * side * far * away, rise = to.y * side * far * away)
    // Cukup jauh untuk keluar dari kanvas, juga untuk gambar yang lebih besar dari kanvas.
    val out = max(1f, 0.5f + max(size(Prop.WIDTH), size(Prop.HEIGHT)) / 2)
    val fade = alpha * (1 - p)
    // Terlihat penuh lebih cepat, supaya efeknya sendiri yang menonjol.
    val quick = alpha * ((1 - p) * 3).coerceAtMost(1f)
    return when (m.type) {
        MotionType.SLIDE -> pushed(out)
        MotionType.DRIFT -> pushed(0.12f).copy(alpha = fade)
        MotionType.ZOOM_IN -> copy(zoom = if (leaving) 1 + 1.5f * away else (1 - 0.8f * away).coerceAtLeast(0.01f), alpha = fade)
        MotionType.ZOOM_OUT -> copy(zoom = if (leaving) (1 - 0.8f * away).coerceAtLeast(0.01f) else 1 + 1.5f * away, alpha = fade)
        MotionType.POP -> copy(zoom = (1 - away).coerceAtLeast(0.01f), alpha = quick)
        MotionType.SPIN -> copy(turn = 180 * side * away, zoom = (1 - 0.6f * away).coerceAtLeast(0.01f), alpha = fade)
        MotionType.ROLL -> pushed(out).copy(turn = 180f * side * away * if (to == Direction.LEFT || to == Direction.UP) -1 else 1)
        MotionType.FLIP -> copy(tiltX = -90f * to.y * side * away, tiltY = 90f * to.x * side * away)
        MotionType.WHIP -> (out * abs(flow.slope(time.toDouble())).toFloat() * 0.15f).coerceAtMost(0.6f).let { pushed(out).copy(sweepX = to.x * it, sweepY = to.y * it) }
        MotionType.WIPE -> copy(reveal = Reveal(to.x, to.y, if (leaving) p else 1 - p, 0.06f, hide = leaving, local = true))
        MotionType.CIRCLE -> copy(reveal = Reveal(0, 0, 1 - p, 0.03f, hide = false, RevealShape.CIRCLE, local = true))
        MotionType.BLUR -> copy(effects = effects + Effect(EffectType.BLUR, p), alpha = fade)
        MotionType.GLITCH -> copy(effects = effects + Effect(EffectType.GLITCH, p), alpha = quick)
        MotionType.PIXELATE -> copy(effects = effects + Effect(EffectType.PIXELATE, p), alpha = quick)
        else -> copy(alpha = fade)
    }
}
