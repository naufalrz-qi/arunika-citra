package id.arunika.citra.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.math.abs

@Serializable
enum class Prop(val min: Float, val max: Float) {
    @SerialName("x") X(-4f, 5f), @SerialName("y") Y(-4f, 5f),
    @SerialName("width") WIDTH(0.01f, 8f), @SerialName("height") HEIGHT(0.01f, 8f), @SerialName("scale") SCALE(0f, 10f),
    @SerialName("rotation") ROTATION(-3600f, 3600f), @SerialName("opacity") OPACITY(0f, 1f), @SerialName("volume") VOLUME(0f, 2f),
    @SerialName("brightness") BRIGHTNESS(-100f, 100f), @SerialName("contrast") CONTRAST(-100f, 100f),
    @SerialName("saturation") SATURATION(-100f, 100f),
    @SerialName("temperature") TEMPERATURE(-100f, 100f), @SerialName("hue") HUE(-180f, 180f),
    @SerialName("tiltX") TILT_X(-3600f, 3600f), @SerialName("tiltY") TILT_Y(-3600f, 3600f),
}

/** Properti yang diberi keyframe bersama-sama, supaya posisi X dan Y tidak terpisah. */
enum class PropGroup(val props: List<Prop>) {
    POSITION(listOf(Prop.X, Prop.Y)),
    SIZE(listOf(Prop.SCALE, Prop.WIDTH, Prop.HEIGHT)),
    ROTATION(listOf(Prop.ROTATION)),
    TILT(listOf(Prop.TILT_X, Prop.TILT_Y)),
    OPACITY(listOf(Prop.OPACITY)),
    VOLUME(listOf(Prop.VOLUME)),
    ADJUSTMENT(listOf(Prop.BRIGHTNESS, Prop.CONTRAST, Prop.SATURATION, Prop.TEMPERATURE, Prop.HUE)),
}

val Prop.group: PropGroup get() = PropGroup.entries.first { this in it.props }

@Serializable(CurveAsJson::class)
sealed interface Curve {
    /** Nilainya ditahan sampai keyframe berikutnya. */
    data object Hold : Curve

    /** x1 dan x2 selalu 0..1. y1 dan y2 boleh keluar dari 0..1, supaya bisa memantul. */
    data class Bezier(val x1: Float, val y1: Float, val x2: Float, val y2: Float) : Curve

    companion object {
        val Linear = Bezier(0f, 0f, 1f, 1f)
        val EaseIn = Bezier(0.42f, 0f, 1f, 1f)
        val EaseOut = Bezier(0f, 0f, 0.58f, 1f)
        val EaseInOut = Bezier(0.42f, 0f, 0.58f, 1f)
    }
}

/** [time] dihitung dari awal layer. [curve] berlaku dari keyframe ini sampai keyframe berikutnya. */
@Serializable
data class Keyframe(@SerialName("property") val prop: Prop, val time: Long, val value: Float, val curve: Curve = Curve.Linear)

private fun cubic(a: Double, b: Double, c: Double, d: Double, u: Double): Double {
    val v = 1 - u
    return v * v * v * a + 3 * v * v * u * b + 3 * v * u * u * c + u * u * u * d
}

/** Mencari u saat x(u) = [x]. Bisection, karena x selalu naik dan hasilnya pasti ketemu. */
private fun Curve.Bezier.solve(x: Double): Double {
    var lo = 0.0
    var hi = 1.0
    repeat(40) {
        val mid = (lo + hi) / 2
        if (cubic(0.0, x1.toDouble(), x2.toDouble(), 1.0, mid) < x) lo = mid else hi = mid
    }
    return (lo + hi) / 2
}

fun Curve.at(fraction: Double): Double = when (this) {
    Curve.Hold -> if (fraction >= 1) 1.0 else 0.0
    is Curve.Bezier -> when {
        fraction <= 0 -> 0.0
        fraction >= 1 -> 1.0
        else -> cubic(0.0, y1.toDouble(), y2.toDouble(), 1.0, solve(fraction))
    }
}

fun Layer.base(prop: Prop): Float = when (prop) {
    Prop.X -> x
    Prop.Y -> y
    Prop.WIDTH -> width
    Prop.HEIGHT -> height
    Prop.SCALE -> scale
    Prop.ROTATION -> rotation
    Prop.OPACITY -> opacity
    Prop.VOLUME -> volume
    Prop.BRIGHTNESS -> adjustment.brightness
    Prop.CONTRAST -> adjustment.contrast
    Prop.SATURATION -> adjustment.saturation
    Prop.TEMPERATURE -> adjustment.temperature
    Prop.HUE -> adjustment.hue
    Prop.TILT_X -> tiltX
    Prop.TILT_Y -> tiltY
}

