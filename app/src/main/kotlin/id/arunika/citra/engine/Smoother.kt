package id.arunika.citra.engine

import android.opengl.GLES30
import id.arunika.citra.core.Smooth

/** Sisi terpanjang gambar kecil tempat gerakannya dicari. */
private const val LOOK = 640
/** Sisi terpanjang frame yang disimpan untuk smooth motion. ponytail: video 4K jadi setajam 1080p selama smooth motion menyala. Naikkan kalau ekspor 4K sudah ada. */
private const val KEEP = 1920

/** Satu langkah mencari gerakan: dari gambar yang [level] kali diperkecil dua, sejauh [reach] langkah sebesar [step] piksel. */
class Search(val level: Int, val reach: Int, val step: Float)

/** Dari gambar terkecil ke yang terbesar. Gerakan yang jauh ditemukan lebih dulu, lalu dihaluskan. */
val SEARCHES = listOf(Search(5, 3, 1f), Search(4, 1, 1f), Search(4, 1, 1f), Search(3, 1, 1f), Search(2, 1, 1f), Search(1, 1, 1f), Search(1, 1, 1f), Search(0, 1, 1f), Search(0, 1, 0.5f), Search(0, 1, 0.25f))

/** Ukuran hasil pencarian. Yang paling halus tetap setengah gambarnya, supaya GPU HP masih sanggup. */
fun Search.grid(size: Int): Int = (size shr maxOf(level, 1)).coerceAtLeast(1)

/** Memenuhi seluruh lembar tujuan. */
const val WHOLE = """#version 300 es
out vec2 vUv;
void main() {
    vUv = vec2(gl_VertexID & 1, gl_VertexID >> 1);
    gl_Position = vec4(vUv * 2.0 - 1.0, 0.0, 1.0);
}
"""

/** Terang dan warna kedua frame dalam satu gambar kecil: merah dan biru untuk frame pertama, hijau dan alpha untuk frame kedua. */
const val PAIR = """#version 300 es
precision highp float;
uniform sampler2D uA;
uniform sampler2D uB;
uniform vec2 uTexel;
in vec2 vUv;
out vec4 result;

vec3 soft(sampler2D s) {
    vec2 o = uTexel * 0.25;
    return (texture(s, vUv - o).rgb + texture(s, vUv + o).rgb + texture(s, vUv + vec2(o.x, -o.y)).rgb + texture(s, vUv + vec2(-o.x, o.y)).rgb) / 4.0;
}

void main() {
    vec3 a = soft(uA);
    vec3 b = soft(uB);
    const vec3 LUMA = vec3(0.299, 0.587, 0.114);
    result = vec4(dot(a, LUMA), dot(b, LUMA), (a.r - a.b) * 0.5 + 0.5, (b.r - b.b) * 0.5 + 0.5);
}
"""

/** Arah gerak disimpan sebagai dua angka 16 bit, karena tidak semua GPU bisa menulis angka pecahan. */
private const val ARROWS = """
uniform sampler2D uFlow;

vec2 arrow(ivec2 cell) {
    vec4 c = texelFetch(uFlow, clamp(cell, ivec2(0), textureSize(uFlow, 0) - 1), 0) * 255.0;
    return (c.xy * 255.0 + c.zw) / 65025.0 - 0.5;
}

vec2 flow(vec2 at) {
    vec2 p = at * vec2(textureSize(uFlow, 0)) - 0.5;
    ivec2 cell = ivec2(floor(p));
    vec2 f = p - floor(p);
    return mix(mix(arrow(cell), arrow(cell + ivec2(1, 0)), f.x), mix(arrow(cell + ivec2(0, 1)), arrow(cell + ivec2(1, 1)), f.x), f.y);
}
"""

/**
 * Mencari ke mana isi gambarnya bergerak, dilihat dari tengah-tengah kedua frame: titik yang di frame pertama ada di setengah langkah sebelumnya
 * dan di frame kedua ada di setengah langkah sesudahnya. Dimulai dari hasil gambar yang lebih kecil dan hasil di sebelahnya.
 */
