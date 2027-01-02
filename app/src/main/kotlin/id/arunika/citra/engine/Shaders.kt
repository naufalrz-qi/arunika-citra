package id.arunika.citra.engine

import id.arunika.citra.core.EffectType

/** Satu kotak per layer, langsung dari nomor titiknya. Koordinat kanvas dalam piksel, dengan y ke bawah. */
const val VERTEX = """#version 300 es
precision highp float;
uniform vec2 uCanvas;
uniform vec4 uBox;
uniform vec2 uTurn;
uniform mat3 uWarp;
uniform float uPad;
uniform float uGrow;
uniform mat4 uTex;
out vec2 vUv;
out vec2 vLocal;
out vec2 vAt;
void main() {
    vec2 c = vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1));
    // Gambar yang tepinya melebar karena motion blur butuh kotak yang lebih besar.
    c = (c - 0.5) * uGrow + 0.5;
    vAt = c;
    vec2 p = (c - 0.5) * (uBox.zw + 2.0 * uPad);
    vLocal = p / uBox.zw + 0.5;
    vUv = (uTex * vec4(c, 0.0, 1.0)).xy;
    // Miring 3D dan sudut yang digeser. Pembaginya diserahkan ke GPU, supaya isinya ikut mengecil dengan benar.
    vec3 q = uWarp * vec3(p, 1.0);
    p = vec2(q.x * uTurn.x - q.y * uTurn.y, q.x * uTurn.y + q.y * uTurn.x) + uBox.xy * q.z;
    gl_Position = vec4(p.x / uCanvas.x * 2.0 - q.z, q.z - p.y / uCanvas.y * 2.0, 0.0, q.z);
}
"""

/** Nomor setiap efek di uAmount dan uTime. */
private val NUMBERS = EffectType.entries.joinToString("\n") { "#define FX_${it.name} ${it.ordinal}" }

/**
 * Urutannya sama dengan Renderer: chroma key, warna, mask, lalu opacity. Fungsi shift() dan keyed() adalah salinan
 * Adjustment.shiftColor dan ChromaKey.keep di core. Mask nomor 4 dibaca dari lembar lain yang seukuran dengan lembar tujuan.
 *
 * Efek hanya ada di versi [fx], supaya layer biasa tetap ringan. bend() mengubah tempat gambarnya dibaca, near() melihat piksel di sekitarnya,
 * dan look() mengubah warnanya sesudah semua pengaturan warna. Ukuran polanya dihitung dari tinggi kanvas lewat uArea,
 * supaya preview yang kecil terlihat sama dengan hasil export.
 */
