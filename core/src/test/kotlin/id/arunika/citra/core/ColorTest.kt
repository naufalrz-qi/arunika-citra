package id.arunika.citra.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ColorTest {
    private val red = 0xFFE02020.toInt()
    private val blue = 0xFF2040E0.toInt()
    private val green = 0xFF20C040.toInt()
    private fun rgb(c: Int) = listOf(c shr 16 and 255, c shr 8 and 255, c and 255)
    private fun near(a: Int, b: Int, by: Int = 1) = rgb(a).zip(rgb(b)).all { (x, y) -> abs(x - y) <= by }
    private fun with(band: ColorBand, s: BandShift) = Adjustment().withBand(band, s)

    @Test fun `tanpa perubahan, warna tetap sama`() {
        for (c in listOf(red, blue, green, 0xFFFFFFFF.toInt(), 0xFF000000.toInt(), 0x80123456.toInt(), 0xFFFFEFC4.toInt(), 0xFF010203.toInt()))
            assertTrue(Integer.toHexString(c), near(c, Adjustment().shiftColor(c)) && c ushr 24 == Adjustment().shiftColor(c) ushr 24)
    }

    @Test fun `merah bisa dihilangkan tanpa menyentuh warna lain`() {
        val a = with(ColorBand.RED, BandShift(saturation = -100f))
        val (r, g, b) = rgb(a.shiftColor(red))
        assertTrue("Merah jadi abu-abu: $r $g $b", r == g && g == b)
        assertTrue(near(blue, a.shiftColor(blue))); assertTrue(near(green, a.shiftColor(green)))
        assertEquals("Merah di sisi lain roda warna ikut hilang", 1, rgb(a.shiftColor(0xFFE02028.toInt())).distinct().size)
    }

    @Test fun `biru bisa diungukan tanpa menyentuh warna lain`() {
        val a = with(ColorBand.BLUE, BandShift(hue = 60f))
        val (r, g, b) = rgb(a.shiftColor(blue))
        assertTrue("Ungu: $r $g $b", r > g + 60 && b > r)
        assertTrue(near(red, a.shiftColor(red))); assertTrue(near(green, a.shiftColor(green)))
    }

    @Test fun `lightness menerangkan dan menggelapkan satu warna`() {
        fun sum(v: Float) = rgb(with(ColorBand.BLUE, BandShift(lightness = v)).shiftColor(blue)).sum()
        assertTrue(sum(100f) > sum(0f) + 100 && sum(-100f) < sum(0f) - 100)
        val white = 0xFFFFFFFF.toInt(); assertEquals(white, with(ColorBand.RED, BandShift(lightness = -100f)).shiftColor(white))
    }

    @Test fun `hue memutar semua warna`() {
        assertTrue(near(0xFF00FF00.toInt(), Adjustment(hue = 120f).shiftColor(0xFFFF0000.toInt())))
        assertTrue(near(0xFF0000FF.toInt(), Adjustment(hue = -120f).shiftColor(0xFFFF0000.toInt())))
        assertTrue("180 dan -180 sama", near(Adjustment(hue = 180f).shiftColor(blue), Adjustment(hue = -180f).shiftColor(blue)))
    }

    @Test fun `gradasi antar kelompok warna tidak patah`() {
        val a = with(ColorBand.RED, BandShift(100f, -100f, 100f)).withBand(ColorBand.BLUE, BandShift(-100f, 100f, -100f))
        val wheel = (0..1440).map { a.shiftColor(Adjustment(hue = it / 4f).shiftColor(0xFFC04040.toInt())) }
        val jump = wheel.zipWithNext { x, y -> rgb(x).zip(rgb(y)).maxOf { (p, q) -> abs(p - q) } }.max()
        assertTrue("Lompatan terbesar $jump", jump <= 12)
    }

    @Test fun `hitungan cepat untuk banyak piksel sama dengan hitungan satuan`() {
        val a = with(ColorBand.RED, BandShift(saturation = -100f)).withBand(ColorBand.BLUE, BandShift(hue = 60f, lightness = 30f)).copy(hue = 10f)
        val from = java.util.Random(7).let { r -> IntArray(20_000) { r.nextInt() } }
        val got = from.copyOf().also(ColorShifter(a)::apply)
        val off = from.indices.filter { from[it] ushr 24 != 0 }.map { i -> rgb(a.shiftColor(from[i])).zip(rgb(got[i])).maxOf { (x, y) -> abs(x - y) } }
        // Hue warna yang nyaris abu-abu melompat karena pembulatan, jadi yang diperiksa rata-rata dan sebagian besarnya.
        assertTrue("Rata-rata ${off.average()}", off.average() < 3); assertTrue(off.count { it <= 8 } > off.size * 0.97)
        assertTrue("Alpha tetap", from.indices.all { from[it] ushr 24 == got[it] ushr 24 })
        val same = from.copyOf().also(ColorShifter(with(ColorBand.GREEN, BandShift(hue = 50f)))::apply)
        for (i in from.indices) if (rgb(from[i]).let { (r, g, b) -> r > g + 40 && r > b + 40 && g < b }) assertEquals(from[i], same[i])
    }

    @Test fun `kelompok yang dikembalikan ke nol membuat adjustment netral lagi`() {
        val a = with(ColorBand.GREEN, BandShift(hue = 10f)); assertFalse(a.isNeutral); assertTrue(a.shiftsColor)
        assertTrue(a.withBand(ColorBand.GREEN, BandShift()).isNeutral)
    }

    @Test fun `hsl ikut disalin, dan hue ikut keyframe`() {
        val hsl = with(ColorBand.RED, BandShift(saturation = -100f)).copy(hue = 30f)
        val l = Layer("a", LayerType.VIDEO, "a", sourceOut = 2 * SECOND, adjustment = hsl)
        val moved = l.addKey(PropGroup.ADJUSTMENT, 0).setValue(Prop.HUE, SECOND, 90f)
        assertEquals(60f, moved.adjustmentAt(SECOND / 2).hue, 0.1f); assertEquals(hsl.bands, moved.adjustmentAt(SECOND / 2).bands)
        val pasted = Layer("b", LayerType.VIDEO, "b", sourceOut = SECOND).withAdjustment(moved.adjustmentAt(SECOND / 2))
        assertEquals(hsl.bands, pasted.adjustmentAt(0).bands); assertEquals(60f, pasted.adjustmentAt(0).hue, 0.1f)
    }
}