const val SEARCH = """#version 300 es
precision highp float;
uniform sampler2D uPair;
uniform float uLevel;
uniform vec2 uTexel;
uniform float uStep;
uniform int uReach;
uniform bool uFirst;
in vec2 vUv;
out vec4 result;
$ARROWS
const vec2 DOTS[13] = vec2[13](vec2(0.0), vec2(1.0, 0.0), vec2(-1.0, 0.0), vec2(0.0, 1.0), vec2(0.0, -1.0), vec2(2.0, 1.0), vec2(-2.0, -1.0), vec2(-1.0, 2.0), vec2(1.0, -2.0), vec2(2.0, -2.0), vec2(-2.0, 2.0), vec2(3.0, 3.0), vec2(-3.0, -3.0));

float gap(vec2 v) {
    float sum = 0.0;
    for (int k = 0; k < 13; k++) {
        vec2 at = vUv + DOTS[k] * 2.0 * uTexel;
        vec4 a = textureLod(uPair, at - v * 0.5, uLevel);
        vec4 b = textureLod(uPair, at + v * 0.5, uLevel);
        sum += abs(a.r - b.g) + 0.5 * abs(a.b - b.a);
    }
    return sum / 13.0;
}

void main() {
    vec2 start = uFirst ? vec2(0.0) : flow(vUv);
    vec2 best = start;
    float least = gap(start);
    // Langkah yang menjauh dari dugaan awal harus jelas lebih cocok. Tanpa itu, bagian polos bergerak ke mana-mana.
    float price = 0.03;
    if (!uFirst) {
        ivec2 cell = ivec2(vUv * vec2(textureSize(uFlow, 0)));
        for (int i = 0; i < 9; i++) {
            vec2 other = i == 4 ? vec2(0.0) : arrow(cell + ivec2(i % 3 - 1, i / 3 - 1));
            float cost = gap(other) + price * min(length((other - start) / uTexel), 3.0) / 3.0;
            if (cost < least) { least = cost; best = other; }
        }
    }
    vec2 middle = best;
    for (int y = -uReach; y <= uReach; y++) for (int x = -uReach; x <= uReach; x++) {
        if (x == 0 && y == 0) continue;
        vec2 next = middle + vec2(float(x), float(y)) * uStep * uTexel;
        float worth = gap(next) + price * 0.25 * length(vec2(float(x), float(y)));
        if (worth < least) { least = worth; best = next; }
    }
    vec2 n = clamp(best + 0.5, 0.0, 0.9999) * 255.0;
    result = vec4(floor(n), floor(fract(n) * 255.0 + 0.5)) / 255.0;
}
"""

/** Kalau isi kedua frame tetap sangat berbeda setelah digeser, di antaranya ada pergantian adegan. Dihitung sekali per sudut, bukan per piksel. */
const val BETWEEN_VERTEX = """#version 300 es
precision highp float;
uniform sampler2D uPair;
uniform bool uMoves;
out vec2 vUv;
flat out float vCut;
$ARROWS
void main() {
    vUv = vec2(gl_VertexID & 1, gl_VertexID >> 1);
    gl_Position = vec4(vUv * 2.0 - 1.0, 0.0, 1.0);
    float sum = 0.0;
    if (uMoves) for (int i = 0; i < 64; i++) {
        vec2 at = (vec2(float(i % 8), float(i / 8)) + 0.5) / 8.0;
        vec2 v = flow(at) * 0.5;
        sum += abs(textureLod(uPair, at - v, 2.0).r - textureLod(uPair, at + v, 2.0).g);
    }
    vCut = step(0.12, sum / 64.0);
}
"""

/** Gambar pada [uTime] di antara kedua frame: 0 berarti frame pertama dan 1 berarti frame kedua. */
const val BETWEEN = """#version 300 es
precision highp float;
uniform sampler2D uA;
uniform sampler2D uB;
uniform float uTime;
uniform bool uMoves;
in vec2 vUv;
flat in float vCut;
out vec4 result;
$ARROWS
void main() {
    if (!uMoves) {
        result = mix(texture(uA, vUv), texture(uB, vUv), uTime);
        return;
    }
    if (vCut > 0.5) {
        result = uTime < 0.5 ? texture(uA, vUv) : texture(uB, vUv);
        return;
    }
    // Arahnya dicatat di tengah-tengah kedua frame, jadi tempatnya dicari dulu di sana.
    vec2 v = flow(vUv);
    v = flow(vUv + (0.5 - uTime) * v);
    vec2 from = vUv - uTime * v;
    vec2 to = vUv + (1.0 - uTime) * v;
    vec4 a = texture(uA, from);
    vec4 b = texture(uB, to);
    // Yang berasal dari luar gambar tidak dipakai kalau frame satunya punya.
    vec2 inA = step(vec2(0.0), from) * step(from, vec2(1.0));
    vec2 inB = step(vec2(0.0), to) * step(to, vec2(1.0));
    float first = (1.0 - uTime) * (inA.x * inA.y + 0.001);
    float second = uTime * (inB.x * inB.y + 0.001);
    float share = second / (first + second);
    // Di tempat yang tidak cocok, misalnya latar yang baru terbuka, dipakai frame terdekat supaya tidak berbayang.
    vec3 off = abs(a.rgb - b.rgb);
    float bad = smoothstep(0.2, 0.5, max(off.r, max(off.g, off.b)));
    result = mix(a, b, mix(share, step(0.5, share), bad));
}
"""

