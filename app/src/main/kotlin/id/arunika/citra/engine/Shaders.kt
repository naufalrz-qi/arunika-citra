package id.arunika.citra.engine

/** Satu kotak per layer, langsung dari nomor titiknya. Koordinat kanvas dalam piksel, dengan y ke bawah. */
const val VERTEX = """#version 300 es
precision highp float;
uniform vec2 uCanvas;
uniform vec4 uBox;
uniform vec2 uTurn;
uniform float uPad;
uniform float uGrow;
uniform mat4 uTex;
out vec2 vUv;
out vec2 vLocal;
out vec2 vAt;
out vec2 vSpot;
void main() {
    vec2 c = vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1));
    // Gambar yang tepinya melebar karena motion blur butuh kotak yang lebih besar.
    c = (c - 0.5) * uGrow + 0.5;
    vAt = c;
    vec2 p = (c - 0.5) * (uBox.zw + 2.0 * uPad);
    vLocal = p / uBox.zw + 0.5;
    vUv = (uTex * vec4(c, 0.0, 1.0)).xy;
    p = vec2(p.x * uTurn.x - p.y * uTurn.y, p.x * uTurn.y + p.y * uTurn.x) + uBox.xy;
    vSpot = p / uCanvas;
    gl_Position = vec4(p.x / uCanvas.x * 2.0 - 1.0, 1.0 - p.y / uCanvas.y * 2.0, 0.0, 1.0);
}
"""

/**
 * Urutannya sama dengan Renderer: chroma key, warna, mask, lalu opacity. Fungsi shift() dan keyed() adalah salinan
 * Adjustment.shiftColor dan ChromaKey.keep di core. Mask nomor 4 dibaca dari lembar lain yang seukuran dengan lembar tujuan.
 *
 * Efek terbagi dua: bend() mengubah tempat gambarnya dibaca, dan look() mengubah warnanya sesudah semua pengaturan warna.
 * Ukuran polanya dihitung dari tinggi kanvas lewat uArea, supaya preview yang kecil terlihat sama dengan hasil export.
 */
