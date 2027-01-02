package id.arunika.citra.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.random.Random

/** Semua jenis layer, mask, kurva, transisi, dan setelan, dengan nilai yang berbeda dari nilai bawaannya. */
fun everything(id: String = "semua"): Project {
    fun layer(id: String, type: LayerType) = Layer(
        id, type, "Layer “$id”\n2", sourceOut = 9 * S + 7, sourceIn = S / 3, start = S, anchorClipId = "video", x = 0.1f, y = -0.7f, width = 1f / 3, height = 7.77f,
        scale = 1.23456789f, rotation = -359.99f, opacity = 1e-7f, volume = 1.9f, fadeIn = 11, fadeOut = 12, hidden = true, locked = true,
    )
    val keys = Prop.entries.flatMapIndexed { i, p ->
        listOf(Keyframe(p, i.toLong(), 0.1f * i, Curve.Hold), Keyframe(p, S, -0.3f, Curve.Bezier(0.1f, -1.7f, 0.9f, 2.4f)), Keyframe(p, 2 * S, 0f))
    }
    val looks = Adjustment(1.5f, -2.5f, 3.25f, -4f, 179.9f, ColorBand.entries.associateWith { BandShift(it.center / 3, -100f, 0.1f) }, Filter.CINEMA, 0.35f)
    val inner = Composition(
        "dalam", "Dalam", layers = MaskShape.entries.map { layer("mask$it", LayerType.IMAGE).copy(mediaId = "gambar", mask = Mask(it, "teks", 0.2f, true, 0.3f, 0.4f, 0.55f, 0.66f, 12f)) },
    )
    val root = Composition(
        "utama", "Utama",
        mainTrack = listOf(
            layer("video", LayerType.VIDEO).copy(mediaId = "video", speedPercent = 25, sceneMarks = true, lyricMarks = true, captionOf = "musik", chromaKey = ChromaKey(0xFF1C4ED8, 0.11f, 0.22f), adjustment = looks, tiltX = 12.5f, tiltY = -40f, corners = listOf(0.1f, 0f, -0.1f, 0.2f, 0f, 0f, 0.3f, -0.2f), smooth = Smooth.FLOW),
            layer("gambar", LayerType.IMAGE).copy(mediaId = "gambar", keyframes = keys),
            layer("isi", LayerType.COMPOSITION).copy(compositionId = "dalam", speedPercent = 400),
        ),
        layers = listOf(
            layer("musik", LayerType.AUDIO).copy(mediaId = "musik", row = "suara", beatStep = 4, beatShift = 3),
            layer("warna", LayerType.ADJUSTMENT).copy(adjustment = looks, effects = EffectType.entries.mapIndexed { i, e -> Effect(e, 0.1f * i, 0.25f) }),
            layer("garis", LayerType.LINE).copy(shape = ShapeStyle(ShapeKind.LINE, null, 0x00ABCDEF, 0.01f)),
        ) + ShapeKind.entries.map { layer("bentuk$it", LayerType.SHAPE).copy(shape = ShapeStyle(it, 0x80102030, 0xFF000001, 0.5f)) } +
            TextAlign.entries.map { layer("teks$it", LayerType.TEXT).copy(text = TextStyle("Halo \"dunia\" \\ 🎬\n", "f1", 0.07f, 0xCC112233, it, 0.01f, 0x00000000, true, true, true, 0.1f, 0.4f, 0f, 0xFF00FFFF, 0x80000000)) } +
            MotionType.entries.map { layer("animasi$it", LayerType.TEXT).copy(text = TextStyle("x"), animIn = Motion(it), animOut = Motion(it, 7, Curve.Bezier(0.3f, 0f, 1f, 1.2f), Direction.RIGHT)) },
        transitions = listOf(Transition("video", "gambar", TransitionType.CROSSFADE, S, curve = Curve.Bezier(0.2f, -0.4f, 0.7f, 1.3f)), Transition("gambar", "isi", TransitionType.FADE_BLACK, 1), Transition("x", "y", TransitionType.SLIDE, 2)) +
            TransitionType.entries.drop(3).map { Transition("x", "y", it, 3, 0.9f, 0.7f, direction = Direction.entries[it.ordinal % 4]) },
        markers = listOf(Marker("m1", 3 * S, "Ketukan 1"), Marker("m2", 4 * S, "", 0xFF9C86E0)),
    )
    return Project(
        id, "Semua jenis", 2520, 1080, 25, "utama", listOf(root, inner),
        listOf(
            Media("video", MediaType.VIDEO, "a.mp4", "content://a/1?x=%20", 3600 * S, 3840, 2160, true, missing = true, scenes = listOf(S, 90 * S + 7), lyrics = Lyrics(0, 9 * S, listOf(Heard(S, "\nHalo"), Heard(S + 9, " dunia")), listOf(LyricLine(S, 2 * S, "Halo, dunia")))),
            Media("gambar", MediaType.IMAGE, "b.png", "content://b"), Media("musik", MediaType.AUDIO, "c.mp3", "content://c", 45 * S, hasAudio = true, beats = listOf(S / 7, S, 2 * S + 1)),
        ),
        listOf(FontFile("f1", "Huruf", "fonts/ab")), layersFollowClips = false, createdAt = 1_798_675_200_000, updatedAt = 1_798_675_200_123,
    )
}

