package id.arunika.citra

import id.arunika.citra.core.*
import java.util.UUID

/** Klip, gambar, dan musik contoh. Semuanya digambar oleh aplikasi, tanpa file asli. */
val SAMPLE_VIDEOS = listOf(
    Media("s-pantai", MediaType.VIDEO, "Pantai pagi.mp4", "contoh:pantai", 12 * SECOND, 1080, 1920, true),
    Media("s-kota", MediaType.VIDEO, "Jalan kota.mp4", "contoh:kota", 18 * SECOND, 1080, 1920, true),
    Media("s-panggung", MediaType.VIDEO, "Panggung.mp4", "contoh:panggung", 25 * SECOND, 1920, 1080, true),
    Media("s-kopi", MediaType.VIDEO, "Kopi.mp4", "contoh:kopi", 8 * SECOND, 1080, 1080, false),
    Media("s-hijau", MediaType.VIDEO, "Layar hijau.mp4", "contoh:hijau", 10 * SECOND, 1080, 1920, false),
)
val SAMPLE_IMAGES = listOf(Media("s-gunung", MediaType.IMAGE, "Gunung.jpg", "contoh:gunung", 0, 1920, 1080))
val SAMPLE_MUSIC = listOf(
    Media("s-akustik", MediaType.AUDIO, "Akustik pagi.mp3", "contoh:akustik", 45 * SECOND, hasAudio = true),
    Media("s-ketukan", MediaType.AUDIO, "Ketukan.mp3", "contoh:ketukan", 30 * SECOND, hasAudio = true),
)

val DEFAULT_STILL = 3 * SECOND

fun Project.withMedia(m: Media): Project = if (media.any { it.id == m.id }) this else copy(media = media + m)

/** Ukuran relatif supaya media muat utuh di kanvas, atau memenuhi kanvas kalau [fill]. */
fun Project.fitted(m: Media, fill: Boolean = false): Pair<Float, Float> {
    if (m.width == 0 || m.height == 0) return 1f to 1f
    val kx = width.toFloat() / m.width
    val ky = height.toFloat() / m.height
    val k = if (fill) maxOf(kx, ky) else minOf(kx, ky)
    return m.width * k / width to m.height * k / height
}

fun Project.layerFrom(m: Media, start: Long = 0): Layer {
    val (w, h) = fitted(m)
    val type = when (m.type) { MediaType.VIDEO -> LayerType.VIDEO; MediaType.IMAGE -> LayerType.IMAGE; MediaType.AUDIO -> LayerType.AUDIO }
    return Layer(
        newId(), type, m.name.substringBeforeLast('.'), start = start, mediaId = m.id, width = w, height = h,
        sourceOut = if (m.duration > 0) roundToFrame(m.duration, fps) else DEFAULT_STILL,
    )
}

fun textLayer(text: String, start: Long, length: Long = DEFAULT_STILL, style: TextStyle = TextStyle(text)) =
    Layer(newId(), LayerType.TEXT, text.lineSequence().first().take(24), sourceOut = length, start = start, width = 0.9f, text = style.copy(text = text))

fun Project.shapeLayer(kind: ShapeKind, start: Long, length: Long = DEFAULT_STILL): Layer {
    val side = 0.4f
    val line = kind == ShapeKind.LINE
    return Layer(
        newId(), if (line) LayerType.LINE else LayerType.SHAPE,
        when (kind) { ShapeKind.RECT -> "Persegi"; ShapeKind.ELLIPSE -> "Elips"; ShapeKind.TRIANGLE -> "Segitiga"; ShapeKind.LINE -> "Garis" },
        sourceOut = length, start = start, width = if (line) 0.6f else side, height = if (line) 0.02f else side * width / height,
        shape = ShapeStyle(kind, strokeWidth = if (line) 0.012f else 0f),
    )
}

fun adjustmentLayer(start: Long, length: Long = DEFAULT_STILL) =
    Layer(newId(), LayerType.ADJUSTMENT, "Adjustment", sourceOut = length, start = start)

fun newProject(name: String, width: Int, height: Int, fps: Int): Project {
    val now = System.currentTimeMillis()
    val root = Composition(newId(), "Timeline utama")
    return Project(UUID.randomUUID().toString(), name, width, height, fps, root.id, listOf(root), createdAt = now, updatedAt = now)
}

private fun key(p: Prop, s: Double, v: Float, c: Curve = Curve.EaseInOut) = Keyframe(p, seconds(s), v, c)

fun sampleProjects(): List<Project> = listOf(reels(), logo(), event())

