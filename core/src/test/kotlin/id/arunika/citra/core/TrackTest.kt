package id.arunika.citra.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

private const val W = 360
private const val H = 640

/** Video buatan dengan satu objek yang letaknya diketahui pasti. */
class TrackTest {
    /** Corak acak berlapis, seperti tekstur sungguhan: ada bagian besar yang halus dan detail kecil yang tajam. */
    private class Texture(seed: Int, val size: Int = 512, private val contrast: Float = 1f) {
        private val px = Random(seed).let { dice ->
            val base = FloatArray(3) { dice.nextDouble(70.0, 180.0).toFloat() }
            val layers = listOf(8 to 60f, 24 to 35f, 80 to 18f).map { (n, k) -> Triple(n, k, FloatArray(n * n * 3) { dice.nextDouble(-1.0, 1.0).toFloat() }) }
            FloatArray(size * size * 3) { i ->
                val x = i / 3 % size; val y = i / 3 / size; val c = i % 3
                base[c] + layers.sumOf { (n, k, v) ->
                    val fx = x.toFloat() * n / size; val fy = y.toFloat() * n / size; val ix = fx.toInt(); val iy = fy.toInt(); val u = fx - ix; val w = fy - iy
                    fun at(a: Int, b: Int) = v[(b % n * n + a % n) * 3 + c]
                    (((at(ix, iy) * (1 - u) + at(ix + 1, iy) * u) * (1 - w) + (at(ix, iy + 1) * (1 - u) + at(ix + 1, iy + 1) * u) * w) * k * contrast).toDouble()
                }.toFloat()
            }
        }
        fun at(x: Float, y: Float, c: Int): Float = px[(Math.floorMod(y.toInt(), size) * size + Math.floorMod(x.toInt(), size)) * 3 + c]
    }

    /** Satu frame: objek di [x] dan [y] selebar [size], semuanya dalam piksel. */
    private class Shot(val x: Float, val y: Float, val size: Float = 70f, val light: Float = 1f, val seen: Boolean = true, val twin: Pair<Float, Float>? = null, val wall: ClosedFloatingPointRange<Float>? = null, val turn: Float = 0f)

    private val thing = Texture(1); private val back = Texture(2, contrast = 0.7f); private val cover = Texture(3); private val other = Texture(4)

    private fun paint(i: Int, s: Shot, plain: Boolean = false, place: Texture = back): ByteArray {
        val dice = Random(i * 7919 + 1); val out = ByteArray(W * H * 4); val (sn, cs) = sin(s.turn) to cos(s.turn)
        for (py in 0 until H) for (px in 0 until W) {
            fun inside(cx: Float, cy: Float) = hypot(px - cx, py - cy) < s.size / 2
            val at = if (s.seen && inside(s.x, s.y)) s.x to s.y else s.twin?.takeIf { inside(it.first, it.second) }
            val wall = s.wall?.contains(px.toFloat()) == true
            for (c in 0..2) {
                val v = when {
                    wall -> cover.at(px.toFloat(), py.toFloat(), c)
                    at != null && plain -> floatArrayOf(255f, 204f, 102f)[c]
                    at != null -> { val dx = (px - at.first) / s.size; val dy = (py - at.second) / s.size; thing.at((dx * cs + dy * sn) * 160 + 200, (dy * cs - dx * sn) * 160 + 200, c) }
                    // Kameranya ikut bergerak pelan.
                    else -> place.at(px + i * 0.7f, py + i * 0.3f, c)
                }
                out[(py * W + px) * 4 + c] = (v * s.light + dice.nextInt(-7, 8)).toInt().coerceIn(0, 255).toByte()
            }
        }
        return out
    }

    private fun track(shots: List<Shot>, plain: Boolean = false, mark: Shot = shots[0], picture: (Int) -> ByteArray = { paint(it, shots[it], plain) }): Track {
        val t = Tracker(W, H, Spot(0, mark.x / W, mark.y / H, mark.size / W, mark.size / H))
        for (i in shots.indices) if (!t.add(i * SECOND / 30, picture(i))) break
        assertTrue(t.clear)
        return t.result("v")
    }