/** Isi yang sama tanpa hal yang baru ada di versi 6. */
private fun Project.asVersion5() = copy(compositions = compositions.map { c ->
    c.copy(layers = c.layers.filterNot { it.id.startsWith("animasi") }, transitions = c.transitions.filter { it.type <= TransitionType.ZOOM_BLUR }).mapLayers { l ->
        l.copy(
            tiltX = 0f, tiltY = 0f, corners = emptyList(), smooth = Smooth.OFF, keyframes = l.keyframes.filter { it.prop <= Prop.HUE }, effects = l.effects.filter { it.type <= EffectType.VIGNETTE },
            adjustment = l.adjustment.copy(filter = null, filterAmount = 1f), text = l.text?.copy(spacing = 0f, shadow = 0f, shadowShift = 0.3f, shadowColor = 0xFF000000, background = null),
        )
    }
})

/** Isi yang sama tanpa hal yang baru ada di versi 5. */
private fun Project.asVersion4() = asVersion5().run { copy(media = media.map { it.copy(lyrics = null) }, compositions = compositions.map { c -> c.mapLayers { it.copy(lyricMarks = false, captionOf = null) } }) }

/** Isi yang sama tanpa hal yang baru ada di versi 4. */
private fun Project.asVersion3() = asVersion4().run { copy(media = media.map { it.copy(scenes = null) }, compositions = compositions.map { c ->
    c.copy(transitions = c.transitions.filter { it.type <= TransitionType.FILM }.map { it.copy(curve = null, direction = Direction.LEFT) }).mapLayers { it.copy(sceneMarks = false) }
}) }

/** Isi yang sama tanpa hal yang baru ada di versi 3. */
private fun Project.asVersion2() = asVersion3().run { copy(media = media.map { it.copy(beats = null) }, compositions = compositions.map { c -> c.mapLayers { it.copy(beatStep = 0, beatShift = 0) } }) }

/** Isi yang sama tanpa hal yang baru ada di versi 2. */
private fun Project.asVersion1() = asVersion2().run { copy(compositions = compositions.map { c -> c.copy(transitions = c.transitions.take(3)).mapLayers { it.copy(row = "", effects = emptyList()) } }) }

class ProjectFilesTest {
    @get:Rule val temp = TemporaryFolder()
    private val files by lazy { ProjectFiles(temp.root) }
    private fun file(p: Project, name: String) = File(files.folder(p.id), name)
    private fun main(p: Project) = file(p, "project.json")
    private fun backup(p: Project) = file(p, "project.backup.json")
    private fun ready(id: String) = files.open(id) as Opened.Ready

