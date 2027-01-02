package id.arunika.citra.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.UUID

/** 1 detik. Habis dibagi 24, 25, 30, dan 60 fps, jadi batas frame selalu bilangan bulat. */
const val SECOND = 705_600_000L

val FPS_CHOICES = listOf(24, 25, 30, 60)

fun frameTicks(fps: Int): Long = SECOND / fps
fun roundToFrame(t: Long, fps: Int): Long = frameTicks(fps).let { f -> Math.floorDiv(t + f / 2, f) * f }
fun floorToFrame(t: Long, fps: Int): Long = frameTicks(fps).let { f -> Math.floorDiv(t, f) * f }
/** Android menghitung waktu media dalam mikrodetik. */
fun fromMicros(us: Long): Long = us * 7056 / 10
fun toMicros(t: Long): Long = t * 10 / 7056
fun seconds(s: Double): Long = Math.round(s * SECOND)
fun newId(): String = UUID.randomUUID().toString().take(8)

@Serializable
enum class MediaType { @SerialName("video") VIDEO, @SerialName("image") IMAGE, @SerialName("audio") AUDIO }

@Serializable
data class Media(
    val id: String,
    val type: MediaType,
    val name: String,
    val uri: String,
    /** 0 untuk gambar, karena boleh dipanjangkan bebas. */
    val duration: Long = 0,
    val width: Int = 0,
    val height: Int = 0,
    val hasAudio: Boolean = false,
    val missing: Boolean = false,
    /** Waktu ketukan di dalam file. Null berarti belum pernah dicari, dan kosong berarti tidak ada yang jelas. */
    val beats: List<Long>? = null,
    /** Waktu frame pertama setiap scene baru di dalam file. Null berarti belum pernah dicari. */
    val scenes: List<Long>? = null,
    /** Null berarti belum pernah didengarkan. */
    val lyrics: Lyrics? = null,
)

@Serializable
data class FontFile(
    val id: String,
    val name: String,
    /** Relatif terhadap folder proyek, jadi tetap benar saat proyeknya diduplikat atau dipindah. */
    val path: String,
)

@Serializable
data class Project(
    val id: String,
    val name: String,
    val width: Int,
    val height: Int,
    val fps: Int,
    val rootCompositionId: String,
    val compositions: List<Composition>,
    val media: List<Media> = emptyList(),
    val fonts: List<FontFile> = emptyList(),
    val layersFollowClips: Boolean = true,
    val schemaVersion: Int = SCHEMA_VERSION,
    val createdAt: UtcMillis = 0,
    val updatedAt: UtcMillis = 0,
) {
    val frame: Long get() = frameTicks(fps)
    val root: Composition get() = composition(rootCompositionId)
    val duration: Long get() = durationOf(root)
    fun composition(id: String): Composition = compositions.first { it.id == id }
    fun findComposition(id: String): Composition? = compositions.find { it.id == id }
    fun media(id: String?): Media? = media.find { it.id == id }

    /** Media hilang yang benar-benar dipakai di timeline. Export ditahan selama daftar ini berisi. */
    fun missingMedia(): List<Media> = usedMedia().filter { it.missing }

    fun usedMedia(): List<Media> {
        // Composition yang sudah tidak dipasang di mana pun tetap tersimpan, tetapi isinya tidak ikut diexport.
        fun used(c: Composition): List<String> = c.all.flatMap { l -> listOfNotNull(l.mediaId) + (l.compositionId?.let { used(composition(it)) } ?: emptyList()) }
        val ids = used(root).toSet()
        return media.filter { it.id in ids }
    }

    /** Musik, termasuk composition yang isinya hanya musik. */
    fun isAudio(l: Layer): Boolean =
        l.type == LayerType.AUDIO || l.compositionId?.let { composition(it).all }?.let { inner -> inner.isNotEmpty() && inner.all { isAudio(it) } } == true

    /** Mengikuti akhir elemen visual terakhir. Musik yang lebih panjang terpotong di titik itu. */
    fun durationOf(c: Composition): Long {
        val visual = c.layers.filter { it.type != LayerType.ADJUSTMENT && !isAudio(it) }
        val counted = if (c.mainTrack.isEmpty() && visual.isEmpty()) c.layers else visual
        return maxOf(c.mainEnd(fps), counted.maxOfOrNull { it.start + it.duration(fps) } ?: 0)
    }
}

