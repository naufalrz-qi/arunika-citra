package id.arunika.citra.core

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import java.time.format.DateTimeParseException

/*
 * Isi project.json. Proyek pengguna tersimpan dalam bentuk ini, jadi nama yang sudah ada tidak boleh diganti.
 * Menambah atau mengubah isinya berarti menaikkan SCHEMA_VERSION, dan versi lama tetap harus bisa dibuka.
 */

const val SCHEMA_VERSION = 4

/** Proyek ini ditulis oleh aplikasi yang lebih baru. Filenya tidak boleh diubah. */
class NewerFormat(val projectName: String?) : Exception("Newer project format")

/** Nilai bawaan ikut ditulis. Kalau tidak, proyek lama berubah sendiri saat nilai bawaan di kode diganti. */
private val json = Json { encodeDefaults = true }

fun encodeProject(p: Project): String = json.encodeToString(Project.serializer(), p)

/** Melempar [NewerFormat] untuk versi yang lebih baru, dan [IllegalArgumentException] untuk isi yang rusak. */
fun decodeProject(text: String): Project {
    val tree = json.parseToJsonElement(text).jsonObject
    val version = requireNotNull(tree["schemaVersion"]) { "No schemaVersion" }.jsonPrimitive.int
    if (version > SCHEMA_VERSION) throw NewerFormat((tree["name"] as? JsonPrimitive)?.contentOrNull)
    // Isi yang belum ada di versi lama memakai nilai bawaannya, dan proyeknya disimpan lagi sebagai versi sekarang.
    return json.decodeFromJsonElement(Project.serializer(), tree).copy(schemaVersion = SCHEMA_VERSION).also { it.requireSound() }
}

/** Bentuk JSON yang benar belum tentu bisa dibuka. Yang diperiksa hanya hal yang akan membuat aplikasi crash. */
private fun Project.requireSound() {
    require(width > 0 && height > 0 && fps in FPS_CHOICES) { "Bad canvas: $width x $height, $fps fps" }
    fun walk(id: String, depth: Int) {
        require(depth <= MAX_DEPTH) { "Compositions nest too deep at $id" }
        for (l in requireNotNull(findComposition(id)) { "No composition $id" }.all) {
            require(l.speedPercent in 25..400) { "Bad speed in ${l.id}" }
            require(l.type != LayerType.COMPOSITION || l.compositionId != null) { "Empty composition layer ${l.id}" }
            l.compositionId?.let { walk(it, depth + 1) }
        }
    }
    walk(rootCompositionId, 0)
    for (c in compositions) walk(c.id, 0)
}

/** Warna ditulis #RRGGBB, atau #AARRGGBB kalau tembus pandang. */
typealias Argb = @Serializable(ColorAsHex::class) Long

/** Waktu dalam milidetik, ditulis sebagai tanggal UTC. */
typealias UtcMillis = @Serializable(MillisAsUtc::class) Long

internal object ColorAsHex : KSerializer<Long> {
    override val descriptor = PrimitiveSerialDescriptor("id.arunika.citra.Color", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: Long) =
        encoder.encodeString("#" + "%08X".format(value and 0xFFFFFFFF).let { if (it.startsWith("FF")) it.drop(2) else it })

    override fun deserialize(decoder: Decoder): Long {
        val hex = decoder.decodeString().removePrefix("#")
        require(hex.length == 6 || hex.length == 8) { "Bad color: $hex" }
        return hex.padStart(8, 'F').toLong(16)
    }
}

internal object MillisAsUtc : KSerializer<Long> {
    override val descriptor = PrimitiveSerialDescriptor("id.arunika.citra.Utc", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: Long) = encoder.encodeString(Instant.ofEpochMilli(value).toString())
    override fun deserialize(decoder: Decoder): Long = decoder.decodeString().let {
        try { Instant.parse(it).toEpochMilli() } catch (e: DateTimeParseException) { throw IllegalArgumentException("Bad time: $it", e) }
    }
}

/** Kurva ditulis [x1, y1, x2, y2], dan Hold ditulis "hold". */
internal object CurveAsJson : KSerializer<Curve> {
    override val descriptor = SerialDescriptor("id.arunika.citra.Curve", JsonElement.serializer().descriptor)
    override fun serialize(encoder: Encoder, value: Curve) = (encoder as JsonEncoder).encodeJsonElement(
        when (value) {
            Curve.Hold -> JsonPrimitive("hold")
            is Curve.Bezier -> JsonArray(listOf(value.x1, value.y1, value.x2, value.y2).map { JsonPrimitive(it) })
        },
    )

    override fun deserialize(decoder: Decoder): Curve {
        val e = (decoder as JsonDecoder).decodeJsonElement()
        if (e == JsonPrimitive("hold")) return Curve.Hold
        require(e is JsonArray && e.size == 4) { "Bad curve: $e" }
        val (x1, y1, x2, y2) = e.map { it.jsonPrimitive.float }
        return Curve.Bezier(x1, y1, x2, y2)
    }
}
