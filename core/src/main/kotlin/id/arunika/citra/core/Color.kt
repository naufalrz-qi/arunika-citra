package id.arunika.citra.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Kelompok warna untuk HSL. [center] adalah posisinya di roda warna, dalam derajat. */
@Serializable
enum class ColorBand(val center: Float) {
    @SerialName("red") RED(0f), @SerialName("orange") ORANGE(30f), @SerialName("yellow") YELLOW(60f),
    @SerialName("green") GREEN(120f), @SerialName("aqua") AQUA(180f),
    @SerialName("blue") BLUE(240f), @SerialName("purple") PURPLE(270f), @SerialName("magenta") MAGENTA(300f)
}

/** Perubahan satu kelompok warna, masing-masing -100 sampai 100. Saturation -100 menghilangkan warnanya. */
@Serializable
data class BandShift(val hue: Float = 0f, val saturation: Float = 0f, val lightness: Float = 0f)

private val BANDS = ColorBand.entries
private val NONE = BandShift()

/** Pergeseran terjauh saat hue sebuah kelompok digeser sampai 100, dalam derajat. */
private const val HUE_REACH = 60f

/**
 * Menerapkan hue dan HSL ke satu warna ARGB. Nilai lain di [Adjustment] tidak dihitung di sini.
 * Warna di antara dua kelompok mendapat campuran keduanya, supaya gradasi tidak patah.
 */
fun Adjustment.shiftColor(argb: Int): Int {
    val r = (argb shr 16 and 255) / 255f
    val g = (argb shr 8 and 255) / 255f
    val b = (argb and 255) / 255f
    val top = max(r, max(g, b))
    val low = min(r, min(g, b))
    val chroma = top - low
    if (chroma == 0f) return argb // Hitam, putih, dan abu-abu tidak punya hue.
    val sector = when (top) { r -> (g - b) / chroma; g -> (b - r) / chroma + 2; else -> (r - g) / chroma + 4 }
    val hue = (sector * 60 + 360) % 360
    val light = (top + low) / 2

    val i = BANDS.indexOfLast { it.center <= hue }
    val next = BANDS[(i + 1) % BANDS.size]
    val end = if (next.center == 0f) 360f else next.center
    // Seperempat jarak terdekat ke pusat kelompok sepenuhnya milik kelompok itu.
    val t = (((hue - BANDS[i].center) / (end - BANDS[i].center) - 0.25f) * 2).coerceIn(0f, 1f)
    val mix = t * t * (3 - 2 * t)
    val from = bands[BANDS[i]] ?: NONE
    val to = bands[next] ?: NONE
    fun blend(a: Float, z: Float) = a + (z - a) * mix

    val h = ((hue + this.hue + blend(from.hue, to.hue) / 100 * HUE_REACH) % 360 + 360) % 360
    val s = (chroma / (1 - abs(2 * light - 1)) * (1 + blend(from.saturation, to.saturation) / 100)).coerceIn(0f, 1f)
    // Warna yang nyaris abu-abu hanya ikut sedikit, supaya bintik di area netral tidak muncul.
    val lift = blend(from.lightness, to.lightness) / 200 * min(1f, chroma * 2)
    val l = light + (if (lift > 0) 1 - light else light) * lift

    val reach = s * min(l, 1 - l)
    fun channel(n: Int): Int {
        val k = (n + h / 30) % 12
        return ((l - reach * max(-1f, min(min(k - 3, 9 - k), 1f))) * 255).roundToInt().coerceIn(0, 255)
    }
    return (argb and 0xFF000000.toInt()) or (channel(0) shl 16) or (channel(8) shl 8) or channel(4)
}

/**
 * Menerapkan [shiftColor] ke banyak piksel. Hasilnya dicatat per 4 tingkat warna saat pertama kali dipakai,
 * dan sisa kecilnya ditambahkan lagi, jadi warna yang tidak diatur tetap persis dan gradasi tetap halus.
 */
class ColorShifter(private val adjustment: Adjustment) {
    private val table = IntArray(1 shl 18) // 6 bit per kanal. Nol berarti belum dihitung.

    fun apply(pixels: IntArray) {
        for (i in pixels.indices) {
            val c = pixels[i]
            if (c ushr 24 == 0) continue
            val slot = (c shr 6 and 0x3F000) or (c shr 4 and 0xFC0) or (c shr 2 and 0x3F)
            val middle = (c and 0xFCFCFC) or 0x020202
            var to = table[slot]
            if (to == 0) { to = adjustment.shiftColor(middle or 0xFF000000.toInt()); table[slot] = to }
            val r = ((to shr 16 and 255) + (c shr 16 and 255) - (middle shr 16 and 255)).coerceIn(0, 255)
            val g = ((to shr 8 and 255) + (c shr 8 and 255) - (middle shr 8 and 255)).coerceIn(0, 255)
            val b = ((to and 255) + (c and 255) - (middle and 255)).coerceIn(0, 255)
            pixels[i] = (c and 0xFF000000.toInt()) or (r shl 16) or (g shl 8) or b
        }
    }
}

/** Jarak warna saat tolerance atau softness 100%. Dengan setelan awal, kulit dan abu-abu tetap utuh di depan layar hijau. */
const val KEY_REACH = 0.6f

/**
 * Sisa opacity sebuah warna setelah latarnya dibuang: 0 untuk yang hilang, 1 untuk yang tetap.
 * Terangnya tidak dihitung, supaya bayangan di layar hijau ikut hilang. Rumus acuan untuk fungsi keyed() di shader.
 */
fun ChromaKey.keep(argb: Int): Float {
    fun part(shift: Int) = ((argb shr shift and 255) - (color.toInt() shr shift and 255)) / 255f
    val r = part(16); val g = part(8); val b = part(0)
    val y = 0.2126f * r + 0.7152f * g + 0.0722f * b
    val far = hypot((b - y) / 1.8556f, (r - y) / 1.5748f)
    val t = ((far - tolerance * KEY_REACH) / (softness * KEY_REACH).coerceAtLeast(0.001f)).coerceIn(0f, 1f)
    return t * t * (3 - 2 * t)
}
