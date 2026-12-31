package id.arunika.citra.engine

/** Satu kotak per layer, langsung dari nomor titiknya. Koordinat kanvas dalam piksel, dengan y ke bawah. */
const val VERTEX = """#version 300 es
precision highp float;
uniform vec2 uCanvas;
uniform vec4 uBox;
uniform vec2 uTurn;
uniform float uPad;
uniform mat4 uTex;
out vec2 vUv;
out vec2 vLocal;
void main() {
    vec2 c = vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1));
    vec2 p = (c - 0.5) * (uBox.zw + 2.0 * uPad);
    vLocal = p / uBox.zw + 0.5;
    vUv = (uTex * vec4(c, 0.0, 1.0)).xy;
    p = vec2(p.x * uTurn.x - p.y * uTurn.y, p.x * uTurn.y + p.y * uTurn.x) + uBox.xy;
    gl_Position = vec4(p.x / uCanvas.x * 2.0 - 1.0, 1.0 - p.y / uCanvas.y * 2.0, 0.0, 1.0);
}
"""

/**
 * Urutannya sama dengan Renderer: chroma key, warna, mask, lalu opacity. Fungsi shift() dan keyed() adalah salinan
 * Adjustment.shiftColor dan ChromaKey.keep di core. Mask nomor 4 dibaca dari lembar lain yang seukuran dengan lembar tujuan.
 */
fun layerShader(video: Boolean) = """#version 300 es
${if (video) "#extension GL_OES_EGL_image_external_essl3 : require" else ""}
precision highp float;
uniform ${if (video) "samplerExternalOES" else "sampler2D"} uImage;
uniform float uAlpha;
uniform float uBlack;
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

void main() {
    vec4 c = texture(uImage, vUv);
    if (uKeyed && c.a > 0.0) c *= keyed(c.rgb / c.a);
    if (uAdjust && c.a > 0.0) {
        vec3 rgb = clamp(c.rgb / c.a, 0.0, 1.0);
        if (uShift) rgb = shift(rgb);
        c.rgb = clamp(uColor * rgb + uOffset, 0.0, 1.0) * c.a;
    }
    if (uMask > 0) c *= mask();
    c.rgb *= 1.0 - uBlack;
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