fun layerShader(video: Boolean) = """#version 300 es
${if (video) "#extension GL_OES_EGL_image_external_essl3 : require" else ""}
precision highp float;
uniform ${if (video) "samplerExternalOES" else "sampler2D"} uImage;
uniform float uAlpha;
uniform float uBlack;
uniform vec2 uCanvas;
uniform vec4 uReveal;
uniform float uSoft;
uniform vec2 uSize;
uniform bool uKeyed;
uniform vec3 uKey;
uniform vec2 uKeyRange;
uniform sampler2D uStencil;
uniform int uMask;
uniform vec4 uMaskBox;
uniform vec2 uMaskTurn;
uniform float uFeather;
uniform bool uInvert;
uniform bool uAdjust;
uniform bool uShift;
uniform float uHue;
uniform vec3 uBands[8];
uniform mat3 uColor;
uniform vec3 uOffset;
uniform bool uFx;
uniform mat4 uTex;
uniform vec2 uArea;
uniform vec3 uClock;
uniform vec2 uZoomBlur;
uniform vec2 uSweep;
uniform float uSpin;
uniform bool uMirror;
uniform float uChroma;
uniform float uGlitch;
uniform float uFilm;
uniform float uVhs;
uniform float uPixel;
uniform float uGrain;
uniform float uVignette;
in vec2 vUv;
in vec2 vLocal;
in vec2 vAt;
in vec2 vSpot;
out vec4 result;

const float CENTER[9] = float[9](0.0, 30.0, 60.0, 120.0, 180.0, 240.0, 270.0, 300.0, 360.0);

vec3 shift(vec3 c) {
    float top = max(c.r, max(c.g, c.b));
    float low = min(c.r, min(c.g, c.b));
    float chroma = top - low;
    if (chroma < 0.001) return c;
    float sector = top == c.r ? (c.g - c.b) / chroma : (top == c.g ? (c.b - c.r) / chroma + 2.0 : (c.r - c.g) / chroma + 4.0);
    float hue = mod(sector * 60.0 + 360.0, 360.0);
    int i = 0;
    for (int k = 1; k < 8; k++) if (CENTER[k] <= hue) i = k;
    float t = clamp(((hue - CENTER[i]) / (CENTER[i + 1] - CENTER[i]) - 0.25) * 2.0, 0.0, 1.0);
    vec3 band = mix(uBands[i], uBands[(i + 1) % 8], t * t * (3.0 - 2.0 * t)) / 100.0;
    float light = (top + low) / 2.0;
    float h = mod(hue + uHue + band.x * 60.0 + 720.0, 360.0);
    float s = clamp(chroma / (1.0 - abs(2.0 * light - 1.0)) * (1.0 + band.y), 0.0, 1.0);
    float lift = band.z / 2.0 * min(1.0, chroma * 2.0);
    float l = light + (lift > 0.0 ? 1.0 - light : light) * lift;
    vec3 turn = mod(vec3(0.0, 8.0, 4.0) + h / 30.0, 12.0);
    return l - s * min(l, 1.0 - l) * max(vec3(-1.0), min(min(turn - 3.0, 9.0 - turn), vec3(1.0)));
}

float keyed(vec3 c) {
    vec3 gap = c - uKey;
    float y = dot(gap, vec3(0.2126, 0.7152, 0.0722));
    return smoothstep(uKeyRange.x, uKeyRange.y, length(vec2((gap.b - y) / 1.8556, (gap.r - y) / 1.5748)));
}

float mask() {
    if (uMask == 4) {
        float cover = texelFetch(uStencil, ivec2(gl_FragCoord.xy), 0).a;
        return uInvert ? 1.0 - cover : cover;
    }
    vec2 p = (vLocal - uMaskBox.xy) * uSize;
    p = vec2(p.x * uMaskTurn.x + p.y * uMaskTurn.y, p.y * uMaskTurn.x - p.x * uMaskTurn.y);
    vec2 r = max(uMaskBox.zw * uSize / 2.0, vec2(0.5));
    float d = p.y;
    if (uMask == 1) d = max(abs(p.x) - r.x, abs(p.y) - r.y);
    if (uMask == 2) d = (length(p / r) - 1.0) * min(r.x, r.y);
    float inside = 1.0 - smoothstep(-uFeather, uFeather, d);
    return uInvert ? 1.0 - inside : inside;
}

float reveal() {
    vec2 q = vSpot - 0.5;
    float s = uReveal.xy == vec2(0.0) ? length(q * uCanvas) / (0.5 * length(uCanvas)) : dot(q, uReveal.xy) + 0.5;
    float shown = 1.0 - smoothstep(-uSoft, uSoft, s - mix(-uSoft, 1.0 + uSoft, uReveal.z));
    return uReveal.w < 0.0 ? 1.0 - shown : shown;
}

float hash(vec2 p) {
    vec3 q = fract(p.xyx * 0.1031);
    q += dot(q, q.yzx + 33.33);
    return fract((q.x + q.y) * q.z);
}

vec4 pick(vec2 at) {
    if (uMirror) at = 1.0 - abs(1.0 - mod(at, 2.0));
    vec2 inside = step(vec2(0.0), at) * step(at, vec2(1.0));
    vec2 uv = (uTex * vec4(at, 0.0, 1.0)).xy;
    return ${if (video) "texture(uImage, uv)" else "textureGrad(uImage, uv, dFdx(vUv), dFdy(vUv))"} * inside.x * inside.y;
}

vec4 split(vec2 at, vec2 gap) {
    if (gap == vec2(0.0)) return pick(at);
    vec4 red = pick(at + gap);
    vec4 green = pick(at);
    vec4 blue = pick(at - gap);
    return vec4(red.r, green.g, blue.b, max(red.a, max(green.a, blue.a)));
}

vec4 bend() {
    vec2 at = vAt;
    vec2 gap = vec2(0.0);
    if (uFilm > 0.0) {
        float frame = floor(uClock.y * 12.0);
        at += (vec2(hash(vec2(frame, 1.0)), hash(vec2(frame, 2.0))) - 0.5) * 0.012 * uFilm;
    }
    if (uVhs > 0.0) {
        float line = floor(at.y * uArea.y * 240.0);
        float band = fract(at.y - uClock.z * 0.13);
        float tear = smoothstep(0.93, 0.97, band) * (1.0 - smoothstep(0.97, 1.0, band));
        float sway = sin(at.y * 9.0 + uClock.z * 2.3) * 0.004 + (hash(vec2(line, floor(uClock.z * 24.0))) - 0.5) * (0.004 + 0.09 * tear);
        at.x += sway * uVhs;
        gap.x += 0.006 * uVhs;
    }
    if (uGlitch > 0.0) {
        float beat = floor(uClock.x * 14.0);
        float calm = step(hash(vec2(beat, 5.0)), 0.3);
        float coarse = floor(at.y * uArea.y * (5.0 + 14.0 * hash(vec2(beat, 6.0))));
        float push = (hash(vec2(coarse, beat)) - 0.5) * step(1.0 - 0.65 * uGlitch, hash(vec2(beat, coarse + 40.0)));
        float power = uGlitch * (1.0 - 0.85 * calm);
        at.x += push * 0.5 * power;
        gap.x += (hash(vec2(beat, 7.0)) - 0.3) * 0.06 * power;
    }
    if (uPixel > 0.0) {
        vec2 cells = max(uArea / (0.004 + 0.06 * uPixel), vec2(1.0));
        at = (floor(at * cells) + 0.5) / cells;
    }
    if (uChroma > 0.0) {
        float reach = 0.07 * uChroma;
        gap += (at - 0.5) * reach + vec2(0.1 * reach, 0.0);
    }
    if (uZoomBlur.x == uZoomBlur.y && uSweep == vec2(0.0) && uSpin == 0.0) return split(at, gap);
    // Titik mulainya diacak per piksel, supaya sampelnya tidak terlihat sebagai bayangan berlapis.
    float offset = hash(gl_FragCoord.xy);
    vec4 sum = vec4(0.0);
    for (int i = 0; i < 16; i++) {
        float along = (float(i) + offset) / 16.0;
        vec2 spot = (at - 0.5) * mix(uZoomBlur.x, uZoomBlur.y, along);
        if (uSpin != 0.0) {
            float lean = (along - 0.5) * uSpin;
            vec2 flat2 = spot * uArea;
            spot = vec2(flat2.x * cos(lean) - flat2.y * sin(lean), flat2.x * sin(lean) + flat2.y * cos(lean)) / uArea;
        }
        sum += split(spot + 0.5 + uSweep * (along - 0.5), gap);
    }
    return sum / 16.0;
}

vec3 look(vec3 c) {
    vec2 q = vAt * uArea;
    vec2 dot2 = floor(q * 480.0);
    if (uVhs > 0.0) {
        float gray = dot(c, vec3(0.299, 0.587, 0.114));
        c = mix(c, vec3(gray), 0.25 * uVhs) * vec3(1.0 + 0.05 * uVhs, 1.0, 1.0 + 0.08 * uVhs);
        c *= 1.0 - 0.22 * uVhs * (0.5 + 0.5 * sin(q.y * 1508.0));
        c += (hash(dot2 + floor(uClock.z * 24.0) * 7.0) - 0.5) * 0.14 * uVhs;
        float roll = fract(vAt.y - uClock.z * 0.13);
        c += smoothstep(0.93, 0.98, roll) * step(0.75, hash(vec2(floor(q.x * 60.0), dot2.y + floor(uClock.z * 24.0)))) * 0.4 * uVhs;
    }
    if (uFilm > 0.0) {
        float frame = floor(uClock.y * 12.0);
        float luma = dot(c, vec3(0.299, 0.587, 0.114));
        c = mix(c, luma * vec3(1.0, 0.86, 0.64) + vec3(0.05, 0.03, 0.0), 0.85 * uFilm);
        c = mix(c, (c - 0.5) * 0.85 + 0.53, uFilm);
        c *= 1.0 + (hash(vec2(frame, 3.0)) - 0.6) * 0.22 * uFilm;
        for (int i = 0; i < 3; i++) {
            float live = step(0.45, hash(vec2(floor(frame / 3.0), float(i) + 11.0)));
            float at = hash(vec2(floor(frame / 5.0), float(i) + 21.0)) + 0.004 * hash(vec2(frame, float(i)));
            float broken = step(0.25, hash(vec2(floor(q.y * 14.0) + float(i) * 31.0, frame)));
            c += (1.0 - smoothstep(0.0004, 0.0016, abs(vAt.x - at) * uArea.x)) * live * broken * 0.4 * uFilm;
        }
        vec2 cell = floor(q * 5.0);
        vec2 speck = fract(q * 5.0) - vec2(hash(cell + frame), hash(cell + frame + 50.0)) * 0.6 - 0.2;
        float size = 0.01 + 0.05 * hash(cell + frame + 90.0);
        float dust = (1.0 - smoothstep(size * 0.6, size, length(speck * vec2(1.0, 1.0 + hash(cell + 3.0))))) * step(0.9, hash(cell + frame + 130.0));
        c = mix(c, vec3(step(0.5, hash(cell + frame + 170.0))), dust * 0.8 * uFilm);
    }
    float grain = max(uGrain, 0.6 * uFilm);
    if (grain > 0.0) c += (hash(dot2 + floor(uClock.y * 24.0) * 13.0) - 0.5) * 0.42 * grain * (1.0 - 0.5 * dot(c, vec3(0.333)));
    float dark = max(uVignette, 0.55 * uFilm);
    if (dark > 0.0) c *= 1.0 - dark * smoothstep(0.28, 0.78, length(vAt - 0.5));
    return clamp(c, 0.0, 1.0);
}

void main() {
    vec4 c = uFx ? bend() : texture(uImage, vUv);
    if (uKeyed && c.a > 0.0) c *= keyed(c.rgb / c.a);
    if (uAdjust && c.a > 0.0) {
        vec3 rgb = clamp(c.rgb / c.a, 0.0, 1.0);
        if (uShift) rgb = shift(rgb);
        c.rgb = clamp(uColor * rgb + uOffset, 0.0, 1.0) * c.a;
    }
    if (uFx && c.a > 0.0) c.rgb = look(c.rgb / c.a) * c.a;
    if (uMask > 0) c *= mask();
    if (uReveal.w != 0.0) c *= reveal();
    c.rgb = uBlack < 0.0 ? mix(c.rgb, vec3(c.a), -uBlack) : c.rgb * (1.0 - uBlack);
    result = c * uAlpha;
}
"""

