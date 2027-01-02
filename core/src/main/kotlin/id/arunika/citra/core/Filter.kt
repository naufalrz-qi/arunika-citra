package id.arunika.citra.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Filter warna siap pakai. [shadow] dan [light] menambah merah, hijau, dan biru di bagian gelap dan di bagian terang,
 * dan [fade] mengangkat hitamnya menjadi abu-abu. Semuanya bisa ditulis sebagai satu matriks, jadi tidak memberatkan GPU.
 */
@Serializable
enum class Filter(
    val saturation: Float = 1f, val contrast: Float = 1f, val brightness: Float = 0f, val fade: Float = 0f,
    val shadow: Triple<Float, Float, Float> = Triple(0f, 0f, 0f), val light: Triple<Float, Float, Float> = Triple(0f, 0f, 0f),
) {
    @SerialName("vivid") VIVID(1.4f, 1.08f),
    @SerialName("bright") BRIGHT(1.08f, 0.95f, 0.07f),
    @SerialName("warm") WARM(1.05f, shadow = Triple(0.03f, 0f, -0.03f), light = Triple(0.08f, 0.03f, -0.1f)),
    @SerialName("golden") GOLDEN(1.15f, 1.05f, shadow = Triple(0.06f, 0.01f, -0.05f), light = Triple(0.14f, 0.07f, -0.14f)),
    @SerialName("cool") COOL(1f, 1.03f, shadow = Triple(-0.03f, 0f, 0.05f), light = Triple(-0.08f, 0f, 0.07f)),
    @SerialName("fresh") FRESH(1.15f, 1f, 0.03f, shadow = Triple(-0.02f, 0.03f, 0.03f), light = Triple(-0.05f, 0.05f, 0.01f)),
    @SerialName("rose") ROSE(1.02f, 0.98f, 0.02f, shadow = Triple(0.05f, -0.01f, 0.05f), light = Triple(0.09f, -0.02f, 0.03f)),
    @SerialName("cinema") CINEMA(1.05f, 1.15f, -0.01f, shadow = Triple(-0.09f, 0.02f, 0.08f), light = Triple(0.1f, 0.03f, -0.09f)),
    @SerialName("moody") MOODY(0.65f, 1.15f, -0.06f, 0.03f, Triple(-0.02f, 0.01f, 0.05f), Triple(0.03f, 0.01f, -0.02f)),
    @SerialName("forest") FOREST(0.85f, 1.08f, -0.03f, 0.03f, Triple(-0.04f, 0.04f, 0f), Triple(0.04f, 0.04f, -0.07f)),
    @SerialName("night") NIGHT(0.7f, 1.1f, -0.1f, shadow = Triple(-0.05f, -0.01f, 0.12f), light = Triple(-0.1f, -0.03f, 0.08f)),
    @SerialName("neon") NEON(1.35f, 1.15f, -0.02f, shadow = Triple(0.1f, -0.08f, 0.2f), light = Triple(-0.06f, 0.02f, 0.1f)),
    @SerialName("vintage") VINTAGE(0.75f, 0.95f, 0f, 0.1f, Triple(0.05f, 0f, 0.03f), Triple(0.07f, 0.03f, -0.12f)),
    @SerialName("faded") FADED(0.7f, 0.85f, 0.02f, 0.12f, Triple(0f, 0.01f, 0.03f)),
    @SerialName("polaroid") POLAROID(0.9f, 1.05f, 0.04f, 0.06f, Triple(0f, 0.02f, 0.06f), Triple(0.06f, 0.04f, -0.08f)),
    @SerialName("sepia") SEPIA(0f, 1f, 0f, 0.05f, Triple(0.07f, 0.01f, -0.07f), Triple(0.1f, 0.02f, -0.16f)),
    @SerialName("mono") MONO(0f, 1.08f),
    @SerialName("noir") NOIR(0f, 1.5f, -0.05f);

    /** Matriks 3 x 4 per baris untuk warna 0 sampai 1. Kolom terakhirnya ditambahkan. */
    fun matrix(amount: Float): FloatArray {
        val luma = floatArrayOf(0.213f, 0.715f, 0.072f)
        val low = floatArrayOf(shadow.first, shadow.second, shadow.third)
        val high = floatArrayOf(light.first, light.second, light.third)
        val k = contrast * (1 - fade)
        return FloatArray(12) { i ->
            val row = i / 4
            val same = if (row == i % 4) 1f else 0f
            val full = if (i % 4 == 3) (low[row] - 0.5f) * k + (0.5f + brightness) * (1 - fade) + fade
            else k * (saturation * same + luma[i % 4] * (1 - saturation + high[row] - low[row]))
            (if (i % 4 == 3) 0f else same).let { it + (full - it) * amount }
        }
    }
}
