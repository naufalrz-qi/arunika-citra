package id.arunika.citra.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineTest {
    @Test fun `tahap 1 - split 10 detik di detik 4 lalu hapus klip pertama`() {
        var p = project(listOf(clip("a", 10.0))).split(ROOT, "a", 4 * S)
        assertEquals(listOf(4.0, 6.0), p.root.mainTrack.map { it.duration(30).toDouble() / S })
        val second = p.root.mainTrack[1]
        assertEquals("Frame di titik split milik klip kedua", second.id, p.itemsAt(ROOT, 4 * S).single().layer.id)
        assertEquals("a", p.itemsAt(ROOT, 4 * S - p.frame).single().layer.id)
        p = p.delete(ROOT, setOf("a")).project
        near(6.0, p.total()); near(0.0, p.at(second.id))
    }

    @Test fun `tahap 1 - kecepatan 2x memendekkan klip dan klip setelahnya merapat`() {
        val p = project(listOf(clip("a", 6.0), clip("b", 5.0))).setSpeed(ROOT, "a", 200)
        near(3.0, p.len("a")); near(3.0, p.at("b"))
        near(12.0, p.setSpeed(ROOT, "a", 50).len("a"))
        near(2.0, p.root.find("a")!!.sourceAt(S).toDouble() / S)
    }

    @Test fun `tahap 1 - crossfade tidak mengubah durasi`() {
        val p = project(listOf(clip("a", 5.0), clip("b", 5.0))).setTransition(ROOT, "a", TransitionType.CROSSFADE, S)
        near(10.0, p.total())
        val mid = p.itemsAt(ROOT, 5 * S)
        assertEquals(listOf("a", "b"), mid.map { it.layer.id }); near(0.5f, mid[1].alpha)
        assertEquals(1, p.itemsAt(ROOT, 5 * S - S / 2 - p.frame).size)
        assertEquals(1, p.itemsAt(ROOT, 5 * S + S / 2).size)
    }

    @Test fun `transisi paling panjang setengah klip yang lebih pendek`() {
        val p = project(listOf(clip("a", 2.0), clip("b", 5.0))).setTransition(ROOT, "a", TransitionType.SLIDE, 3 * S)
        assertEquals(S, p.root.transitions.single().duration)
        assertEquals("Ikut memendek saat klip di-trim", S / 2, p.trimEnd(ROOT, "a", -S).root.transitions.single().duration)
    }

    @Test fun `sisa video habis menahan frame pertama dan terakhir`() {
        val p = project(listOf(clip("a", 5.0, 55.0), clip("b", 5.0))).setTransition(ROOT, "a", TransitionType.CROSSFADE, 2 * S)
        val before = p.itemsAt(ROOT, 4 * S + S / 2)
        assertEquals(0L, before[1].source)
        assertEquals(60 * S - p.frame, p.itemsAt(ROOT, 5 * S + S / 2)[0].source)
    }

    @Test fun `transisi hilang saat pasangannya berpisah dan pindah saat split`() {
        val p = project(listOf(clip("a", 4.0), clip("b", 4.0), clip("c", 4.0)))
            .setTransition(ROOT, "a", TransitionType.CROSSFADE, S).setTransition(ROOT, "b", TransitionType.SLIDE, S)
        assertTrue(p.moveClip(ROOT, "c", 0).root.transitions.single().leftId == "a")
        assertTrue(p.delete(ROOT, setOf("b")).project.root.transitions.isEmpty())
        val s = p.split(ROOT, "b", 6 * S).root
        assertEquals(setOf("a" to "b", s.mainTrack[2].id to "c"), s.transitions.map { it.leftId to it.rightId }.toSet())
    }

    @Test fun `klip utama jadi layer di waktu yang sama, lalu kembali lagi`() {
        val before = project(listOf(clip("a", 4.0), clip("b", 4.0), clip("c", 4.0)), listOf(text("t", 9.0, 1.0)))
            .setTransition(ROOT, "a", TransitionType.CROSSFADE, S)
        val p = before.toLayer(ROOT, "b", 4 * S)
        assertEquals(listOf("a", "c"), p.root.mainTrack.map { it.id }); assertEquals(listOf("b", "t"), p.root.layers.map { it.id })
        near(4.0, p.at("b")); near(4.0, p.at("c")); near(5.0, p.at("t")); near(8.0, p.total()); assertTrue(p.root.transitions.isEmpty())
        assertEquals("Klip di bawah, layer di atasnya", listOf("c", "b"), p.itemsAt(ROOT, 4 * S).map { it.layer.id })
        val back = p.toMain(ROOT, "b", 4 * S)
        assertEquals(listOf("a", "b", "c"), back.root.mainTrack.map { it.id }); near(9.0, back.at("t")); near(12.0, back.total())
        assertEquals(listOf("t", "b"), before.toLayer(ROOT, "b", S, 9).root.layers.map { it.id })
        assertTrue(rejected { p.toMain(ROOT, "t", 0) }.startsWith("Only videos"))
        val alone = project(listOf(clip("a", 4.0))).toLayer(ROOT, "a", 0)
        assertTrue(alone.root.mainTrack.isEmpty()); near(4.0, alone.total()); near(0.0, alone.toMain(ROOT, "a", 0).at("a"))
    }

    @Test fun `suara yang dipisah terdengar sama dan ikut bergeser bersama videonya`() {
        val loud = clip("b", 4.0, 2.0).copy(speedPercent = 200, volume = 0.5f, fadeOut = S)
        val before = project(listOf(clip("a", 4.0), loud))
        val (p, id) = before.detachAudio(ROOT, "b")
        val sound = p.root.find(id)!!
        assertEquals(LayerType.AUDIO, sound.type); near(4.0, p.at(id)); near(p.len("b"), p.len(id)); near(before.total(), p.total())
        val old = before.strands(ROOT).last(); val new = p.strands(ROOT)
        assertEquals("Video yang hening tidak dibaca suaranya", 2, new.size)
        for (t in listOf(4 * S, 5 * S, 5 * S + S / 2)) { assertEquals(old.sourceAt(t), new.last().sourceAt(t)); near(old.gainAt(t), new.last().gainAt(t)) }
        near(0.0, p.delete(ROOT, setOf("a")).project.at(id))
        assertTrue(rejected { p.detachAudio(ROOT, "b") }.contains("no sound"))
    }

    @Test fun `semua durasi jatuh di batas frame`() {
        for (fps in FPS_CHOICES) for (speed in listOf(25, 33, 70, 130, 400)) {
            val p = project(listOf(clip("a", 1.0), clip("b", 1.0)), fps = fps).setSpeed(ROOT, "a", speed)
            assertEquals(0L, p.root.startOf("b", fps) % p.frame)
        }
        assertEquals(frameTicks(30), project(listOf(clip("a", 0.05))).setSpeed(ROOT, "a", 400).root.mainTrack[0].duration(30))
    }

    @Test fun `split lalu hapus membawa layer bersama klipnya`() {
        val p = project(listOf(clip("a", 10.0)), listOf(text("t", 6.0, 1.0))).split(ROOT, "a", 4 * S)
        near(2.0, p.delete(ROOT, setOf("a")).project.at("t"))
    }

    @Test fun `layer ikut klip di bawahnya, bisa dimatikan, dan tidak ikut terhapus`() {
        val p = project(listOf(clip("a", 4.0), clip("b", 4.0)), listOf(text("t", 5.0, 1.0)))
        assertEquals("b", p.root.find("t")!!.anchorClipId)
        near(3.0, p.trimEnd(ROOT, "a", -2 * S).at("t"))
        near(5.0, p.copy(layersFollowClips = false).trimEnd(ROOT, "a", -2 * S).at("t"))
        val gone = p.delete(ROOT, setOf("b")).project
        near(5.0, gone.at("t")); assertNull(gone.root.find("t")!!.anchorClipId)
        near(1.0, p.moveClip(ROOT, "b", 0).at("t"))
    }

    @Test fun `musik lebih panjang terpotong di elemen visual terakhir`() {
        val music = Layer("lagu", LayerType.AUDIO, "lagu", sourceOut = 30 * S, mediaId = "m")
        near(5.0, project(listOf(clip("a", 5.0)), listOf(music)).total())
        near(8.0, project(listOf(clip("a", 5.0)), listOf(music, text("t", 6.0, 2.0))).total())
    }

    @Test fun `trim berhenti di batas file dan minimal 1 frame`() {
        val p = project(listOf(clip("a", 5.0, 2.0)))
        near(7.0, p.trimStart(ROOT, "a", -9 * S).len("a"))
        near(58.0, p.trimEnd(ROOT, "a", 900 * S).len("a"))
        assertEquals(p.frame, p.trimEnd(ROOT, "a", -9 * S).root.mainTrack[0].duration(30))
        assertEquals(p.frame, p.trimStart(ROOT, "a", 9 * S).root.mainTrack[0].duration(30))
    }

    @Test fun `snap memilih titik terdekat dalam jangkauan`() {
        val p = project(listOf(clip("a", 4.0))).putMarker(ROOT, Marker("r", 2 * S, "Ketukan"))
        val points = p.snapPoints(ROOT, "")
        assertEquals(2 * S, snap(2 * S + 5, points, 10)); assertEquals(3 * S, snap(3 * S, points, 10))
    }

    @Test fun `marker menempel ke waktu, bukan ke klip`() {
        val p = project(listOf(clip("a", 4.0), clip("b", 4.0))).putMarker(ROOT, Marker("r", 5 * S, "Ketukan"))
        assertEquals(5 * S, p.delete(ROOT, setOf("a")).project.root.markers.single().time)
    }

    @Test fun `file pengganti lebih pendek memendekkan klip`() {
        val e = project(listOf(clip("a", 10.0))).relink("m", Media("x", MediaType.VIDEO, "baru.mp4", "contoh:2", duration = 6 * S))
        near(6.0, e.project.len("a")); assertTrue(e.note!!.contains("1 clip"))
    }

    @Test fun `memilih lagi file yang sama tidak dianggap lebih pendek`() {
        // 5,02 detik di proyek 30 fps menjadi 151 frame, sedikit lebih panjang dari filenya.
        val same = Media("x", MediaType.VIDEO, "sama.mp4", "contoh:2", duration = seconds(5.02))
        val e = project(listOf(clip("a", 1.0).copy(sourceOut = roundToFrame(same.duration, 30)))).relink("m", same)
        assertEquals(null, e.note); assertEquals(151, e.project.root.mainTrack[0].duration(30) / e.project.frame)
    }

    @Test fun `file pengganti yang bentuknya beda tidak gepeng`() {
        fun media(w: Int, h: Int) = Media("m", MediaType.VIDEO, "v.mp4", "contoh:$w", 60 * S, w, h)
        fun swap(from: Media, to: Media, l: Layer) = project(listOf(l)).copy(media = listOf(from)).relink("m", to).project.root.mainTrack[0]
        val tall = media(1080, 1920); val wide = media(1920, 1080); val l = clip("a", 4.0).copy(keyframes = listOf(Keyframe(Prop.HEIGHT, 0, 0.5f), Keyframe(Prop.X, 0, 0.3f)))
        val a = swap(tall, wide, l); near(1.0, a.width.toDouble()); near(0.3164, a.height.toDouble(), 0.001); near(0.1582, a.keyframes[0].value.toDouble(), 0.001); near(0.3, a.keyframes[1].value.toDouble(), 0.001)
        val b = swap(wide, tall, l); near(0.3164, b.width.toDouble(), 0.001); near(1.0, b.height.toDouble())
        assertEquals("Bentuknya sama", l, swap(wide, media(1280, 720), l))
    }

    @Test fun `layer terkunci menolak diubah`() {
        val p = project(listOf(clip("a", 4.0).copy(locked = true)))
        assertTrue(rejected { p.split(ROOT, "a", 2 * S) }.contains("locked"))
        assertTrue(rejected { p.delete(ROOT, setOf("a")) }.contains("locked"))
    }

    @Test fun `export butuh 1,2 kali perkiraan ukurannya`() {
        assertEquals(0, missingBytes(100_000_000, 120_000_000)); assertEquals(1, missingBytes(100_000_000, 119_999_999)); assertEquals(120_000_000, missingBytes(100_000_000, 0))
    }

    @Test fun `perkiraan ukuran export sama dengan tabel PRD`() {
        fun mb(e: ExportPreset) = e.estimatedBytes(project(listOf(clip("a", 60.0)))) / 1e6
        near(114.0, mb(ExportPreset.P1080_60), 0.5); near(76.0, mb(ExportPreset.P1080_30), 0.5)
        near(39.0, mb(ExportPreset.P720_30), 0.5); near(1.4, mb(ExportPreset.AUDIO), 0.05)
        assertEquals(720 to 1280, ExportPreset.P720_30.size(project(emptyList())))
        assertEquals("Fps tetap di 1080p, ikut proyek di ukuran kanvas", listOf(60, 30, 24), listOf(ExportPreset.P1080_60, ExportPreset.P1080_30, ExportPreset.CANVAS).map { it.fps(project(emptyList()).copy(fps = 24)) })
    }

    @Test fun `tepi kanan klip utama tidak menempel ke yang ikut bergeser`() {
        val p = project(listOf(clip("a", 5.0), clip("b", 5.0)), listOf(text("t", 6.0, 1.0), text("u", 1.0, 1.0)))
        assertEquals(setOf(0L, S, 2 * S), p.snapPoints(ROOT, "a").toSet())
        assertEquals("Layer bebas boleh menempel ke semuanya", setOf(0L, S, 2 * S, 5 * S, 10 * S), p.snapPoints(ROOT, "t").toSet())
        assertTrue("Tidak ikut klip, jadi diam di tempat", 6 * S in p.copy(layersFollowClips = false).snapPoints(ROOT, "a"))
    }

    @Test fun `split sumber mask ditolak dengan alasannya`() {
        val p = project(listOf(clip("a", 6.0)), listOf(text("t", 0.0, 6.0), clip("v", 6.0).copy(mask = Mask(MaskShape.LAYER, "t"))))
        assertTrue(rejected { p.split(ROOT, "t", 3 * S) }.contains("mask"))
        assertEquals("Layer yang memakai mask boleh dipotong", listOf("t", "t"), p.split(ROOT, "v", 3 * S).root.layers.mapNotNull { it.mask?.sourceLayerId })
    }

    @Test fun `transisi di klip terkunci atau layer bebas ditolak`() {
        val p = project(listOf(clip("a", 4.0).copy(locked = true), clip("b", 4.0)), listOf(text("t", 0.0, 1.0)))
        assertTrue(rejected { p.setTransition(ROOT, "a", TransitionType.SLIDE, S) }.contains("locked"))
        assertTrue(rejected { p.setTransition(ROOT, "t", TransitionType.SLIDE, S) }.contains("side by side"))
    }

    @Test fun `kecepatan dibatasi 10 sampai 400 persen`() {
        val p = project(listOf(clip("a", 4.0)))
        assertEquals(listOf(10, 400), listOf(1, 9000).map { p.setSpeed(ROOT, "a", it).root.mainTrack[0].speedPercent })
    }

    @Test fun `trim kiri layer bebas berhenti di detik 0`() {
        val l = project(listOf(clip("a", 6.0)), listOf(text("t", 1.0, 2.0))).trimStart(ROOT, "t", -3 * S).root.find("t")!!
        assertEquals(0L, l.start); assertEquals(3 * S, l.duration(30))
    }

    @Test fun `musik diam di tempat saat klip sebelumnya dipendekkan`() {
        val music = Layer("lagu", LayerType.AUDIO, "lagu", sourceOut = 2 * S, start = 5 * S, mediaId = "song")
        val p = project(listOf(clip("a", 4.0), clip("b", 4.0)), listOf(music, text("t", 5.0, 1.0)))
            .let { it.copy(media = it.media + Media("song", MediaType.AUDIO, "lagu.mp3", "contoh:2", 60 * S, hasAudio = true)) }.trimEnd(ROOT, "a", -S)
        near(5.0, p.at("lagu")); near(4.0, p.at("t"))
    }

    @Test fun `hanya file hilang yang dipakai yang menahan export`() {
        val lost = Media("lost", MediaType.VIDEO, "hilang.mp4", "x", 9 * S, missing = true)
        val base = project(listOf(clip("a", 3.0), clip("b", 3.0))).let { it.copy(media = it.media + lost) }
        assertEquals(0, base.missingMedia().size)
        val p = base.change(ROOT, "b") { it.copy(mediaId = "lost") }
        val (g, id) = p.group(ROOT, setOf("b"), "G")
        assertEquals(1, p.missingMedia().size); assertEquals("Di dalam composition juga dihitung", 1, g.missingMedia().size)
        assertEquals("Composition yang sudah dihapus tidak dihitung", 0, g.delete(ROOT, setOf(id)).project.missingMedia().size)
    }
}
