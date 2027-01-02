package id.arunika.citra.engine

import id.arunika.citra.core.Adjustment
import id.arunika.citra.core.BandShift
import id.arunika.citra.core.ColorBand
import id.arunika.citra.core.Composition
import id.arunika.citra.core.Keyframe
import id.arunika.citra.core.Layer
import id.arunika.citra.core.LayerType
import id.arunika.citra.core.Mask
import id.arunika.citra.core.MaskShape
import id.arunika.citra.core.Media
import id.arunika.citra.core.MediaType
import id.arunika.citra.core.Project
import id.arunika.citra.core.Prop
import id.arunika.citra.core.SECOND
import id.arunika.citra.core.ShapeKind
import id.arunika.citra.core.ShapeStyle
import id.arunika.citra.core.Spot
import id.arunika.citra.core.TextStyle
import id.arunika.citra.core.Transition
import id.arunika.citra.core.TransitionType
import kotlin.math.cos
import kotlin.math.sin

const val TEST_FPS = 30
const val TEST_FRAMES = 60 * TEST_FPS

/**
 * Adegan uji dari PRD: 3 video bertumpuk, 5 teks atau shape, 1 mask elips, dan 1 adjustment layer.
 * Bagian bawah kanvas sengaja dibiarkan terbuka, karena nomor frame dibaca dari situ.
 */
fun testScene(videoPath: String): Project {
    val long = TEST_FRAMES * (SECOND / TEST_FPS)
    fun layer(id: String, type: LayerType, x: Float, y: Float, w: Float, h: Float) =
        Layer(id, type, id, long, mediaId = "clip".takeIf { type == LayerType.VIDEO }, x = x, y = y, width = w, height = h, volume = 0.3f)
    return Project(
        "test", "Engine test", 1080, 1920, TEST_FPS, "root",
        listOf(
            Composition(
                "root", "Main", listOf(layer("base", LayerType.VIDEO, 0.5f, 0.5f, 1f, 1f)),
                listOf(
                    layer("masked", LayerType.VIDEO, 0.3f, 0.3f, 0.5f, 0.5f).copy(mask = Mask(MaskShape.ELLIPSE, feather = 0.3f, width = 0.8f, height = 0.8f)),
                    layer("tilted", LayerType.VIDEO, 0.7f, 0.62f, 0.4f, 0.4f).copy(rotation = 8f, opacity = 0.85f),
                    layer("box", LayerType.SHAPE, 0.5f, 0.1f, 0.8f, 0.08f).copy(shape = ShapeStyle(ShapeKind.RECT, 0xCC202030)),
                    layer("dot", LayerType.SHAPE, 0.2f, 0.75f, 0.2f, 0.11f).copy(
                        shape = ShapeStyle(ShapeKind.ELLIPSE, strokeWidth = 0.01f),
                        keyframes = listOf(Keyframe(Prop.X, 0, 0.2f), Keyframe(Prop.X, long / 2, 0.8f), Keyframe(Prop.X, long, 0.2f)),
                    ),
                    layer("title", LayerType.TEXT, 0.5f, 0.1f, 0.8f, 0.1f).copy(text = TextStyle("Engine test", size = 0.04f, bold = true)),
                    layer("outline", LayerType.TEXT, 0.5f, 0.5f, 0.9f, 0.1f).copy(text = TextStyle("Three videos, one phone", strokeWidth = 0.003f)),
                    layer("spin", LayerType.TEXT, 0.5f, 0.85f, 0.6f, 0.1f).copy(
                        text = TextStyle("Rotating text", size = 0.035f, color = 0xFFF7D070, italic = true),
                        keyframes = listOf(Keyframe(Prop.ROTATION, 0, -6f), Keyframe(Prop.ROTATION, long, 6f)),
                    ),
                    layer("grade", LayerType.ADJUSTMENT, 0.5f, 0.5f, 1f, 1f).copy(
                        adjustment = Adjustment(contrast = 10f, saturation = 15f, temperature = 8f, bands = mapOf(ColorBand.BLUE to BandShift(hue = 60f))),
                    ),
                ),
            ),
        ),
        listOf(Media("clip", MediaType.VIDEO, "clip.mp4", videoPath, long, 1080, 1920, hasAudio = true)),
    )
}

/** Letak bola di frame ke-[n] video uji, menurut rumus di [TEST_PATTERN]. */
fun testBall(n: Int): Spot {
    val t = n.toFloat() / TEST_FPS
    return Spot(n * (SECOND / TEST_FPS), (4.5f + 3 * sin(t)) / 9, (6 + 3 * cos(t * 0.8f)) / 16, 2.4f / 9, 2.4f / 16)
}

const val CUT_FRAMES = 20 * TEST_FPS

/**
 * Dua klip dari tengah file yang sama, disambung crossfade 1 detik. Klip kedua 2x lebih cepat.
 * Klip pertama 10 detik dari detik ke-2, dan klip kedua 10 detik dari detik ke-20.
 */
fun cutScene(videoPath: String): Project {
    fun clip(id: String, from: Int, length: Int, speed: Int) = Layer(id, LayerType.VIDEO, id, (from + length) * SECOND, sourceIn = from * SECOND, speedPercent = speed, mediaId = "clip")
    return Project(
        "cut", "Engine test", 1080, 1920, TEST_FPS, "root",
        listOf(Composition("root", "Main", listOf(clip("a", 2, 10, 100), clip("b", 20, 20, 200)), transitions = listOf(Transition("a", "b", TransitionType.CROSSFADE, SECOND)))),
        testScene(videoPath).media,
    )
}