@Serializable
data class Composition(
    val id: String,
    val name: String,
    /** Klip track utama, berurutan. Waktu mulainya dihitung, jadi celah tidak mungkin terjadi. */
    val mainTrack: List<Layer> = emptyList(),
    /** Layer bebas dari yang paling bawah ke yang paling atas. */
    val layers: List<Layer> = emptyList(),
    val transitions: List<Transition> = emptyList(),
    val markers: List<Marker> = emptyList(),
) {
    val all: List<Layer> get() = mainTrack + layers
    /** Baris layer bebas dari yang paling bawah. Isi setiap baris berurutan menurut waktu dan tidak bertumpuk. */
    val rows: List<List<Layer>> get() = layers.groupBy { it.rowId }.values.toList()
    fun find(id: String?): Layer? = mainTrack.find { it.id == id } ?: layers.find { it.id == id }
    fun isMain(id: String): Boolean = mainTrack.any { it.id == id }

    fun startOf(id: String, fps: Int): Long {
        var t = 0L
        for (c in mainTrack) { if (c.id == id) return t; t += c.duration(fps) }
        return layers.first { it.id == id }.start
    }

    fun endOf(id: String, fps: Int): Long = startOf(id, fps) + find(id)!!.duration(fps)
    fun mainEnd(fps: Int): Long = mainTrack.sumOf { it.duration(fps) }

    /** Klip yang langsung menyambung setelah [id], di track utama atau di baris layer yang sama. Hanya pasangan ini yang bisa diberi transisi. */
    fun next(id: String, fps: Int): Layer? {
        val i = mainTrack.indexOfFirst { it.id == id }
        if (i >= 0) return mainTrack.getOrNull(i + 1)
        val l = layers.find { it.id == id && it.canBlend } ?: return null
        return layers.find { it.rowId == l.rowId && it.start == l.start + l.duration(fps) && it.canBlend }
    }

    fun mapLayers(f: (Layer) -> Layer): Composition = copy(mainTrack = mainTrack.map(f), layers = layers.map(f))
}

@Serializable
enum class LayerType {
    @SerialName("video") VIDEO, @SerialName("image") IMAGE, @SerialName("audio") AUDIO,
    @SerialName("text") TEXT, @SerialName("shape") SHAPE, @SerialName("line") LINE,
    @SerialName("adjustment") ADJUSTMENT, @SerialName("composition") COMPOSITION,
}

/**
 * Satu elemen di timeline. Panjangnya selalu berasal dari potongan sumber dan kecepatan.
 * Untuk teks, shape, gambar, dan adjustment, "sumber" tidak terbatas dan kecepatannya tetap 100.
 */
