package id.arunika.citra.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyframeTest {
    private fun fade(curve: Curve = Curve.Linear, a: Float = 0f, b: Float = 1f, prop: Prop = Prop.OPACITY) = text("t", 1.0, 4.0)
        .copy(keyframes = listOf(Keyframe(prop, 0, a, curve), Keyframe(prop, S, b)))

    @Test fun `tahap 2 - opacity lurus bernilai setengah di tengah`() =
        near(0.5f, fade().valueAt(Prop.OPACITY, S / 2))

    @Test fun `awal, tengah, dan akhir tiap kurva`() {
        val middle = mapOf(Curve.Linear to 0.5f, Curve.EaseIn to 0.315f, Curve.EaseOut to 0.685f, Curve.EaseInOut to 0.5f, Curve.Hold to 0f)
        for ((curve, value) in middle) {
            near(0f, fade(curve).valueAt(Prop.OPACITY, 0)); near(1f, fade(curve).valueAt(Prop.OPACITY, S))
            assertEquals(value, fade(curve).valueAt(Prop.OPACITY, S / 2), 0.002f)
        }
    }

    @Test fun `tahap 2 - keyframe ikut bergeser bersama layer`() {
        val p = project(listOf(clip("a", 10.0)), listOf(fade()))
        val moved = p.moveLayer(ROOT, "t", 3 * S)
        for (i in 0..30) {
            val t = i * p.frame
            assertEquals(p.itemsAt(ROOT, S + t)[1].local, moved.itemsAt(ROOT, 3 * S + t)[1].local)
        }
        assertEquals(p.root.find("t")!!.keyframes, moved.root.find("t")!!.keyframes)
    }

    @Test fun `tahap 2 - split di tengah gerakan tidak mengubah gerakan`() {
        val bounce = Curve.Bezier(0.3f, 1.9f, 0.7f, 1.4f)
        val back = Curve.Bezier(0.2f, -1.2f, 0.4f, 1.8f)
        for (curve in listOf(Curve.Linear, Curve.EaseIn, Curve.EaseOut, Curve.EaseInOut, Curve.Hold, bounce, back)) {
            for (cut in 1..29) {
                val l = fade(curve, 0.2f, 0.8f, Prop.X)
                val p = project(emptyList(), listOf(l))
                val s = p.split(ROOT, "t", S + cut * p.frame).root.layers
                for (f in 0 until 60) {
                    val t = f * p.frame
                    val now = if (f < cut) s[0].valueAt(Prop.X, t) else s[1].valueAt(Prop.X, t - cut * p.frame)
                    assertEquals("$curve potong $cut frame $f", l.valueAt(Prop.X, t), now, 0.002f)
                }
            }
        }
    }

    @Test fun `tahap 2 - efek yang bergerak tetap bersambung setelah split`() {
        val l = clip("a", 4.0, from = 3.0).copy(speedPercent = 150, effects = listOf(Effect(EffectType.SHAKE, 1f), Effect(EffectType.GLITCH)))
        for (p in listOf(project(listOf(l)), project(emptyList(), listOf(l)))) {
            val cut = p.split(ROOT, "a", S); assertEquals(2, cut.root.all.size)
            for (f in 0 until 60) {
                val before = p.itemsAt(ROOT, f * p.frame).single(); val after = cut.itemsAt(ROOT, f * p.frame).single()
                near(before.clock, after.clock); near(before.shake()!!.x, after.shake()!!.x); near(before.shake()!!.turn, after.shake()!!.turn)
            }
        }
    }

    @Test fun `split sebelum, sesudah, dan tepat di keyframe`() {
        val l = text("t", 0.0, 4.0).copy(keyframes = listOf(Keyframe(Prop.X, S, 0f), Keyframe(Prop.X, 2 * S, 1f)))
        for (cut in listOf(15, 30, 45, 60, 90)) {
            val p = project(emptyList(), listOf(l))
            val s = p.split(ROOT, "t", cut * p.frame).root.layers
            for (f in 0 until 120) {
                val t = f * p.frame
                near(l.valueAt(Prop.X, t), if (f < cut) s[0].valueAt(Prop.X, t) else s[1].valueAt(Prop.X, t - cut * p.frame))
            }
        }
    }

    @Test fun `trim kiri menahan keyframe di isi yang sama`() {
        val c = clip("a", 6.0).copy(keyframes = listOf(Keyframe(Prop.X, S / 2, 0f), Keyframe(Prop.X, 3 * S, 1f)))
        val p = project(listOf(c)).trimStart(ROOT, "a", S)
        assertEquals(listOf(-S / 2, 2 * S), p.root.find("a")!!.keyTimes(PropGroup.POSITION))
        assertEquals("Muncul lagi saat dipanjangkan", listOf(S / 2, 3 * S), p.trimStart(ROOT, "a", -S).root.find("a")!!.keyTimes(PropGroup.POSITION))
    }

    @Test fun `kecepatan ikut menskalakan keyframe`() {
        val c = clip("a", 6.0).copy(keyframes = listOf(Keyframe(Prop.X, 0, 0f), Keyframe(Prop.X, 5 * S, 1f)))
        assertEquals(listOf(0L, 5 * S / 2), project(listOf(c)).setSpeed(ROOT, "a", 200).root.find("a")!!.keyTimes(PropGroup.POSITION))
    }

    @Test fun `pegangan kurva boleh melewati nilai akhir`() =
        assertTrue(fade(Curve.Bezier(0.3f, 2f, 0.6f, 1.6f), prop = Prop.X).valueAt(Prop.X, S * 2 / 3) > 1.05f)

    @Test fun `ubah nilai, pindah, dan hapus keyframe`() {
        var l = text("t", 0.0, 4.0).addKey(PropGroup.POSITION, 0).setValue(Prop.X, S, 0.9f)
        assertEquals(listOf(0L, S), l.keyTimes(PropGroup.POSITION))
        l = l.moveKey(PropGroup.POSITION, S, 2 * S)
        near(0.7f, l.valueAt(Prop.X, S))
        l = l.removeKey(PropGroup.POSITION, 0).removeKey(PropGroup.POSITION, 2 * S)
        near(0.9f, l.x); assertTrue(l.keyframes.isEmpty())
    }

    @Test fun `fade audio`() {
        val a = clip("a", 4.0).copy(fadeIn = S, fadeOut = 2 * S)
        near(0.5f, a.gainAt(S / 2, 30)); near(1f, a.gainAt(3 * S / 2, 30)); near(0.5f, a.gainAt(3 * S, 30))
    }

    @Test fun `keyframe setelah ganti kecepatan jatuh di batas frame dan tidak dobel`() {
        val f = frameTicks(30)
        fun keys(vararg frames: Int, speed: Int) = project(listOf(clip("a", 6.0).copy(keyframes = frames.map { Keyframe(Prop.OPACITY, it * f, it / 100f) })))
            .setSpeed(ROOT, "a", speed).root.find("a")!!.track(Prop.OPACITY)
        assertEquals(listOf(0L, 8 * f), keys(0, 15, speed = 200).map { it.time })
        assertEquals("Yang terakhir dipakai", listOf(0.01f), keys(0, 1, speed = 400).map { it.value })
    }

    @Test fun `keyframe di ujung klip dan di tengah frame tetap bisa ditemukan`() {
        val f = frameTicks(30)
        val l = clip("a", 2.0).copy(keyframes = listOf(Keyframe(Prop.OPACITY, 0, 0f), Keyframe(Prop.OPACITY, 10 * f + f / 2, 0.5f), Keyframe(Prop.OPACITY, 2 * S, 1f)))
        assertEquals(2 * S, l.keyAt(PropGroup.OPACITY, 2 * S - f, 30))
        assertEquals(10 * f + f / 2, l.keyAt(PropGroup.OPACITY, 10 * f, 30))
        assertEquals(null, l.keyAt(PropGroup.OPACITY, 11 * f, 30)); assertEquals(null, l.keyAt(PropGroup.ROTATION, 0, 30))
    }
}