    /** Jarak terjauh dari letak yang sebenarnya dalam piksel, dan selisih ukuran terbesar. */
    private fun error(name: String, t: Track, shots: List<Shot>, skip: (Int) -> Boolean = { false }): Pair<Float, Float> {
        val seen = t.spots.withIndex().filterNot { skip(it.index) }
        val far = seen.maxBy { (i, s) -> hypot(s.x * W - shots[i].x, s.y * H - shots[i].y) }
        val off = far.value.let { hypot(it.x * W - shots[far.index].x, it.y * H - shots[far.index].y) }
        val size = seen.maxOf { (i, s) -> abs(s.w * W / shots[i].size - 1) }
        println("$name: ${t.spots.size} dari ${shots.size} frame, hilang ${t.lost}, meleset paling jauh %.2f px di frame ${far.index}, ukuran %.1f%%".format(off, size * 100))
        return off to size
    }

    private fun wave(n: Int, size: (Int) -> Float = { 70f }, light: (Int) -> Float = { 1f }) = List(n) { i -> Shot(180 + 110 * sin(i * 0.09f), 300 + 190 * sin(i * 0.055f), size(i), light(i)) }

    @Test fun `objek yang bergeser diikuti dengan tepat`() {
        val shots = wave(120); val t = track(shots); val (far, size) = error("geser", t, shots)
        assertEquals(120, t.spots.size); assertFalse(t.lost); assertTrue("$far", far < 2f); assertTrue("$size", size < 0.04f)
    }

    @Test fun `objek yang bergerak cepat diikuti`() {
        val shots = List(60) { i -> Shot(180 + 130 * sin(i * 0.28f), 320 + 200 * sin(i * 0.21f)) }; val t = track(shots); val (far, _) = error("cepat", t, shots)
        assertEquals(60, t.spots.size); assertTrue("$far", far < 2.5f)
    }

    @Test fun `gambar yang kabur karena gerakan tetap diikuti`() {
        // Kameranya diam di awal, lalu objeknya bergerak 16 piksel per frame dengan rana yang terbuka lama.
        val shots = List(50) { i -> Shot(180 + 130 * sin(i * i * 0.0025f), 320f) }
        val t = track(shots) { i ->
            val speed = shots[i].x - shots[(i - 1).coerceAtLeast(0)].x
            val parts = List(6) { k -> paint(i, Shot(shots[i].x + speed * (k - 2.5f) / 6, 320f)) }; ByteArray(W * H * 4) { b -> (parts.sumOf { it[b].toInt() and 255 } / 6).toByte() }
        }
        val (far, _) = error("kabur", t, shots); assertEquals(50, t.spots.size); assertTrue("$far", far < 4f)
    }

    @Test fun `objek yang membesar dan mengecil diikuti ukurannya`() {
        val shots = wave(150, size = { 80 * (1 + 0.55f * sin(it * 0.05f)) }); val t = track(shots); val (far, size) = error("zoom", t, shots)
        assertEquals(150, t.spots.size); assertTrue("$far", far < 3f); assertTrue("$size", size < 0.06f)
    }

    @Test fun `perubahan terang tidak mengganggu`() {
        val shots = wave(90, light = { 0.85f + 0.4f * sin(it * 0.1f) }); val t = track(shots); val (far, _) = error("terang", t, shots)
        assertEquals(90, t.spots.size); assertTrue("$far", far < 2f)
    }

    @Test fun `objek yang berputar pelan tetap diikuti`() {
        val shots = List(120) { i -> Shot(100 + i * 1.3f, 300f, turn = i * 0.03f) }; val t = track(shots); val (far, _) = error("putar", t, shots)
        assertEquals(120, t.spots.size); assertTrue("$far", far < 8f)
    }

    @Test fun `objek yang tertutup sebentar ditemukan lagi`() {
        // Dinding selebar 90 piksel, jadi objeknya tertutup penuh selama beberapa frame.
        val shots = List(70) { i -> Shot(50 + i * 4f, 300 + 20 * sin(i * 0.1f), wall = 150f..240f) }; val t = track(shots)
        val whole = { i: Int -> shots[i].x + 35 < 150 || shots[i].x - 35 > 240 }
        val (far, _) = error("tertutup, saat terlihat", t, shots) { !whole(it) }; val (hidden, _) = error("tertutup, semuanya", t, shots)
        assertEquals(70, t.spots.size); assertFalse(t.lost); assertTrue("$far", far < 3f); assertTrue("$hidden", hidden < 20f)
    }

    @Test fun `objek yang tertutup lama dianggap hilang`() {
        val shots = List(90) { i -> Shot(50 + i * 2f, 300f, wall = 150f..360f) }; val t = track(shots)
        val (far, _) = error("tertutup lama", t, shots); assertTrue(t.lost); assertTrue("${t.spots.size}", t.spots.size in 30..60); assertTrue("$far", far < 12f)
    }