@Serializable
data class Layer(
    val id: String,
    val type: LayerType,
    val name: String,
    val sourceOut: Long,
    val sourceIn: Long = 0,
    val speedPercent: Int = 100,
    val start: Long = 0,
    val anchorClipId: String? = null,
    val mediaId: String? = null,
    val compositionId: String? = null,
    // Posisi dan ukuran relatif terhadap kanvas: 0,5 berarti tengah, 1 berarti selebar kanvas.
    val x: Float = 0.5f,
    val y: Float = 0.5f,
    val width: Float = 1f,
    val height: Float = 1f,
    val scale: Float = 1f,
    val rotation: Float = 0f,
    val opacity: Float = 1f,
    val volume: Float = 1f,
    val fadeIn: Long = 0,
    val fadeOut: Long = 0,
    val hidden: Boolean = false,
    val locked: Boolean = false,
    val adjustment: Adjustment = Adjustment(),
    val mask: Mask? = null,
    val chromaKey: ChromaKey? = null,
    val text: TextStyle? = null,
    val shape: ShapeStyle? = null,
    val keyframes: List<Keyframe> = emptyList(),
    /** Nama baris di timeline. Layer bebas yang namanya sama ada di satu baris, dan yang kosong punya baris sendiri. */
    val row: String = "",
    /** Paling banyak satu dari setiap jenis. */
    val effects: List<Effect> = emptyList(),
    /** Setiap berapa setengah ketukan diberi tanda: 2 berarti setiap ketukan, dan 0 berarti tidak ditandai. */
    val beatStep: Int = 0,
    /** Tanda pertama, dalam setengah ketukan dari ketukan pertama. */
    val beatShift: Int = 0,
    /** Pergantian scene di klip video ini diberi tanda. */
    val sceneMarks: Boolean = false,
    /** Awal setiap baris lirik di klip suara ini diberi tanda. */
    val lyricMarks: Boolean = false,
    /** Teks ini dibuat dari lirik klip suara dengan id ini. */
    val captionOf: String? = null,
    /** Miring 3D dalam derajat: [tiltX] memiringkan atas dan bawah, [tiltY] memiringkan kiri dan kanan. */
    val tiltX: Float = 0f,
    val tiltY: Float = 0f,
    /** Geseran x dan y setiap sudut, dalam bagian dari ukuran layernya: kiri atas, kanan atas, kiri bawah, kanan bawah. Kosong berarti tidak digeser. */
    val corners: List<Float> = emptyList(),
    /** Cara klip ini muncul dan menghilang. */
    val animIn: Motion? = null,
    val animOut: Motion? = null,
    val smooth: Smooth = Smooth.OFF,
) {
    val rowId: String get() = row.ifEmpty { id }

    /** Durasi di timeline = potongan sumber dibagi kecepatan, dibulatkan ke frame, minimal 1 frame. */
    fun duration(fps: Int): Long =
        roundToFrame((sourceOut - sourceIn) * 100 / speedPercent, fps).coerceAtLeast(frameTicks(fps))

    fun sourceAt(local: Long): Long = sourceIn + local * speedPercent / 100
    val isVisual: Boolean get() = type != LayerType.AUDIO
    val canBlend: Boolean get() = isVisual && type != LayerType.ADJUSTMENT
    val hasSpeed: Boolean get() = type == LayerType.VIDEO || type == LayerType.AUDIO || type == LayerType.COMPOSITION
}

/** Cara mengisi gambar di antara dua frame video: dicampur, atau dihitung dari arah gerak isinya. */
@Serializable
enum class Smooth { @SerialName("off") OFF, @SerialName("blend") BLEND, @SerialName("flow") FLOW }

/** Jumlah beserta bendanya, misalnya "1 clip" dan "2 clips". */
fun count(n: Int, what: String): String = if (n == 1) "1 $what" else "$n ${what}s"

@Serializable
data class Adjustment(
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f,
    val temperature: Float = 0f,
    /** Memutar semua warna di roda warna, dalam derajat. */
    val hue: Float = 0f,
    /** HSL per kelompok warna. Berlaku sepanjang layer dan tidak ikut keyframe. */
    val bands: Map<ColorBand, BandShift> = emptyMap(),
    /** Filter dipasang setelah semua pengaturan di atas, sekuat [filterAmount] dari 0 sampai 1. Tidak ikut keyframe. */
    val filter: Filter? = null,
    val filterAmount: Float = 1f,
) {
    val isNeutral: Boolean get() = this == Adjustment(filterAmount = filterAmount)
    val shiftsColor: Boolean get() = hue != 0f || bands.isNotEmpty()

    /** Kelompok yang kembali ke nol dibuang, supaya adjustment-nya kembali netral. */
    fun withBand(band: ColorBand, shift: BandShift): Adjustment =
        copy(bands = if (shift == BandShift()) bands - band else bands + (band to shift))
}

@Serializable
enum class MaskShape { @SerialName("rect") RECT, @SerialName("ellipse") ELLIPSE, @SerialName("split") SPLIT, @SerialName("layer") LAYER }