fun Layer.withBase(prop: Prop, value: Float): Layer {
    val v = value.coerceIn(prop.min, prop.max)
    return when (prop) {
        Prop.X -> copy(x = v)
        Prop.Y -> copy(y = v)
        Prop.WIDTH -> copy(width = v)
        Prop.HEIGHT -> copy(height = v)
        Prop.SCALE -> copy(scale = v)
        Prop.ROTATION -> copy(rotation = v)
        Prop.OPACITY -> copy(opacity = v)
        Prop.VOLUME -> copy(volume = v)
        Prop.BRIGHTNESS -> copy(adjustment = adjustment.copy(brightness = v))
        Prop.CONTRAST -> copy(adjustment = adjustment.copy(contrast = v))
        Prop.SATURATION -> copy(adjustment = adjustment.copy(saturation = v))
        Prop.TEMPERATURE -> copy(adjustment = adjustment.copy(temperature = v))
        Prop.HUE -> copy(adjustment = adjustment.copy(hue = v))
        Prop.TILT_X -> copy(tiltX = v)
        Prop.TILT_Y -> copy(tiltY = v)
    }
}

fun Layer.track(prop: Prop): List<Keyframe> = keyframes.filter { it.prop == prop }.sortedBy { it.time }
fun Layer.isAnimated(group: PropGroup): Boolean = keyframes.any { it.prop in group.props }
fun Layer.keyTimes(group: PropGroup): List<Long> =
    keyframes.filter { it.prop in group.props }.map { it.time }.distinct().sorted()

/** Frame tempat keyframe di [time] terlihat. Keyframe tepat di ujung layer terlihat di frame terakhirnya. */
fun Layer.keyFrame(time: Long, fps: Int): Long = floorToFrame(if (time == duration(fps)) time - 1 else time, fps)

/** Waktu keyframe yang terlihat di frame [local], atau null kalau tidak ada. */
fun Layer.keyAt(group: PropGroup, local: Long, fps: Int): Long? = keyTimes(group).lastOrNull { keyFrame(it, fps) == local }

/** Nilai pada [local] (dihitung dari awal layer). Keyframe yang tersembunyi tetap ikut dihitung. */
fun Layer.valueAt(prop: Prop, local: Long): Float {
    val ks = track(prop)
    if (ks.isEmpty()) return base(prop)
    val raw = when {
        local <= ks.first().time -> ks.first().value
        local >= ks.last().time -> ks.last().value
        else -> {
            val i = ks.indexOfLast { it.time <= local }
            val a = ks[i]
            val b = ks[i + 1]
            val f = a.curve.at((local - a.time).toDouble() / (b.time - a.time))
            (a.value + (b.value - a.value) * f).toFloat()
        }
    }
    return raw.coerceIn(prop.min, prop.max)
}

fun Layer.adjustmentAt(local: Long): Adjustment = adjustment.copy(
    brightness = valueAt(Prop.BRIGHTNESS, local), contrast = valueAt(Prop.CONTRAST, local),
    saturation = valueAt(Prop.SATURATION, local), temperature = valueAt(Prop.TEMPERATURE, local), hue = valueAt(Prop.HUE, local),
)

/** Volume akhir pada [local], sudah termasuk keyframe, fade in, dan fade out. */
fun Layer.gainAt(local: Long, fps: Int): Float {
    val left = duration(fps) - local
    var g = valueAt(Prop.VOLUME, local)
    if (fadeIn > 0 && local < fadeIn) g *= (local.toFloat() / fadeIn).coerceIn(0f, 1f)
    if (fadeOut > 0 && left < fadeOut) g *= (left.toFloat() / fadeOut).coerceIn(0f, 1f)
    return g
}

private fun Layer.putKey(k: Keyframe): Layer =
    copy(keyframes = keyframes.filterNot { it.prop == k.prop && it.time == k.time } + k)

/** Mengubah nilai di posisi playhead. Kalau propertinya punya keyframe, yang berubah keyframe di titik itu. */
fun Layer.setValue(prop: Prop, local: Long, value: Float): Layer {
    val ks = track(prop)
    if (ks.isEmpty()) return withBase(prop, value)
    val v = value.coerceIn(prop.min, prop.max)
    val curve = ks.lastOrNull { it.time <= local }?.curve ?: Curve.Linear
    return putKey(Keyframe(prop, local, v, curve))
}

fun Layer.addKey(group: PropGroup, local: Long): Layer = group.props.fold(this) { l, p ->
    val curve = l.track(p).lastOrNull { it.time <= local }?.curve ?: Curve.Linear
    l.putKey(Keyframe(p, local, valueAt(p, local), curve))
}

/** Kalau keyframe terakhir dihapus, nilainya menjadi nilai tetap supaya layer tidak meloncat. */
fun Layer.removeKey(group: PropGroup, time: Long): Layer = group.props.fold(this) { l, p ->
    val gone = l.keyframes.find { it.prop == p && it.time == time } ?: return@fold l
    val rest = l.copy(keyframes = l.keyframes - gone)
    if (rest.track(p).isEmpty()) rest.withBase(p, gone.value) else rest
}

fun Layer.moveKey(group: PropGroup, from: Long, to: Long): Layer {
    if (from == to || keyTimes(group).contains(to)) return this
    return copy(keyframes = keyframes.map { if (it.prop in group.props && it.time == from) it.copy(time = to) else it })
}

