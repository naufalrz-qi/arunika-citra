package id.arunika.citra.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

const val S = SECOND
const val ROOT = "root"

fun clip(id: String, s: Double, from: Double = 0.0) =
    Layer(id, LayerType.VIDEO, id, sourceIn = seconds(from), sourceOut = seconds(from + s), mediaId = "m")

fun text(id: String, start: Double, s: Double) =
    Layer(id, LayerType.TEXT, id, sourceOut = seconds(s), start = seconds(start), text = TextStyle(id))

/** Media "m" sepanjang 60 detik, jadi klip di dalamnya punya sisa untuk ditarik. */
fun project(main: List<Layer>, layers: List<Layer> = emptyList(), fps: Int = 30): Project = Project(
    "p", "Uji", 1080, 1920, fps, ROOT,
    listOf(Composition(ROOT, "Utama")),
    listOf(Media("m", MediaType.VIDEO, "video.mp4", "contoh:1", duration = 60 * S, hasAudio = true)),
).edit(ROOT) { it.copy(mainTrack = main, layers = layers) }

fun Project.len(id: String) = root.find(id)!!.duration(fps).toDouble() / S
fun Project.at(id: String) = root.startOf(id, fps).toDouble() / S
fun Project.total() = duration.toDouble() / S

fun rejected(block: () -> Unit): String {
    try { block() } catch (e: EditRejected) { return e.reason }
    throw AssertionError("Seharusnya ditolak")
}

fun near(expected: Double, actual: Double, tolerance: Double = 1e-3) = assertEquals(expected, actual, tolerance)
fun near(expected: Float, actual: Float, tolerance: Float = 1e-3f) = assertTrue("$expected vs $actual", kotlin.math.abs(expected - actual) < tolerance)
