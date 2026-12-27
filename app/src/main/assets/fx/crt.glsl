// Port dari crt-lottes (PUBLIC DOMAIN, Timothy Lottes) lewat libretro/glsl-shaders, disesuaikan untuk kanvas Dinduy.
vec2 gRes;
float ToLinear1(float c) { return (c <= 0.04045) ? c / 12.92 : pow((c + 0.055) / 1.055, 2.4); }
vec3 ToLinear(vec3 c) { return vec3(ToLinear1(c.r), ToLinear1(c.g), ToLinear1(c.b)); }
float ToSrgb1(float c) { return (c < 0.0031308) ? c * 12.92 : 1.055 * pow(c, 0.41666) - 0.055; }
vec3 ToSrgb(vec3 c) { return vec3(ToSrgb1(c.r), ToSrgb1(c.g), ToSrgb1(c.b)); }
vec3 Fetch(vec2 pos, vec2 off) { pos = (floor(pos * gRes + off) + 0.5) / gRes; return ToLinear(tex(pos).rgb); }
vec2 Dist(vec2 pos) { pos = pos * gRes; return -((pos - floor(pos)) - vec2(0.5)); }
float Gaus(float pos, float scale) { return exp2(scale * pow(abs(pos), 2.0)); }
vec3 Horz3(vec2 pos, float off) {
    vec3 b = Fetch(pos, vec2(-1.0, off)); vec3 c = Fetch(pos, vec2(0.0, off)); vec3 d = Fetch(pos, vec2(1.0, off));
    float dst = Dist(pos).x; float scale = -3.0;
    float wb = Gaus(dst - 1.0, scale), wc = Gaus(dst + 0.0, scale), wd = Gaus(dst + 1.0, scale);
    return (b * wb + c * wc + d * wd) / (wb + wc + wd);
}
vec3 Horz5(vec2 pos, float off) {
    vec3 a = Fetch(pos, vec2(-2.0, off)); vec3 b = Fetch(pos, vec2(-1.0, off)); vec3 c = Fetch(pos, vec2(0.0, off));
    vec3 d = Fetch(pos, vec2(1.0, off)); vec3 e = Fetch(pos, vec2(2.0, off));
    float dst = Dist(pos).x; float scale = -3.0;
    float wa = Gaus(dst - 2.0, scale), wb = Gaus(dst - 1.0, scale), wc = Gaus(dst + 0.0, scale), wd = Gaus(dst + 1.0, scale), we = Gaus(dst + 2.0, scale);
    return (a * wa + b * wb + c * wc + d * wd + e * we) / (wa + wb + wc + wd + we);
}
float Scan(vec2 pos, float off) { float dst = Dist(pos).y; return Gaus(dst + off, mix(-1.0, -14.0, P_scan)); }
vec3 Tri(vec2 pos) {
    vec3 a = Horz3(pos, -1.0), b = Horz5(pos, 0.0), c = Horz3(pos, 1.0);
    return a * Scan(pos, -1.0) + b * Scan(pos, 0.0) + c * Scan(pos, 1.0);
}
vec3 Mask(vec2 pos) {
    float dk = 1.0 - 0.5 * P_mask, lt = 1.0 + 0.5 * P_mask;
    vec3 m = vec3(dk);
    if (P_type < 0.5) return vec3(1.0);
    if (P_type > 1.5) pos.x += pos.y * 3.0;
    pos.x = fract(pos.x / 6.0);
    if (pos.x < 0.333) m.r = lt; else if (pos.x < 0.666) m.g = lt; else m.b = lt;
    return m;
}
vec4 effect(vec2 uv) {
    gRes = uRes / max(P_pixel, 1.0);
    vec2 pos = uv * 2.0 - 1.0;
    pos *= vec2(1.0 + (pos.y * pos.y) * P_curve * 0.125, 1.0 + (pos.x * pos.x) * P_curve * 0.166);
    pos = pos * 0.5 + 0.5;
    vec4 src = tex(uv);
    if (pos.x < 0.0 || pos.x > 1.0 || pos.y < 0.0 || pos.y > 1.0) return mix(src, vec4(0.0, 0.0, 0.0, src.a), P_amt);
    vec3 col = Tri(pos) * Mask(floor(uv * uRes / 1.0) + 0.5) * P_bright;
    col = ToSrgb(clamp(col, 0.0, 1.0));
    vec2 v = pos * (1.0 - pos.yx);
    col *= mix(1.0, pow(clamp(v.x * v.y * 18.0, 0.0, 1.0), 0.25), P_vig);
    float a = tex(pos).a;
    return mix(src, vec4(col * a, a), P_amt);
}