    @Test fun `objek yang keluar dari gambar dianggap hilang`() {
        val shots = List(80) { i -> Shot(180 + i * 4f, 300f) }; val t = track(shots)
        val (far, _) = error("keluar", t, shots); assertTrue(t.lost); assertTrue("${t.spots.size}", t.spots.size in 36..50); assertTrue("$far", far < 12f)
    }

    @Test fun `setelah ganti scene tidak menebak`() {
        val shots = wave(80); val t = track(shots) { if (it < 40) paint(it, shots[it]) else paint(it, Shot(0f, 0f, seen = false), place = other) }
        assertTrue(t.lost); assertEquals(40, t.spots.size)
    }

    @Test fun `kembarannya yang berdekatan tidak tertukar`() {
        val shots = List(90) { i -> Shot(180 + 90 * sin(i * 0.07f), 300f, twin = 180f to 400f) }; val t = track(shots); val (far, _) = error("kembar", t, shots)
        assertEquals(90, t.spots.size); assertTrue("$far", far < 2f)
    }

    /** Isi video Engine test: bola polos di atas bintik yang berubah, dan berkilat putih sekali sedetik. */
    @Test fun `bola polos di video uji mesin diikuti`() {
        val u = W / 9f
        val shots = List(150) { n -> val t = n / 30f; Shot((4.5f + 3 * sin(t)) * u, (6 + 3 * cos(t * 0.8f)) * u, 2.4f * u) }
        val t = track(shots) { n ->
            val b = ball(n, shots[n]); b
        }
        val (far, size) = error("bola", t, shots); assertEquals(150, t.spots.size); assertTrue("$far", far < 3f); assertTrue("$size", size < 0.05f)
    }

    private fun ball(n: Int, s: Shot): ByteArray {
        fun noise(x: Int, y: Int) = (sin(x * 12.9898 + y * 78.233) * 43758.5453).let { it - kotlin.math.floor(it) }
        val grain = List(160) { y -> DoubleArray(90) { x -> (noise(x + n % 60, y + n % 60) - 0.5) * 0.2 } }; val t = n / 30.0
        return ByteArray(W * H * 4) { i ->
            val px = i / 4 % W; val py = i / 4 / W; val c = i % 4
            val v = when {
                c == 3 -> 1.0
                hypot(px + 0.5f - s.x, py + 0.5f - s.y) < s.size / 2 -> if (n % 30 == 0) 1.0 else doubleArrayOf(1.0, 0.8, 0.4)[c]
                else -> 0.5 + 0.4 * cos(t * 0.7 + (if (c == 1) py.toDouble() / H else px.toDouble() / W) * 3 + 2 * c) + grain[py * 160 / H][px * 90 / W]
            }
            (v * 255).toInt().coerceIn(0, 255).toByte()
        }
    }

    @Test fun `bidang polos ditolak`() {
        val t = Tracker(W, H, Spot(0, 0.5f, 0.5f, 0.2f, 0.1f)); val dice = Random(1)
        t.add(0, ByteArray(W * H * 4) { (120 + dice.nextInt(-5, 6)).toByte() }); assertFalse(t.clear)
    }
}

/** Dari perjalanan objek sampai keyframe di layer yang mengikutinya. */
class AttachTest {
    /** Objek berjalan lurus di dalam gambar selama 4 detik, lalu membesar dua kali lipat. */
    private val track = Track("m", List(121) { i -> Spot(i * SECOND / 30, 0.2f + i * 0.005f, 0.3f, 0.1f * (1 + i / 120f), 0.1f) }, lost = false)
    private fun layer(id: String, start: Double = 0.0, s: Double = 4.0) = Layer(id, LayerType.SHAPE, id, seconds(s), start = seconds(start), x = 0.5f, y = 0.5f, width = 0.2f, height = 0.2f)
    private fun scene(clip: Layer, l: Layer) = project(listOf(clip), listOf(l))
    private val clip = clip("a", 4.0)

    /** Selisih terbesar antara jarak layer ke objek di setiap frame dengan jaraknya di [at], dalam piksel. */
    private fun drift(p: Project, at: Long): Float {
        val c = p.root.mainTrack[0]; val l = p.root.layers[0]
        fun gap(t: Long): Pair<Float, Float>? { val s = track.at(c.sourceAt(t)) ?: return null; val (x, y) = p.onCanvas(c, t, s.x, s.y)!!; return l.valueAt(Prop.X, t - l.start) * p.width - x to l.valueAt(Prop.Y, t - l.start) * p.height - y }
        val (x, y) = gap(at)!!
        return (l.start until minOf(c.duration(30), l.start + l.duration(30)) step p.frame).mapNotNull(::gap).maxOf { hypot(it.first - x, it.second - y) }
    }