/** Letak nomor frame di video uji, relatif terhadap ukuran video: kiri, atas, lebar, tinggi. */
val STRIP = floatArrayOf(0.04f, 0.93f, 0.92f, 0.04f)

/** 12 kotak untuk nomor frame, lalu satu kotak yang menyala tepat di awal setiap detik. */
const val STRIP_BITS = 12
const val STRIP_CELLS = STRIP_BITS + 1

/** Gambar video uji: warna dan bintik yang terus bergerak supaya berat seperti video sungguhan, ditambah nomor frame. */
val TEST_PATTERN = """#version 300 es
precision highp float;
uniform int uFrame;
in vec2 vUv;
in vec2 vLocal;
out vec4 result;
float noise(vec2 p) {
    return fract(sin(dot(p, vec2(12.9898, 78.233))) * 43758.5453);
}
void main() {
    float t = float(uFrame) / 30.0;
    vec2 p = vLocal * vec2(9.0, 16.0);
    vec3 c = 0.5 + 0.4 * cos(t * 0.7 + vLocal.xyx * 3.0 + vec3(0.0, 2.0, 4.0));
    c += (noise(floor(p * 10.0) + float(uFrame % 60)) - 0.5) * 0.2;
    if (length(p - vec2(4.5 + 3.0 * sin(t), 6.0 + 3.0 * cos(t * 0.8))) < 1.2) c = uFrame % 30 == 0 ? vec3(1.0) : vec3(1.0, 0.8, 0.4);
    vec2 s = (vLocal - vec2(${STRIP[0]}, ${STRIP[1]})) / vec2(${STRIP[2]}, ${STRIP[3]});
    if (s.x >= 0.0 && s.x < 1.0 && s.y >= 0.0 && s.y < 1.0) {
        int cell = int(s.x * float($STRIP_CELLS));
        bool on = cell < $STRIP_BITS ? ((uFrame >> cell) & 1) == 1 : uFrame % 30 == 0;
        c = vec3(on ? 1.0 : 0.0);
    }
    result = vec4(clamp(c, 0.0, 1.0), 1.0);
}
"""