fun layerShader(video: Boolean, fx: Boolean = false) = """#version 300 es
${if (video) "#extension GL_OES_EGL_image_external_essl3 : require" else ""}
precision highp float;
uniform ${if (video) "samplerExternalOES" else "sampler2D"} uImage;
uniform float uAlpha;
uniform float uBlack;
uniform vec2 uCanvas;
uniform vec4 uReveal;
uniform ivec2 uShape;
uniform float uSoft;
uniform bool uEdge;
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
in vec2 vUv;
in vec2 vLocal;
in vec2 vAt;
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

float hash(vec2 p) {
    vec3 q = fract(p.xyx * 0.1031);
    q += dot(q, q.yzx + 33.33);
    return fract((q.x + q.y) * q.z);
}

/** Setiap bentuk punya urutan terbukanya sendiri: yang angkanya kecil terlihat lebih dulu. */
float reveal() {
    vec2 area = uShape.y == 1 ? uSize : uCanvas;
    vec2 q = uShape.y == 1 ? vLocal - 0.5 : vec2(gl_FragCoord.x / uCanvas.x, 1.0 - gl_FragCoord.y / uCanvas.y) - 0.5;
    float along = dot(q, uReveal.xy);
    vec2 cell = floor((q + 0.5) * area / area.y * 12.0);
    float s = along + 0.5;
    if (uShape.x == 1) s = length(q * area) / (0.5 * length(area));
    if (uShape.x == 2) s = (abs(q.x) * area.x + abs(q.y) * area.y) / (0.5 * (area.x + area.y));
    if (uShape.x == 3) s = abs(along) * 2.0;
    if (uShape.x == 4) s = fract((along + 0.5) * 7.999);
    if (uShape.x == 5) s = fract(atan(q.x * area.x, -q.y * area.y) / 6.2831853);
    if (uShape.x == 6) s = hash(floor((q + 0.5) * area / area.y * 360.0));
    if (uShape.x == 7) s = hash(cell + 3.0);
    float shown = 1.0 - smoothstep(-uSoft, uSoft, s - mix(-uSoft, 1.0 + uSoft, uReveal.z));
    return uReveal.w < 0.0 ? 1.0 - shown : shown;
}
${if (fx) effects(video) else ""}
void main() {
    vec4 c = ${if (fx) "bend()" else "texture(uImage, vUv)"};
    if (uKeyed && c.a > 0.0) c *= keyed(c.rgb / c.a);
    if (uAdjust && c.a > 0.0) {
        vec3 rgb = clamp(c.rgb / c.a, 0.0, 1.0);
        if (uShift) rgb = shift(rgb);
        c.rgb = clamp(uColor * rgb + uOffset, 0.0, 1.0) * c.a;
    }
    ${if (fx) "if (c.a > 0.0) c.rgb = look(c.rgb / c.a) * c.a;" else ""}
    if (uMask > 0) c *= mask();
    if (uReveal.w != 0.0) c *= reveal();
    if (uEdge) {
        // Tepi yang miring dihaluskan selebar satu piksel. Tepi yang lurus sudah pas dengan pikselnya.
        vec2 rim = min(vAt, 1.0 - vAt) / max(fwidth(vAt), vec2(1e-6));
        c *= clamp(min(rim.x, rim.y), 0.0, 1.0);
    }
    c.rgb = uBlack < 0.0 ? mix(c.rgb, vec3(c.a), -uBlack) : c.rgb * (1.0 - uBlack);
    result = c * uAlpha;
}
"""