fun Layer.setCurve(group: PropGroup, time: Long, curve: Curve): Layer =
    copy(keyframes = keyframes.map { if (it.prop in group.props && it.time == time) it.copy(curve = curve) else it })

fun Layer.clearKeys(group: PropGroup): Layer = copy(keyframes = keyframes.filterNot { it.prop in group.props })

internal fun Layer.shiftKeys(delta: Long): Layer =
    if (delta == 0L) this else copy(keyframes = keyframes.map { it.copy(time = it.time + delta) })

/** Kecepatan di [x]. Kurva lurus selalu 1. */
internal fun Curve.slope(x: Double): Double {
    val from = (x - 0.01).coerceAtLeast(0.0)
    val to = (x + 0.01).coerceAtMost(1.0)
    return (at(to) - at(from)) / (to - from)
}

private data class P(val x: Double, val y: Double)
private fun mix(a: P, b: P, u: Double) = P(a.x + (b.x - a.x) * u, a.y + (b.y - a.y) * u)

/** Satu potongan kurva dalam koordinat kurva asal. */
private class Piece(val a: P, val b: P, val c: P, val d: P) {
    fun split(u: Double): Pair<Piece, Piece> {
        val ab = mix(a, b, u); val bc = mix(b, c, u); val cd = mix(c, d, u)
        val abc = mix(ab, bc, u); val bcd = mix(bc, cd, u)
        val m = mix(abc, bcd, u)
        return Piece(a, ab, abc, m) to Piece(m, bcd, cd, d)
    }

    /**
     * Ujung yang nilainya sama tidak bisa mewakili gerakan memantul, karena selisih nilainya nol.
     * Potongan seperti itu dibelah lagi di titik terjauhnya.
     */
    fun representable(): List<Piece> {
        if (abs(d.y - a.y) > 1e-4) return listOf(this)
        val peak = (1..63).map { it / 64.0 }.maxBy { abs(cubic(a.y, b.y, c.y, d.y, it) - a.y) }
        if (abs(cubic(a.y, b.y, c.y, d.y, peak) - a.y) < 1e-4) return listOf(this)
        return split(peak).toList()
    }

    fun curve(): Curve {
        val w = d.x - a.x
        val h = d.y - a.y
        if (w <= 1e-9 || abs(h) < 1e-9) return Curve.Linear
        return Curve.Bezier(
            ((b.x - a.x) / w).coerceIn(0.0, 1.0).toFloat(), ((b.y - a.y) / h).toFloat(),
            ((c.x - a.x) / w).coerceIn(0.0, 1.0).toFloat(), ((c.y - a.y) / h).toFloat(),
        )
    }
}

/** Membelah semua gerakan di [cut]. Waktu di hasil kedua dihitung dari awal layer kedua. */
internal fun Layer.splitKeys(cut: Long): Pair<List<Keyframe>, List<Keyframe>> {
    val left = mutableListOf<Keyframe>()
    val right = mutableListOf<Keyframe>()
    for (prop in Prop.entries) {
        val ks = track(prop)
        if (ks.isEmpty()) continue
        val before = ks.filter { it.time < cut }
        val after = ks.filter { it.time > cut }
        val exact = ks.find { it.time == cut }
        val a = before.lastOrNull()
        val b = after.firstOrNull()
        val v = exact?.value ?: valueAt(prop, cut)
        val bezier = a?.curve as? Curve.Bezier
        if (exact != null || a == null || b == null || bezier == null) {
            left += before + Keyframe(prop, cut, v)
            right += listOf(Keyframe(prop, 0, v, exact?.curve ?: a?.curve?.takeIf { b != null } ?: Curve.Linear)) +
                after.map { it.copy(time = it.time - cut) }
            continue
        }
        val span = (b.time - a.time).toDouble()
        val whole = Piece(P(0.0, 0.0), P(bezier.x1.toDouble(), bezier.y1.toDouble()), P(bezier.x2.toDouble(), bezier.y2.toDouble()), P(1.0, 1.0))
        val (p1, p2) = whole.split(bezier.solve((cut - a.time) / span))
        // Sengaja tidak dibatasi ke rentang properti, supaya kurva yang memantul tetap sama bentuknya.
        val mid = (a.value + (b.value - a.value) * p1.d.y).toFloat()
        fun keys(pieces: List<Piece>, offset: Long) = pieces.map {
            Keyframe(prop, a.time + Math.round(it.a.x * span) - offset, (a.value + (b.value - a.value) * it.a.y).toFloat(), it.curve())
        }
        val l = keys(p1.representable(), 0)
        val r = keys(p2.representable(), cut)
        left += before.dropLast(1) + l.first().copy(time = a.time, value = a.value) + l.drop(1) + Keyframe(prop, cut, mid)
        right += listOf(r.first().copy(time = 0, value = mid)) + r.drop(1) + after.map { it.copy(time = it.time - cut) }
    }
    return left to right
}
