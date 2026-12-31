package id.arunika.citra

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import id.arunika.citra.core.*
import id.arunika.citra.render.PEAKS_PER_SECOND
import id.arunika.citra.render.clipCache
import id.arunika.citra.render.scene
import org.robolectric.RuntimeEnvironment
import java.io.File
import java.io.FileNotFoundException
import java.nio.file.Files
import kotlin.math.abs
import kotlin.math.sin

/** File kosong, karena yang diperiksa aplikasi saat membuka proyek hanya apakah filenya masih ada. */
private val sampleFolder by lazy { Files.createTempDirectory("contoh").toFile() }
private fun sampleFile(name: String) = Uri.fromFile(File(sampleFolder, name).apply { writeText(""); deleteOnExit() }).toString()

/** Klip dan musik contoh. Gambarnya dipasang lewat [sampleScenes], dan gelombang suaranya lewat [install]. */
val SAMPLE_VIDEOS = listOf(
    Media("s-pantai", MediaType.VIDEO, "Morning beach.mp4", sampleFile("pantai.mp4"), 12 * SECOND, 1080, 1920, true),
    Media("s-kota", MediaType.VIDEO, "City street.mp4", sampleFile("kota.mp4"), 18 * SECOND, 1080, 1920, true),
    Media("s-panggung", MediaType.VIDEO, "Concert.mp4", sampleFile("panggung.mp4"), 25 * SECOND, 1920, 1080, true),
    Media("s-kopi", MediaType.VIDEO, "Coffee.mp4", sampleFile("kopi.mp4"), 8 * SECOND, 1080, 1080, false),
    Media("s-hijau", MediaType.VIDEO, "Green screen.mp4", sampleFile("hijau.mp4"), 10 * SECOND, 1080, 1920, false),
)
/** Gambar contoh adalah file sungguhan, karena aplikasi membacanya lagi setiap kali proyek dibuka. */
val SAMPLE_IMAGES by lazy {
    val file = File.createTempFile("Mountain", ".png").apply { deleteOnExit() }
    file.outputStream().use { scene("contoh:gunung", 1920, 1080).asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    listOf(Media("s-gunung", MediaType.IMAGE, "Mountain.jpg", Uri.fromFile(file).toString(), 0, 1920, 1080))
}
val sampleScenes: Map<String, ImageBitmap> by lazy { SAMPLE_VIDEOS.associate { it.uri to scene("contoh:${it.id.drop(2)}", it.width / 2, it.height / 2) } }
val SAMPLE_MUSIC = listOf(
    Media("s-akustik", MediaType.AUDIO, "Morning acoustic.mp3", sampleFile("akustik.mp3"), 45 * SECOND, hasAudio = true),
    Media("s-ketukan", MediaType.AUDIO, "Drum beat.mp3", sampleFile("ketukan.mp3"), 30 * SECOND, hasAudio = true),
)

private fun key(p: Prop, s: Double, v: Float, c: Curve = Curve.EaseInOut) = Keyframe(p, seconds(s), v, c)

/** Diurutkan seperti di layar: yang terakhir diubah di atas. */
fun sampleProjects(): List<Project> = listOf(reels(), logo(), event()).mapIndexed { i, p -> p.copy(updatedAt = p.updatedAt - i * 60_000) }

/** Menaruh proyek di penyimpanan HP seolah pernah dibuat, sebelum aplikasinya dibuka. */
fun install(projects: List<Project>) {
    val phone = RuntimeEnvironment.getApplication()
    ProjectFiles(File(phone.filesDir, "projects")).let { files -> projects.forEach(files::save) }
    for (m in SAMPLE_VIDEOS + SAMPLE_MUSIC) if (m.hasAudio) File(clipCache(phone, m.uri).apply { mkdirs() }, "wave").writeBytes(sampleWave(m))
}

/** Sama seperti pemilih file: isinya datang lewat content provider milik aplikasi lain. File di [gone] sudah dihapus pemiliknya. */
class Gallery : ContentProvider() {
    override fun onCreate() = true
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
        if (uri in gone) throw FileNotFoundException("$uri") else ParcelFileDescriptor.open(File(Uri.parse(SAMPLE_IMAGES[0].uri).path!!), ParcelFileDescriptor.MODE_READ_ONLY)
    override fun getType(uri: Uri): String? = null
    override fun query(uri: Uri, a: Array<String>?, b: String?, c: Array<String>?, d: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, a: String?, b: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, a: String?, b: Array<String>?) = 0
    companion object { val gone = mutableSetOf<Uri>() }
}

/** Pola yang mirip gelombang suara, berbeda untuk setiap file. */
private fun sampleWave(m: Media) = ByteArray((m.duration * PEAKS_PER_SECOND / SECOND).toInt()) {
    val t = it.toDouble() / PEAKS_PER_SECOND
    val seed = m.id.hashCode() % 97 / 10.0
    (abs(sin(t * 7.3 + seed) * 0.6 + sin(t * 23.1 + seed * 2) * 0.4) * (0.55 + 0.45 * abs(sin(t * 1.9))) * 255).toInt().toByte()
}

private fun reels(): Project {
    val (beach, city, _, coffee) = SAMPLE_VIDEOS
    val song = SAMPLE_MUSIC[0]
    var p = newProject("Beach reel", 1080, 1920, 30)
    for (m in listOf(beach, city, coffee, song)) p = p.withMedia(m)
    val root = p.rootCompositionId
    val a = p.layerFrom(beach).copy(sourceIn = SECOND, sourceOut = 6 * SECOND)
    val b = p.layerFrom(city).copy(sourceIn = 2 * SECOND, sourceOut = 8 * SECOND, speedPercent = 150)
    val (cw, ch) = p.fitted(coffee, fill = true)
    val c = p.layerFrom(coffee).copy(sourceOut = 4 * SECOND, width = cw, height = ch)
    val title = textLayer("Beach morning", seconds(0.5), 4 * SECOND, TextStyle("", "tebal", 0.055f)).copy(
        y = 0.24f,
        keyframes = listOf(
            key(Prop.OPACITY, 0.0, 0f), key(Prop.OPACITY, 0.6, 1f),
            key(Prop.X, 0.0, 0.5f), key(Prop.X, 0.8, 0.5f),
            key(Prop.Y, 0.0, 0.32f, Curve.Bezier(0.2f, 1.5f, 0.5f, 1.1f)), key(Prop.Y, 0.8, 0.24f),
        ),
    )
    val underline = p.shapeLayer(ShapeKind.LINE, seconds(1.0), seconds(3.5)).copy(
        y = 0.285f, shape = ShapeStyle(ShapeKind.LINE, strokeColor = 0xFFF7D070, strokeWidth = 0.012f),
        keyframes = listOf(key(Prop.WIDTH, 0.0, 0.01f, Curve.EaseOut), key(Prop.WIDTH, 0.6, 0.5f), key(Prop.HEIGHT, 0.0, 0.02f), key(Prop.SCALE, 0.0, 1f)),
    )
    val warm = adjustmentLayer(5 * SECOND, 4 * SECOND).copy(name = "Warm", adjustment = Adjustment(brightness = 6f, contrast = 12f, saturation = 18f, temperature = 35f))
    val end = textLayer("Coffee first", seconds(9.6), seconds(2.8), TextStyle("", "santai", 0.04f, strokeWidth = 0.003f, strokeColor = 0xFF5F4536)).copy(y = 0.8f)
    return p.edit(root) { it.copy(mainTrack = listOf(a, b, c), layers = listOf(p.layerFrom(song).copy(fadeOut = 2 * SECOND, volume = 0.7f), warm, underline, title, end)) }
        .setTransition(root, a.id, TransitionType.CROSSFADE, SECOND)
        .putMarker(root, Marker(newId(), 5 * SECOND, "New location", 0xFFF2AE72))
        .putMarker(root, Marker(newId(), 9 * SECOND, "Ending", 0xFF9C86E0))
}

private fun logo(): Project {
    var p = newProject("Animated title", 1080, 1080, 60).withMedia(SAMPLE_VIDEOS[0])
    val root = p.rootCompositionId
    val back = p.shapeLayer(ShapeKind.RECT, 0, 5 * SECOND).copy(name = "Background", width = 1f, height = 1f, shape = ShapeStyle(ShapeKind.RECT, 0xFF2B2F5A))
    val sun = p.shapeLayer(ShapeKind.ELLIPSE, 0, 5 * SECOND).copy(
        name = "Sun", width = 0.36f, height = 0.36f,
        keyframes = listOf(key(Prop.X, 0.0, 0.5f), key(Prop.Y, 0.0, 1.2f, Curve.Bezier(0.2f, 1.3f, 0.5f, 1.05f)), key(Prop.Y, 1.4, 0.38f)),
    )
    val letters = textLayer("ARUNIKA", SECOND, 4 * SECOND, TextStyle("", "tebal", 0.16f)).copy(y = 0.72f, width = 1f)
    val video = p.layerFrom(SAMPLE_VIDEOS[0], SECOND).copy(name = "Letter fill", sourceOut = 4 * SECOND, width = 1f, height = 16f / 9, y = 0.95f, mask = Mask(MaskShape.LAYER, letters.id))
    p = p.edit(root) { it.copy(layers = listOf(back, sun, letters, video)) }
    return p.group(root, setOf(letters.id, video.id), "Video in text").first
}

private fun event(): Project {
    val stage = SAMPLE_VIDEOS[2]
    val lost = Media("s-hilang", MediaType.VIDEO, "Opening speech.mp4", "contoh:hilang", 20 * SECOND, 1920, 1080, true, missing = true)
    val hill = SAMPLE_IMAGES[0]
    val beat = SAMPLE_MUSIC[1]
    var p = newProject("Event recap", 1920, 1080, 25)
    for (m in listOf(stage, lost, hill, beat)) p = p.withMedia(m)
    val root = p.rootCompositionId
    val a = p.layerFrom(hill).copy(sourceOut = 3 * SECOND, keyframes = listOf(key(Prop.SCALE, 0.0, 1f, Curve.Linear), key(Prop.SCALE, 3.0, 1.15f), key(Prop.WIDTH, 0.0, 1f), key(Prop.HEIGHT, 0.0, 1f)))
    val b = p.layerFrom(stage).copy(sourceOut = 9 * SECOND)
    val c = p.layerFrom(lost).copy(sourceIn = 4 * SECOND, sourceOut = 14 * SECOND)
    val d = p.layerFrom(stage).copy(name = "Concert finale", sourceIn = 12 * SECOND, sourceOut = 20 * SECOND)
    val inset = p.layerFrom(stage, 5 * SECOND).copy(name = "Concert close-up", sourceIn = 14 * SECOND, sourceOut = 18 * SECOND, width = 0.32f, height = 0.32f, x = 0.8f, y = 0.24f, mask = Mask(MaskShape.ELLIPSE, width = 0.9f, height = 0.96f, feather = 0.1f))
    val caption = textLayer("Gala night 2026", seconds(0.6), seconds(2.2), TextStyle("", "ramping", 0.12f))
    return p.edit(root) { it.copy(mainTrack = listOf(a, b, c, d), layers = listOf(p.layerFrom(beat).copy(volume = 0.5f), inset, caption)) }
        .setTransition(root, a.id, TransitionType.FADE_BLACK, SECOND)
        .setTransition(root, c.id, TransitionType.SLIDE, seconds(0.6))
}