/** Posisi dan ukuran mask bentuk dasar relatif terhadap layernya, jadi ikut bergerak bersama layer. */
@Serializable
data class Mask(
    val shape: MaskShape,
    val sourceLayerId: String? = null,
    val feather: Float = 0f,
    val inverted: Boolean = false,
    val x: Float = 0.5f,
    val y: Float = 0.5f,
    val width: Float = 0.6f,
    val height: Float = 0.6f,
    val rotation: Float = 0f,
)

@Serializable
data class ChromaKey(val color: Argb = 0xFF00B140, val tolerance: Float = 0.35f, val softness: Float = 0.1f)

@Serializable
enum class TextAlign { @SerialName("left") LEFT, @SerialName("center") CENTER, @SerialName("right") RIGHT }

@Serializable
data class TextStyle(
    val text: String,
    val font: String = "sans",
    /** Tinggi huruf relatif terhadap tinggi kanvas. */
    val size: Float = 0.06f,
    val color: Argb = 0xFFFFFFFF,
    val align: TextAlign = TextAlign.CENTER,
    val strokeWidth: Float = 0f,
    val strokeColor: Argb = 0xFF000000,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    /** Jarak tambahan antar huruf, dalam bagian dari tinggi huruf. */
    val spacing: Float = 0f,
    /** Lebar bayangan yang memudar, 0 sampai 1. Yang [shadowShift]-nya 0 terlihat sebagai cahaya di sekeliling huruf. */
    val shadow: Float = 0f,
    val shadowShift: Float = 0.3f,
    val shadowColor: Argb = 0xFF000000,
    /** Kotak di belakang setiap baris. */
    val background: Argb? = null,
)

@Serializable
enum class ShapeKind { @SerialName("rect") RECT, @SerialName("ellipse") ELLIPSE, @SerialName("triangle") TRIANGLE, @SerialName("line") LINE }

@Serializable
data class ShapeStyle(
    val kind: ShapeKind,
    val fill: Argb? = 0xFFF7D070,
    val strokeColor: Argb = 0xFFFFFFFF,
    /** Tebal garis relatif terhadap lebar kanvas. */
    val strokeWidth: Float = 0f,
)

@Serializable
enum class EffectType {
    @SerialName("shake") SHAKE, @SerialName("chromatic") CHROMATIC, @SerialName("glitch") GLITCH, @SerialName("film") FILM, @SerialName("vhs") VHS,
    @SerialName("zoomBlur") ZOOM_BLUR, @SerialName("pixelate") PIXELATE, @SerialName("grain") GRAIN, @SerialName("vignette") VIGNETTE,
    @SerialName("blur") BLUR, @SerialName("glow") GLOW, @SerialName("light") LIGHT, @SerialName("flash") FLASH, @SerialName("pulse") PULSE,
    @SerialName("wave") WAVE, @SerialName("swirl") SWIRL, @SerialName("fisheye") FISHEYE, @SerialName("mirror") MIRROR, @SerialName("tile") TILE,
    @SerialName("kaleidoscope") KALEIDOSCOPE, @SerialName("crt") CRT, @SerialName("halftone") HALFTONE, @SerialName("poster") POSTER,
    @SerialName("sketch") SKETCH, @SerialName("negative") NEGATIVE,
    /** Auto HD: bintik dibersihkan, lalu garis tepinya dipertajam. */
    @SerialName("hd") HD,
}

/** [amount] berkisar 0 sampai 1. [speed] hanya berpengaruh di efek yang bergerak. */
@Serializable
data class Effect(val type: EffectType, val amount: Float = 0.5f, val speed: Float = 1f)

/** Arah gerak transisi. */
@Serializable
enum class Direction(val x: Int, val y: Int) {
    @SerialName("left") LEFT(-1, 0), @SerialName("right") RIGHT(1, 0), @SerialName("up") UP(0, -1), @SerialName("down") DOWN(0, 1),
}

/**
 * Yang punya [effect] memotong di tengah, dan efeknya memuncak tepat di potongan itu. Yang [moves] menggerakkan kedua klip
 * bersama seperti satu kamera, jadi bisa diberi motion blur. Yang [aims] bisa dipilih arahnya. Yang punya [reveal] membuka
 * klip kedua sedikit demi sedikit dengan bentuk itu.
 */