private fun effects(video: Boolean) = """
$NUMBERS
uniform mat4 uTex;
uniform vec2 uArea;
uniform vec2 uTexel;
uniform float uAmount[${EffectType.entries.size}];
uniform float uTime[${EffectType.entries.size}];
uniform vec2 uZoomBlur;
uniform vec2 uSweep;
uniform float uSpin;
uniform bool uMirror;

const vec3 LUMA = vec3(0.299, 0.587, 0.114);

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

/** Blur, glow, sketch, dan Auto HD butuh piksel di sekitarnya. */
vec4 near(vec4 c, vec2 at) {
    float soft = uAmount[FX_BLUR];
    float glow = uAmount[FX_GLOW];
    if (soft > 0.0 || glow > 0.0) {
        float reach = soft > 0.0 ? 0.001 + 0.07 * soft * soft : 0.05;
        float turn = hash(gl_FragCoord.xy) * 6.2831853;
        vec4 sum = vec4(0.0);
        vec3 shine = vec3(0.0);
        for (int i = 0; i < 32; i++) {
            float far = sqrt((float(i) + 0.5) / 32.0);
            float angle = float(i) * 2.3999632 + turn;
            vec4 x = pick(at + vec2(cos(angle), sin(angle)) * far * reach / uArea);
            sum += x;
            shine += x.rgb * smoothstep(0.45, 0.95, dot(x.rgb, LUMA)) * (1.0 - far * 0.7);
        }
        if (soft > 0.0) c = sum / 32.0;
        shine *= glow / 11.0;
        c.rgb = c.a * (1.0 - (1.0 - min(c.rgb / max(c.a, 0.001), 1.0)) * (1.0 - min(shine, 1.0)));
    }
    if (uAmount[FX_SKETCH] > 0.0) {
        vec2 pen = 0.0016 / uArea;
        vec4 lit = vec4(dot(pick(at - pen).rgb, LUMA), dot(pick(at + vec2(pen.x, -pen.y)).rgb, LUMA), dot(pick(at + vec2(-pen.x, pen.y)).rgb, LUMA), dot(pick(at + pen).rgb, LUMA));
        float line = length(vec2(lit.x + lit.z - lit.y - lit.w, lit.x + lit.y - lit.z - lit.w));
        vec3 paper = vec3(0.97, 0.96, 0.93) * (0.8 + 0.2 * smoothstep(0.1, 0.5, dot(c.rgb, LUMA)));
        c.rgb = mix(c.rgb, paper * (1.0 - smoothstep(0.06, 0.4, line)) * c.a, uAmount[FX_SKETCH]);
    }
    if (uAmount[FX_HD] > 0.0) {
        vec3 clean = c.rgb, low = c.rgb, high = c.rgb, blur = c.rgb * 4.0, wide = vec3(0.0);
        float weight = 1.0;
        for (int k = 0; k < 9; k++) {
            if (k == 4) continue;
            vec2 way = vec2(float(k % 3) - 1.0, float(k / 3) - 1.0);
            vec3 side = pick(at + way * uTexel).rgb;
            vec3 gap = side - c.rgb;
            // Beda kecil dianggap bintik dan diratakan. Beda besar adalah garis tepi, jadi dibiarkan.
            float same = exp(-dot(gap, gap) * 260.0);
            clean += side * same; weight += same;
            blur += side * (way.x * way.y == 0.0 ? 2.0 : 1.0);
            low = min(low, side); high = max(high, side);
            wide += pick(at + way * uTexel * 5.0).rgb;
        }
        clean /= weight;
        // Ketajamannya dibatasi warna di sekitarnya, supaya tidak muncul garis terang di tepi.
        vec3 room = (high - low) * 0.18 + 0.004;
        vec3 sharp = clamp(clean + (clean - blur / 16.0) * 2.4, low - room, high + room);
        sharp += (clean - wide / 8.0) * 0.22;
        c.rgb = clamp(mix(c.rgb, sharp, uAmount[FX_HD]), 0.0, c.a);
    }
    return c;
}

vec4 bend() {
    vec2 at = vAt;
    vec2 gap = vec2(0.0);
    if (uAmount[FX_TILE] > 0.0) at = fract(at * (2.0 + floor(uAmount[FX_TILE] * 2.99)));
    if (uAmount[FX_MIRROR] > 0.0) at.x = 0.5 - abs(at.x - 0.5) + (uAmount[FX_MIRROR] - 0.5) * 0.5;
    if (uAmount[FX_KALEIDOSCOPE] > 0.0) {
        vec2 q = (at - 0.5) * uArea;
        float part = 6.2831853 / (4.0 + 2.0 * floor(uAmount[FX_KALEIDOSCOPE] * 3.99));
        float angle = abs(mod(atan(q.y, q.x) + part * 0.5, part) - part * 0.5);
        // Di kekuatan kecil polanya baru terbentuk, supaya transisinya tidak mulai mendadak.
        at = mix(at, vec2(cos(angle), sin(angle)) * length(q) / uArea + 0.5, min(uAmount[FX_KALEIDOSCOPE] * 4.0, 1.0));
    }
    float round2 = length((at - 0.5) * uArea) / (0.5 * length(uArea));
    if (uAmount[FX_FISHEYE] > 0.0) at = 0.5 + (at - 0.5) * (1.0 - 0.75 * uAmount[FX_FISHEYE] * (1.0 - smoothstep(0.0, 0.95, round2)));
    if (uAmount[FX_CRT] > 0.0) at = 0.5 + (at - 0.5) * (1.0 + 0.1 * uAmount[FX_CRT] * round2 * round2);
    if (uAmount[FX_SWIRL] > 0.0) {
        float whirl = uAmount[FX_SWIRL] * 5.0 * pow(1.0 - min(round2, 1.0), 2.0);
        vec2 arm = (at - 0.5) * uArea;
        at = vec2(arm.x * cos(whirl) - arm.y * sin(whirl), arm.x * sin(whirl) + arm.y * cos(whirl)) / uArea + 0.5;
    }
    if (uAmount[FX_WAVE] > 0.0) {
        float tide = uTime[FX_WAVE];
        at += uAmount[FX_WAVE] * vec2(sin(at.y * uArea.y * 16.0 + tide * 4.0) * 0.045, cos(at.x * uArea.x * 13.0 + tide * 3.0) * 0.02);
    }
    float film = uAmount[FX_FILM];
    if (film > 0.0) {
        float frame = floor(uTime[FX_FILM] * 12.0);
        at += (vec2(hash(vec2(frame, 1.0)), hash(vec2(frame, 2.0))) - 0.5) * 0.012 * film;
    }
    float vhs = uAmount[FX_VHS];
    if (vhs > 0.0) {
        float t = uTime[FX_VHS];
        float line = floor(at.y * uArea.y * 240.0);
        float band = fract(at.y - t * 0.13);
        float tear = smoothstep(0.93, 0.97, band) * (1.0 - smoothstep(0.97, 1.0, band));
        float sway = sin(at.y * 9.0 + t * 2.3) * 0.004 + (hash(vec2(line, floor(t * 24.0))) - 0.5) * (0.004 + 0.09 * tear);
        at.x += sway * vhs;
        gap.x += 0.006 * vhs;
    }
    float glitch = uAmount[FX_GLITCH];
    if (glitch > 0.0) {
        float beat = floor(uTime[FX_GLITCH] * 14.0);
        float calm = step(hash(vec2(beat, 5.0)), 0.3);
        float coarse = floor(at.y * uArea.y * (5.0 + 14.0 * hash(vec2(beat, 6.0))));
        float push = (hash(vec2(coarse, beat)) - 0.5) * step(1.0 - 0.65 * glitch, hash(vec2(beat, coarse + 40.0)));
        float power = glitch * (1.0 - 0.85 * calm);
        at.x += push * 0.5 * power;
        gap.x += (hash(vec2(beat, 7.0)) - 0.3) * 0.06 * power;
    }
    if (uAmount[FX_PIXELATE] > 0.0) {
        vec2 cells = max(uArea / (0.004 + 0.06 * uAmount[FX_PIXELATE]), vec2(1.0));
        at = (floor(at * cells) + 0.5) / cells;
    }
    if (uAmount[FX_CHROMATIC] > 0.0) {
        float reach = 0.07 * uAmount[FX_CHROMATIC];
        gap += (at - 0.5) * reach + vec2(0.1 * reach, 0.0);
    }
    if (uZoomBlur.x == uZoomBlur.y && uSweep == vec2(0.0) && uSpin == 0.0) return near(split(at, gap), at);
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
    return near(sum / 16.0, at);
}

vec3 look(vec3 c) {
    vec2 q = vAt * uArea;
    vec2 dot2 = floor(q * 480.0);
    if (uAmount[FX_POSTER] > 0.0) {
        float steps = mix(9.0, 2.5, uAmount[FX_POSTER]);
        c = floor(c * steps + 0.5) / steps;
    }
    if (uAmount[FX_HALFTONE] > 0.0) {
        vec2 grid = mat2(0.7071, -0.7071, 0.7071, 0.7071) * q * 85.0;
        float spot = sqrt(1.0 - dot(c, LUMA)) * 0.72;
        float ink = 1.0 - smoothstep(spot - 0.12, spot + 0.12, length(fract(grid) - 0.5));
        c = mix(c, mix(min(c * 1.5 + 0.18, 1.0), c * 0.35, ink), uAmount[FX_HALFTONE]);
    }
    if (uAmount[FX_NEGATIVE] > 0.0) c = mix(c, 1.0 - c, uAmount[FX_NEGATIVE]);
    float vhs = uAmount[FX_VHS];
    if (vhs > 0.0) {
        float t = uTime[FX_VHS];
        float gray = dot(c, LUMA);
        c = mix(c, vec3(gray), 0.25 * vhs) * vec3(1.0 + 0.05 * vhs, 1.0, 1.0 + 0.08 * vhs);
        c *= 1.0 - 0.22 * vhs * (0.5 + 0.5 * sin(q.y * 1508.0));
        c += (hash(dot2 + floor(t * 24.0) * 7.0) - 0.5) * 0.14 * vhs;
        float roll = fract(vAt.y - t * 0.13);
        c += smoothstep(0.93, 0.98, roll) * step(0.75, hash(vec2(floor(q.x * 60.0), dot2.y + floor(t * 24.0)))) * 0.4 * vhs;
    }
    float crt = uAmount[FX_CRT];
    if (crt > 0.0) {
        float beam = 0.5 + 0.5 * sin(q.y * 1131.0);
        vec3 dots = 0.75 + 0.25 * cos(q.x * 1131.0 + vec3(0.0, 2.094, 4.189));
        c *= mix(vec3(1.0), dots * (0.72 + 0.5 * beam) * 1.25, crt);
        c *= 1.0 + 0.1 * crt * smoothstep(0.85, 1.0, fract(vAt.y * 0.6 - uTime[FX_CRT] * 0.35));
        c *= 1.0 - 0.75 * crt * smoothstep(0.3, 0.75, length(vAt - 0.5));
    }
    float film = uAmount[FX_FILM];
    float clock = uTime[FX_FILM];
    if (film > 0.0) {
        float frame = floor(clock * 12.0);
        float luma = dot(c, LUMA);
        c = mix(c, luma * vec3(1.0, 0.86, 0.64) + vec3(0.05, 0.03, 0.0), 0.85 * film);
        c = mix(c, (c - 0.5) * 0.85 + 0.53, film);
        c *= 1.0 + (hash(vec2(frame, 3.0)) - 0.6) * 0.22 * film;
        for (int i = 0; i < 3; i++) {
            float live = step(0.45, hash(vec2(floor(frame / 3.0), float(i) + 11.0)));
            float at = hash(vec2(floor(frame / 5.0), float(i) + 21.0)) + 0.004 * hash(vec2(frame, float(i)));
            float broken = step(0.25, hash(vec2(floor(q.y * 14.0) + float(i) * 31.0, frame)));
            c += (1.0 - smoothstep(0.0004, 0.0016, abs(vAt.x - at) * uArea.x)) * live * broken * 0.4 * film;
        }
        vec2 cell = floor(q * 5.0);
        vec2 speck = fract(q * 5.0) - vec2(hash(cell + frame), hash(cell + frame + 50.0)) * 0.6 - 0.2;
        float size = 0.01 + 0.05 * hash(cell + frame + 90.0);
        float dust = (1.0 - smoothstep(size * 0.6, size, length(speck * vec2(1.0, 1.0 + hash(cell + 3.0))))) * step(0.9, hash(cell + frame + 130.0));
        c = mix(c, vec3(step(0.5, hash(cell + frame + 170.0))), dust * 0.8 * film);
    }
    float leak = uAmount[FX_LIGHT];
    if (leak > 0.0) {
        float drift = uTime[FX_LIGHT] * 0.6;
        float left = 1.0 - smoothstep(0.0, 0.75, length((vAt - vec2(0.05 + 0.25 * sin(drift), 0.25 + 0.35 * cos(drift * 0.7))) * vec2(1.0, 0.7)));
        float right = 1.0 - smoothstep(0.0, 0.65, length((vAt - vec2(0.95 + 0.2 * cos(drift * 0.8), 0.7 + 0.3 * sin(drift * 1.1))) * vec2(1.0, 0.7)));
        vec3 warm = left * vec3(1.0, 0.45, 0.12) + right * vec3(1.0, 0.2, 0.35);
        c = 1.0 - (1.0 - c) * (1.0 - min(warm * leak * 1.3, 1.0));
    }
    // Paling cepat tiga kilatan per detik di kecepatan tertinggi, karena yang lebih cepat bisa memicu kejang.
    if (uAmount[FX_FLASH] > 0.0) c = mix(c, vec3(1.0), uAmount[FX_FLASH] * pow(1.0 - fract(uTime[FX_FLASH]), 3.0));
    float grain = max(uAmount[FX_GRAIN], 0.6 * film);
    if (grain > 0.0) c += (hash(dot2 + floor(max(clock, uTime[FX_GRAIN]) * 24.0) * 13.0) - 0.5) * 0.42 * grain * (1.0 - 0.5 * dot(c, vec3(0.333)));
    float dark = max(uAmount[FX_VIGNETTE], 0.55 * film);
    if (dark > 0.0) c *= 1.0 - dark * smoothstep(0.28, 0.78, length(vAt - 0.5));
    return clamp(c, 0.0, 1.0);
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
