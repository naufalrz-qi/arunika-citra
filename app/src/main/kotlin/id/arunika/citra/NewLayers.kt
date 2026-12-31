package id.arunika.citra

import id.arunika.citra.core.*
import java.util.UUID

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
        when (kind) { ShapeKind.RECT -> "Rectangle"; ShapeKind.ELLIPSE -> "Ellipse"; ShapeKind.TRIANGLE -> "Triangle"; ShapeKind.LINE -> "Line" },
        sourceOut = length, start = start, width = if (line) 0.6f else side, height = if (line) 0.02f else side * width / height,
        shape = ShapeStyle(kind, strokeWidth = if (line) 0.012f else 0f),
    )
}

fun adjustmentLayer(start: Long, length: Long = DEFAULT_STILL) =
    Layer(newId(), LayerType.ADJUSTMENT, "Adjustment", sourceOut = length, start = start)

fun newProject(name: String, width: Int, height: Int, fps: Int): Project {
    val now = System.currentTimeMillis()
    val root = Composition(newId(), "Main timeline")
    return Project(UUID.randomUUID().toString(), name, width, height, fps, root.id, listOf(root), createdAt = now, updatedAt = now)
}