    @Test fun `layer menjaga jaraknya dari objek`() {
        val before = scene(clip, layer("x")); val at = 2 * SECOND; val p = before.attach(ROOT, "a", track, "x", at, resize = false); val l = p.root.layers[0]
        assertEquals("Di waktu yang terlihat, letaknya tidak berubah", 0.5f, l.valueAt(Prop.X, at), 1e-4f); assertEquals(0.5f, l.valueAt(Prop.Y, at), 1e-4f)
        assertTrue(drift(p, at) < 0.5f); assertEquals("Gerakan lurus cukup dua titik", 2, l.keyTimes(PropGroup.POSITION).size); assertFalse(l.isAnimated(PropGroup.SIZE))
        assertEquals("Digeser seluruhnya", 0f, drift(p.change(ROOT, "x") { it.movedBy(0.1f, -0.2f) }, at), 0.5f)
    }

    @Test fun `klip yang dipotong, dipercepat, diputar, dan beranimasi tetap cocok`() {
        val c = clip.copy(sourceIn = SECOND / 2, sourceOut = seconds(3.5), speedPercent = 150, rotation = 30f, tiltY = 25f, width = 0.8f, height = 0.5f, keyframes = listOf(Keyframe(Prop.SCALE, 0, 1f, Curve.EaseInOut), Keyframe(Prop.SCALE, 2 * SECOND, 1.6f)))
        val p = scene(c, layer("x", 0.5, 1.0)).attach(ROOT, "a", track, "x", SECOND, resize = false)
        val off = drift(p, SECOND); println("miring dan beranimasi: meleset %.2f px, ${p.root.layers[0].keyTimes(PropGroup.POSITION).size} keyframe".format(off)); assertTrue("$off", off < 0.0017f * 1920)
        // Diputar seperempat lingkaran, kanan gambar jadi bawah kanvas.
        val turned = project(listOf(clip.copy(rotation = 90f)), emptyList()); val (x, y) = turned.onCanvas(turned.root.mainTrack[0], 0, 1f, 0.5f)!!
        assertEquals(turned.width / 2f, x, 0.01f); assertEquals(turned.height / 2f + turned.width / 2f, y, 0.01f)
    }

    @Test fun `ukurannya ikut objek kalau diminta`() {
        val p = scene(clip, layer("x")).attach(ROOT, "a", track, "x", 0, resize = true); val l = p.root.layers[0]; val end = l.duration(30) - p.frame
        assertEquals(1f, l.valueAt(Prop.SCALE, 0), 1e-4f); assertEquals(1 + 119 / 120f, l.valueAt(Prop.SCALE, end), 0.02f)
        // Jaraknya ikut membesar, jadi tetap di bagian objek yang sama.
        assertEquals((0.5f - 0.3f) * (1 + 119 / 120f), l.valueAt(Prop.Y, end) - 0.3f, 0.01f)
    }

    @Test fun `ditolak kalau tidak pernah tampil bersama atau terkunci`() {
        fun refused(p: Project) = org.junit.Assert.assertThrows(EditRejected::class.java) { p.attach(ROOT, "a", track, "x", 0, false) }.reason
        assertTrue("isn't on screen" in refused(scene(clip, layer("x", 4.0)))); assertTrue("is locked" in refused(scene(clip, layer("x").copy(locked = true))))
        assertTrue("isn't on screen" in refused(scene(clip.copy(sourceIn = 10 * SECOND, sourceOut = 14 * SECOND), layer("x"))))
    }

    @Test fun `letak objek mengikuti frame yang terlihat`() {
        assertEquals("Ditahan sampai frame berikutnya", track.spots[3], track.at(track.spots[4].time - SECOND / 100)); assertEquals("Waktu file dibulatkan ke mikrodetik", track.spots[4], track.at(track.spots[4].time - SECOND / 100_000))
        assertEquals(0.2175f, track.at((track.spots[3].time + track.spots[4].time) / 2, between = true)!!.x, 1e-4f)
        assertEquals(null, track.at(5 * SECOND)); assertEquals(null, track.at(-SECOND))
        val fixed = track.then(Track("m", listOf(Spot(2 * SECOND, 0.9f, 0.9f, 0.1f, 0.1f)), lost = true)); assertEquals(61, fixed.spots.size); assertTrue(fixed.lost); assertEquals(track.spots[59], fixed.spots[59])
    }
}