    @Test fun `proyek berisi semua jenis layer dibuka lagi sama persis`() {
        val p = everything()
        files.save(p)
        assertEquals(Opened.Ready(p, fromBackup = false), ProjectFiles(temp.root).open(p.id))
        assertEquals("Tidak ada file sementara yang tertinggal", listOf("project.json"), files.folder(p.id).list()!!.toList())
        // Test ini hanya berarti kalau setiap jenis benar-benar ada di dalamnya.
        val all = p.compositions.flatMap { it.all }
        assertEquals(LayerType.entries.toSet(), all.map { it.type }.toSet())
        assertEquals(MaskShape.entries.toSet(), all.mapNotNull { it.mask?.shape }.toSet())
        assertEquals(Prop.entries.toSet(), all.flatMap { it.keyframes }.map { it.prop }.toSet())
        assertEquals(TransitionType.entries.toSet(), p.root.transitions.map { it.type }.toSet())
        assertEquals(EffectType.entries.toSet(), all.flatMap { it.effects }.map { it.type }.toSet())
        assertEquals(MotionType.entries.toSet(), all.mapNotNull { it.animIn?.type }.toSet())
    }

    @Test fun `hanya izin file yang tidak dipakai proyek mana pun yang dilepas`() {
        fun project(id: String, vararg uris: String) = Opened.Ready(everything(id).copy(media = uris.map { Media(it, MediaType.VIDEO, it, it) }), fromBackup = false)
        val held = listOf("a", "b", "c", "d"); val all = listOf(project("1", "a", "b"), project("2", "b", "x"))
        assertEquals(listOf("c", "d"), unusedUris(held, all)); assertEquals("Semua proyek sudah dihapus", held, unusedUris(held, emptyList()))
        // Isi proyek yang tidak terbaca tidak diketahui, jadi bisa saja memakai "c".
        assertEquals(emptyList<String>(), unusedUris(held, all + Opened.Damaged("3", Exception()))); assertEquals(emptyList<String>(), unusedUris(held, all + Opened.Newer("4", null)))
    }

    @Test fun `folder proyek yang gagal dibaca tidak dianggap kosong`() {
        assertEquals("Belum pernah membuat proyek", emptyList<Opened>(), ProjectFiles(File(temp.root, "belum ada")).all())
        try { ProjectFiles(temp.newFile("bukan folder")).all(); fail("Seharusnya gagal") } catch (e: java.io.IOException) { assertTrue(e.message!!.contains("bukan folder")) }
    }

    private fun saved(name: String) = checkNotNull(javaClass.getResource("/$name")) { "$name tidak ada" }.readText()

    /** File ini mewakili proyek yang sudah tersimpan di HP. Kalau test ini gagal, proyek lama tidak bisa dibuka lagi. */
    @Test fun `file versi 1 yang sudah tersimpan tetap terbaca`() {
        val p = decodeProject(saved("project-v1.json"))
        assertEquals(everything().asVersion1(), p); assertEquals("Disimpan lagi sebagai versi sekarang", SCHEMA_VERSION, p.schemaVersion)
    }

    @Test fun `file versi 2 yang sudah tersimpan tetap terbaca`() {
        assertEquals(everything().asVersion2(), decodeProject(saved("project-v2.json")))
    }

    @Test fun `file versi 3 yang sudah tersimpan tetap terbaca`() {
        assertEquals(everything().asVersion3(), decodeProject(saved("project-v3.json")))
    }

    @Test fun `file versi 4 yang sudah tersimpan tetap terbaca`() {
        assertEquals(everything().asVersion4(), decodeProject(saved("project-v4.json")))
    }

    @Test fun `file versi 5 yang sudah tersimpan tetap terbaca`() {
        assertEquals(everything().asVersion5(), decodeProject(saved("project-v5.json")))
    }

    @Test fun `file versi 6 yang sudah tersimpan tetap terbaca`() {
        val text = saved("project-v6.json")
        assertEquals(everything(), decodeProject(text))
        assertEquals("Yang ditulis juga tidak berubah", text.trim(), encodeProject(everything()))
    }