@Serializable
enum class TransitionType(val effect: EffectType? = null, val moves: Boolean = false, val aims: Boolean = false, val reveal: RevealShape? = null) {
    @SerialName("crossfade") CROSSFADE, @SerialName("fadeBlack") FADE_BLACK, @SerialName("slide") SLIDE(aims = true),
    @SerialName("zoomIn") ZOOM_IN(moves = true), @SerialName("zoomOut") ZOOM_OUT(moves = true),
    @SerialName("shake") SHAKE(EffectType.SHAKE), @SerialName("chromatic") CHROMATIC(EffectType.CHROMATIC),
    @SerialName("glitch") GLITCH(EffectType.GLITCH), @SerialName("film") FILM(EffectType.FILM),
    @SerialName("fadeWhite") FADE_WHITE, @SerialName("wipe") WIPE(aims = true, reveal = RevealShape.LINE), @SerialName("circle") CIRCLE(reveal = RevealShape.CIRCLE),
    @SerialName("whip") WHIP(moves = true, aims = true), @SerialName("spin") SPIN(moves = true),
    @SerialName("vhs") VHS(EffectType.VHS), @SerialName("pixelate") PIXELATE(EffectType.PIXELATE), @SerialName("zoomBlur") ZOOM_BLUR(EffectType.ZOOM_BLUR),
    @SerialName("grain") GRAIN(reveal = RevealShape.GRAIN), @SerialName("blocks") BLOCKS(reveal = RevealShape.BLOCKS), @SerialName("diamond") DIAMOND(reveal = RevealShape.DIAMOND),
    @SerialName("doors") DOORS(aims = true, reveal = RevealShape.DOORS), @SerialName("blinds") BLINDS(aims = true, reveal = RevealShape.BLINDS), @SerialName("clock") CLOCK(reveal = RevealShape.CLOCK),
    @SerialName("cover") COVER(aims = true), @SerialName("uncover") UNCOVER(aims = true), @SerialName("flip") FLIP(aims = true), @SerialName("cube") CUBE(aims = true),
    @SerialName("blur") BLUR(EffectType.BLUR), @SerialName("light") LIGHT(EffectType.LIGHT), @SerialName("glow") GLOW(EffectType.GLOW),
    @SerialName("wave") WAVE(EffectType.WAVE), @SerialName("swirl") SWIRL(EffectType.SWIRL), @SerialName("kaleidoscope") KALEIDOSCOPE(EffectType.KALEIDOSCOPE);

    val is3d: Boolean get() = this == FLIP || this == CUBE
    val zooms: Boolean get() = this == ZOOM_IN || this == ZOOM_OUT
}

/** Berada tepat di tengah batas dua klip, jadi durasi total tidak berubah. */
@Serializable
data class Transition(
    val leftId: String,
    val rightId: String,
    val type: TransitionType,
    val duration: Long,
    /** Besarnya gerakan atau efek, atau lembutnya tepi wipe dan circle, 0 sampai 1. */
    val strength: Float = 0.5f,
    /** Motion blur di transisi yang bergerak, 0 sampai 1. */
    val blur: Float = 0f,
    /** Cepat lambatnya dari awal sampai akhir. Null berarti bawaan jenisnya, lihat [flow]. */
    val curve: Curve? = null,
    val direction: Direction = Direction.LEFT,
) {
    val flow: Curve get() = curve ?: if (type.moves || type.is3d) Curve.EaseInOut else Curve.Linear
}

@Serializable
data class Marker(val id: String, val time: Long, val name: String, val color: Argb = 0xFFFF5252)

/** Penolakan yang alasannya boleh langsung ditampilkan ke pengguna. */
class EditRejected(val reason: String) : Exception(reason)

/** Hasil edit yang perlu diberitahukan ke pengguna, misalnya mask yang ikut terlepas. */
data class Edit(val project: Project, val note: String? = null)