/** Dua frame terdekat dari satu video, dan gambar terakhir yang dibuat di antaranya. */
class Frames(val width: Int, val height: Int) {
    val pages = listOf(Page(width, height), Page(width, height))
    val times = longArrayOf(NONE, NONE)
    /** Yang datang terakhir. Setelah pindah posisi, waktu saja tidak cukup untuk mengetahui mana yang masih berlaku. */
    var newest = 1
    val result = Page(width, height)
    /** Kedua frame dalam ukuran kecil, tempat gerakannya dicari. Setiap video punya sendiri, karena dipakai lagi selama pasangannya belum berganti. */
    val small = minOf(1f, LOOK.toFloat() / maxOf(width, height)).let { k -> Page((width * k).toInt().coerceAtLeast(2), (height * k).toInt().coerceAtLeast(2)) }
    /** Arah gerak untuk pasangan frame yang sekarang. */
    var flow: Page? = null

    fun release() { (pages + result + small + listOfNotNull(flow)).forEach(Page::release) }

    companion object { const val NONE = Long.MIN_VALUE }
}

/** Membuat gambar di antara dua frame video. Hanya dipakai dari thread GPU. */
class Smoother {
    private val copy = Program(VERTEX, layerShader(video = true))
    private val pair = lazy { Program(WHOLE, PAIR) }
    private val search = lazy { Program(WHOLE, SEARCH) }
    private val between = Program(BETWEEN_VERTEX, BETWEEN)

    fun frames(w: Int, h: Int): Frames = minOf(1f, KEEP.toFloat() / maxOf(w, h)).let { k -> Frames((w * k).toInt().coerceAtLeast(2), (h * k).toInt().coerceAtLeast(2)) }

    /** Menyimpan frame yang baru datang di [texture], menggantikan yang paling lama. */
    fun keep(f: Frames, texture: Int, matrix: FloatArray, us: Long) {
        val i = 1 - f.newest
        GLES30.glDisable(GLES30.GL_BLEND)
        f.pages[i].bind(); copy.whole(f.width, f.height, matrix)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0); GLES30.glBindTexture(VIDEO_TEXTURE, texture); GLES30.glUniform1i(copy["uImage"], 0)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        f.times[i] = us; f.newest = i
        f.flow?.release(); f.flow = null
    }

    /** Lembar berisi gambar pada [us]. Null kalau belum ada frame yang tersimpan. */
    fun mix(f: Frames, us: Long, mode: Smooth): Page? {
        val b = f.newest
        val a = 1 - b
        if (f.times[b] == Frames.NONE) return null
        if (f.times[a] == Frames.NONE || f.times[a] >= f.times[b] || us >= f.times[b]) return f.pages[b]
        if (us <= f.times[a]) return f.pages[a]
        val time = ((us - f.times[a]).toDouble() / (f.times[b] - f.times[a])).toFloat()
        // Waktu di filenya dibulatkan, jadi frame yang hampir tepat dipakai apa adanya dan tetap setajam aslinya.
        if (time < 0.02f) return f.pages[a]
        if (time > 0.98f) return f.pages[b]
        GLES30.glDisable(GLES30.GL_BLEND)
        val moves = mode == Smooth.FLOW
        if (moves && f.flow == null) f.flow = look(f, f.pages[a], f.pages[b])
        f.result.bind(); between.use()
        bind(between, "uA", 0, f.pages[a].texture); bind(between, "uB", 1, f.pages[b].texture)
        bind(between, "uFlow", 2, f.flow?.texture ?: 0); bind(between, "uPair", 3, if (moves) f.small.texture else 0)
        GLES30.glUniform1f(between["uTime"], time); GLES30.glUniform1i(between["uMoves"], if (moves) 1 else 0)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        return f.result
    }

    private fun look(f: Frames, a: Page, b: Page): Page {
        val small = f.small
        val p = pair.value
        small.bind(); p.use()
        bind(p, "uA", 0, a.texture); bind(p, "uB", 1, b.texture); GLES30.glUniform2f(p["uTexel"], 1f / small.width, 1f / small.height)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, small.texture)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR); GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        val s = search.value
        var last: Page? = null
        for (x in SEARCHES) {
            val page = Page(x.grid(small.width), x.grid(small.height))
            page.bind(); s.use()
            bind(s, "uPair", 0, small.texture); bind(s, "uFlow", 1, last?.texture ?: 0)
            GLES30.glUniform1f(s["uLevel"], x.level.toFloat()); GLES30.glUniform1f(s["uStep"], x.step); GLES30.glUniform1i(s["uReach"], x.reach); GLES30.glUniform1i(s["uFirst"], if (last == null) 1 else 0)
            GLES30.glUniform2f(s["uTexel"], (1 shl x.level).toFloat() / small.width, (1 shl x.level).toFloat() / small.height)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
            last?.release(); last = page
        }
        return last!!
    }

    private fun bind(p: Program, name: String, unit: Int, texture: Int) {
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture); GLES30.glUniform1i(p[name], unit)
    }

    fun release() {
        copy.release(); between.release()
        for (x in listOf(pair, search)) if (x.isInitialized()) x.value.release()
    }
}
