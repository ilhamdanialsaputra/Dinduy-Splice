precision highp float;
precision highp int;
uniform sampler2D uTex;
uniform vec4 uBounds;   // kotak kanvas dalam UV tekstur
uniform vec4 uClamp;    // bagian kanvas yang terlihat (batas cuplik)
uniform vec2 uRes;
uniform float uTime;
uniform float uP[12];
in vec2 vUv;
out vec4 oColor;
// uv = koordinat kanvas 0..1, y ke bawah. Semua ukuran dalam piksel kanvas supaya preview = export.
vec4 tex(vec2 p) { vec2 q = clamp(vec2(p.x, 1.0 - p.y), 0.0, 1.0); return texture(uTex, clamp(uBounds.xy + q * (uBounds.zw - uBounds.xy), uClamp.xy, uClamp.zw)); }
vec4 texT(vec2 p) { return (p.x < 0.0 || p.y < 0.0 || p.x > 1.0 || p.y > 1.0) ? vec4(0.0) : tex(p); }
vec4 texM(vec2 p) { return tex(abs(mod(p - 1.0, 2.0) - 1.0)); }
vec4 edgeTex(vec2 p, float m) { return m < 0.5 ? texM(p) : (m < 1.5 ? tex(p) : (m < 2.5 ? texT(p) : tex(fract(p)))); }
vec3 un(vec4 c) { return c.a > 0.0001 ? c.rgb / c.a : vec3(0.0); }
vec4 pm(vec3 c, float a) { return vec4(clamp(c, 0.0, 1.0) * a, a); }
float luma(vec3 c) { return dot(c, vec3(0.2126, 0.7152, 0.0722)); }
float hash11(float p) { p = fract(p * 0.1031); p *= p + 33.33; p *= p + p; return fract(p); }
float hash12(vec2 p) { vec3 p3 = fract(vec3(p.xyx) * 0.1031); p3 += dot(p3, p3.yzx + 33.33); return fract((p3.x + p3.y) * p3.z); }
vec2 hash22(vec2 p) { vec3 p3 = fract(vec3(p.xyx) * vec3(0.1031, 0.1030, 0.0973)); p3 += dot(p3, p3.yzx + 33.33); return fract((p3.xx + p3.yz) * p3.zy); }
float vnoise(vec2 p) { vec2 i = floor(p), f = fract(p); vec2 u = f * f * (3.0 - 2.0 * f);
    return mix(mix(hash12(i), hash12(i + vec2(1, 0)), u.x), mix(hash12(i + vec2(0, 1)), hash12(i + vec2(1, 1)), u.x), u.y); }
float fbm(vec2 p) { float s = 0.0, a = 0.5; for (int i = 0; i < 4; i++) { s += a * vnoise(p); p = p * 2.03 + 11.7; a *= 0.5; } return s; }
vec3 hsv(float h, float s, float v) { vec3 k = clamp(abs(fract(h + vec3(0.0, 2.0 / 3.0, 1.0 / 3.0)) * 6.0 - 3.0) - 1.0, 0.0, 1.0); return v * mix(vec3(1.0), k, s); }
mat2 rot(float a) { float c = cos(a), s = sin(a); return mat2(c, s, -s, c); }
vec2 asp() { return vec2(uRes.x / max(uRes.y, 1.0), 1.0); }