private fun reels(): Project {
    val (beach, city, _, coffee) = SAMPLE_VIDEOS
    val song = SAMPLE_MUSIC[0]
    var p = newProject("Reels pantai", 1080, 1920, 30)
    for (m in listOf(beach, city, coffee, song)) p = p.withMedia(m)
    val root = p.rootCompositionId
    val a = p.layerFrom(beach).copy(sourceIn = SECOND, sourceOut = 6 * SECOND)
    val b = p.layerFrom(city).copy(sourceIn = 2 * SECOND, sourceOut = 8 * SECOND, speedPercent = 150)
    val (cw, ch) = p.fitted(coffee, fill = true)
    val c = p.layerFrom(coffee).copy(sourceOut = 4 * SECOND, width = cw, height = ch)
    val title = textLayer("Pagi di pantai", seconds(0.5), 4 * SECOND, TextStyle("", "tebal", 0.055f)).copy(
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
    val warm = adjustmentLayer(5 * SECOND, 4 * SECOND).copy(name = "Hangat", adjustment = Adjustment(brightness = 6f, contrast = 12f, saturation = 18f, temperature = 35f))
    val end = textLayer("Kopi dulu, baru jalan", seconds(9.6), seconds(2.8), TextStyle("", "santai", 0.04f, strokeWidth = 0.003f, strokeColor = 0xFF5F4536)).copy(y = 0.8f)
    return p.edit(root) { it.copy(mainTrack = listOf(a, b, c), layers = listOf(p.layerFrom(song).copy(fadeOut = 2 * SECOND, volume = 0.7f), warm, underline, title, end)) }
        .setTransition(root, a.id, TransitionType.CROSSFADE, SECOND)
        .putMarker(root, Marker(newId(), 5 * SECOND, "Ganti lokasi", 0xFFF2AE72))
        .putMarker(root, Marker(newId(), 9 * SECOND, "Penutup", 0xFF9C86E0))
}

private fun logo(): Project {
    var p = newProject("Judul bergerak", 1080, 1080, 60).withMedia(SAMPLE_VIDEOS[0])
    val root = p.rootCompositionId
    val back = p.shapeLayer(ShapeKind.RECT, 0, 5 * SECOND).copy(name = "Latar", width = 1f, height = 1f, shape = ShapeStyle(ShapeKind.RECT, 0xFF2B2F5A))
    val sun = p.shapeLayer(ShapeKind.ELLIPSE, 0, 5 * SECOND).copy(
        name = "Matahari", width = 0.36f, height = 0.36f,
        keyframes = listOf(key(Prop.X, 0.0, 0.5f), key(Prop.Y, 0.0, 1.2f, Curve.Bezier(0.2f, 1.3f, 0.5f, 1.05f)), key(Prop.Y, 1.4, 0.38f)),
    )
    val letters = textLayer("ARUNIKA", SECOND, 4 * SECOND, TextStyle("", "tebal", 0.16f)).copy(y = 0.72f, width = 1f)
    val video = p.layerFrom(SAMPLE_VIDEOS[0], SECOND).copy(name = "Isi huruf", sourceOut = 4 * SECOND, width = 1f, height = 16f / 9, y = 0.95f, mask = Mask(MaskShape.LAYER, letters.id))
    p = p.edit(root) { it.copy(layers = listOf(back, sun, letters, video)) }
    return p.group(root, setOf(letters.id, video.id), "Huruf berisi video").first
}

private fun event(): Project {
    val stage = SAMPLE_VIDEOS[2]
    val lost = Media("s-hilang", MediaType.VIDEO, "Sambutan ketua.mp4", "contoh:hilang", 20 * SECOND, 1920, 1080, true, missing = true)
    val hill = SAMPLE_IMAGES[0]
    val beat = SAMPLE_MUSIC[1]
    var p = newProject("Dokumentasi acara", 1920, 1080, 25)
    for (m in listOf(stage, lost, hill, beat)) p = p.withMedia(m)
    val root = p.rootCompositionId
    val a = p.layerFrom(hill).copy(sourceOut = 3 * SECOND, keyframes = listOf(key(Prop.SCALE, 0.0, 1f, Curve.Linear), key(Prop.SCALE, 3.0, 1.15f), key(Prop.WIDTH, 0.0, 1f), key(Prop.HEIGHT, 0.0, 1f)))
    val b = p.layerFrom(stage).copy(sourceOut = 9 * SECOND)
    val c = p.layerFrom(lost).copy(sourceIn = 4 * SECOND, sourceOut = 14 * SECOND)
    val d = p.layerFrom(stage).copy(name = "Panggung akhir", sourceIn = 12 * SECOND, sourceOut = 20 * SECOND)
    val inset = p.layerFrom(stage, 5 * SECOND).copy(name = "Panggung dekat", sourceIn = 14 * SECOND, sourceOut = 18 * SECOND, width = 0.32f, height = 0.32f, x = 0.8f, y = 0.24f, mask = Mask(MaskShape.ELLIPSE, width = 0.9f, height = 0.96f, feather = 0.1f))
    val caption = textLayer("Malam puncak 2026", seconds(0.6), seconds(2.2), TextStyle("", "ramping", 0.12f))
    return p.edit(root) { it.copy(mainTrack = listOf(a, b, c, d), layers = listOf(p.layerFrom(beat).copy(volume = 0.5f), inset, caption)) }
        .setTransition(root, a.id, TransitionType.FADE_BLACK, SECOND)
        .setTransition(root, c.id, TransitionType.SLIDE, seconds(0.6))
}