    @Test fun `bentuknya mengikuti contoh di PRD`() {
        val p = project(listOf(clip("k1", 6.0).copy(speedPercent = 200)), listOf(text("t1", 0.0, 2.0).copy(keyframes = listOf(Keyframe(Prop.OPACITY, 0, 0f), Keyframe(Prop.OPACITY, S, 1f, Curve.Hold)))))
            .copy(createdAt = 1_798_614_000_000).putMarker(ROOT, Marker("r1", 1_058_400_000, "Ketukan 1"))
        val json = encodeProject(p)
        for (part in listOf(
            """"schemaVersion":$SCHEMA_VERSION""", """"createdAt":"2026-12-30T07:00:00Z"""", """"rootCompositionId":"root"""", """"mainTrack":[{"id":"k1","type":"video"""", """"speedPercent":200""",
            """{"property":"opacity","time":0,"value":0.0,"curve":[0.0,0.0,1.0,1.0]}""", """"curve":"hold"""", """{"id":"r1","time":1058400000,"name":"Ketukan 1","color":"#FF5252"}""",
        )) assertTrue("$part tidak ada di $json", part in json)
    }

    @Test fun `versi sebelumnya menjadi cadangan`() {
        val p = everything()
        files.save(p); assertFalse(backup(p).exists())
        files.save(p.copy(name = "Kedua")); files.save(p.copy(name = "Ketiga"))
        assertEquals("Ketiga", ready(p.id).project.name); assertEquals("Kedua", decodeProject(backup(p).readText()).name)
    }

    @Test fun `file yang terpotong di mana pun memakai cadangan`() {
        val old = everything().copy(updatedAt = 1000)
        files.save(old); files.save(old.copy(name = "Baru", updatedAt = 2000))
        val whole = main(old).readBytes()
        for (length in listOf(0, 1, whole.size / 4, whole.size / 2, whole.size - 1)) {
            main(old).writeBytes(whole.copyOf(length))
            assertEquals("Terpotong di $length", Opened.Ready(old, fromBackup = true), files.open(old.id))
        }
        main(old).writeBytes(ByteArray(whole.size)); assertTrue("Berisi nol", ready(old.id).fromBackup)
        main(old).delete(); assertTrue("Tidak ada", ready(old.id).fromBackup)
    }

    @Test fun `file rusak tidak menimpa cadangan yang baik`() {
        val old = everything()
        files.save(old); files.save(old.copy(name = "Baru"))
        main(old).writeText("{\"schemaVersion\":1,")
        files.save(old.copy(name = "Setelah pulih"))
        assertEquals("Setelah pulih", ready(old.id).project.name); assertEquals(old, decodeProject(backup(old).readText()))
    }

    @Test fun `file utama dan cadangan yang sama-sama rusak dilaporkan, bukan crash`() {
        val p = everything(); files.save(p); files.save(p.copy(name = "Baru"))
        main(p).writeText("bukan json"); backup(p).writeText("[]")
        assertEquals(p.id, (files.open(p.id) as Opened.Damaged).id)
    }

    @Test fun `json yang benar tetapi isinya tidak bisa dibuka dianggap rusak`() {
        val p = everything()
        fun broken(what: String, change: (Project) -> Project) = try { decodeProject(encodeProject(change(p))); fail("$what lolos") } catch (_: IllegalArgumentException) {}
        broken("Fps") { it.copy(fps = 0) }; broken("Ukuran") { it.copy(width = 0) }; broken("Timeline utama") { it.copy(rootCompositionId = "x") }
        broken("Kecepatan") { it.copy(compositions = it.compositions.map { c -> c.mapLayers { l -> l.copy(speedPercent = 0) } }) }
        broken("Composition hilang") { it.copy(compositions = it.compositions.take(1)) }
        broken("Composition berisi dirinya sendiri") { it.copy(compositions = it.compositions.map { c -> c.mapLayers { l -> l.copy(compositionId = "utama") } }) }
        for (text in listOf("", "null", "[]", "{}", "{\"schemaVersion\":\"x\"}", encodeProject(p).replace("#1C4ED8", "#12"), encodeProject(p).replace("\"hold\"", "\"tahan\""), encodeProject(p).replace("2026-12-31T00:00:00Z", "kemarin"))) {
            try { decodeProject(text); fail("Lolos: ${text.take(60)}") } catch (_: IllegalArgumentException) {}
        }
    }

    @Test fun `versi yang lebih baru ditolak tanpa menyentuh filenya`() {
        val p = everything(); files.save(p); files.save(p)
        main(p).writeText("""{"schemaVersion":${SCHEMA_VERSION + 1},"name":"Dari masa depan","isi":{"baru":true}}""")
        fun state() = files.folder(p.id).listFiles()!!.associate { it.name to (it.readText() to it.lastModified()) }
        val before = state()
        assertEquals(Opened.Newer(p.id, "Dari masa depan"), files.open(p.id))
        assertEquals(listOf(Opened.Newer(p.id, "Dari masa depan")), files.all())
        try { files.save(p); fail("Tidak boleh ditimpa") } catch (_: NewerFormat) {}
        assertEquals(before, state())
    }

    @Test fun `gagal menulis tidak mengubah yang sudah tersimpan`() {
        val p = everything(); files.save(p)
        // Folder dengan nama file sementara membuat penulisan gagal, seperti saat penyimpanan penuh.
        val blocked = File(main(p).path + ".tmp").apply { mkdirs() }.also { File(it, "isi").writeText("") }
        try { files.save(p.copy(name = "Baru")); fail("Seharusnya gagal") } catch (_: java.io.IOException) {}
        assertEquals(Opened.Ready(p, fromBackup = false), files.open(p.id))
        blocked.deleteRecursively(); File(main(p).path + ".tmp").writeText("{\"sisa")
        files.save(p.copy(name = "Baru")); assertEquals("Baru", ready(p.id).project.name)
    }

    /** Proses lain menyimpan terus-menerus lalu dimatikan paksa di saat acak, seperti aplikasi yang ditutup paksa. */
    @Test fun `dimatikan paksa saat menulis tidak pernah merusak proyek`() {
        val java = File(System.getProperty("java.home"), "bin/java").path
        var last = 0
        repeat(12) { round ->
            val process = ProcessBuilder(java, "-cp", System.getProperty("java.class.path"), "id.arunika.citra.core.SaveForeverKt", temp.root.path, "$last").redirectErrorStream(true).start()
            assertEquals("mulai", process.inputStream.bufferedReader().readLine())
            Thread.sleep(Random.nextLong(5, 120))
            process.destroyForcibly().waitFor()
            val open = files.open("semua") as Opened.Ready
            assertFalse("Putaran $round memakai cadangan", open.fromBackup)
            val n = open.project.name.toInt(); assertTrue("Putaran $round: $n setelah $last", n > last); last = n
            backup(open.project).takeIf { it.exists() }?.let { assertTrue(decodeProject(it.readText()).name.toInt() in n - 1..n) }
        }
        println("Tersimpan $last kali, dimatikan 12 kali")
    }

    @Test fun `dua puluh proyek besar terbaca di bawah 2 detik`() {
        val clips = (1..50).map { clip("k$it", 6.0).copy(keyframes = (0..9).map { t -> Keyframe(Prop.X, t * S / 2, t / 10f) }) }
        repeat(20) { files.save(project(clips, (1..20).map { text("t$it", it.toDouble(), 3.0) }).copy(id = "p$it")) }
        val size = main(ready("p0").project).length() / 1024
        val from = System.nanoTime(); val all = ProjectFiles(temp.root).all(); val ms = (System.nanoTime() - from) / 1_000_000
        println("20 proyek @ $size KB terbaca dalam $ms ms")
        assertEquals(20, all.count { it is Opened.Ready }); assertTrue("$ms ms", ms < 2000)
    }

    @Test fun `duplikat membawa fontnya dan hapus tidak menyisakan apa pun`() {
        val (path, font) = files.newFont("semua"); font.writeText("isi font")
        val p = everything().copy(fonts = listOf(FontFile("f1", "Huruf", path))); files.save(p)
        files.duplicate(p.id, p.copy(id = "salinan", name = "Salinan")); files.delete(p.id)
        assertFalse(files.folder(p.id).exists()); assertNull(files.open(p.id))
        assertEquals("Salinan", ready("salinan").project.name); assertEquals("isi font", File(files.folder("salinan"), path).readText())
    }

    @Test fun `folder tanpa proyek diabaikan`() {
        File(temp.root, "kosong").mkdirs(); files.newFont("baru").second.writeText("x")
        assertEquals(emptyList<Opened>(), files.all()); assertEquals(emptyList<Opened>(), ProjectFiles(File(temp.root, "belum ada")).all())
    }
}
