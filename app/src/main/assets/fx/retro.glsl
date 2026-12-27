vec3 toYiq(vec3 c) { return vec3(dot(c, vec3(0.299, 0.587, 0.114)), dot(c, vec3(0.596, -0.274, -0.322)), dot(c, vec3(0.211, -0.523, 0.312))); }
vec3 toRgb(vec3 y) { return vec3(y.x + 0.956 * y.y + 0.621 * y.z, y.x - 0.272 * y.y - 0.647 * y.z, y.x - 1.106 * y.y + 1.703 * y.z); }
vec4 effect(vec2 uv) {
    vec4 src = tex(uv);
#if VARIANT == 1   // scanlines
    float y = (uv.y * uRes.y + uTime * P_speed * 40.0) / max(P_thick, 1.0);
    float s = 0.5 + 0.5 * cos(y * 3.14159);
    return vec4(src.rgb * (1.0 - P_amt * s), src.a);
#elif VARIANT == 2 // VHS
    float t = uTime * P_speed;
    float line = floor(uv.y * uRes.y / 2.0);
    float wob = (fbm(vec2(uv.y * 9.0, t * 6.0)) - 0.47) * P_wobble * 0.03 + (hash12(vec2(line, floor(t * 30.0))) - 0.5) * P_wobble * 0.004;
    float trackY = fract(t * 0.17);
    float tr = smoothstep(0.05, 0.0, abs(uv.y - trackY)) * P_track;
    float bottom = smoothstep(0.94, 1.0, uv.y) * P_track;
    vec2 q = uv + vec2(wob + (tr + bottom) * (hash12(vec2(line, t)) - 0.5) * 0.09, 0.0);
    float px = 1.0 / uRes.x;
    vec3 yy = toYiq(un(tex(q)));
    vec2 ch = vec2(0.0);
    for (int i = 0; i < 8; i++) ch += toYiq(un(tex(q - vec2(float(i) * P_bleed * 3.5 * px, 0.0)))).yz;
    ch /= 8.0;
    float soft = luma(un(tex(q + vec2(2.0 * px * P_bleed, 0.0))));
    vec3 c = toRgb(vec3(mix(yy.x, soft, 0.35), ch * P_sat));
    float n = hash12(floor(uv * uRes / 2.0) + floor(t * 30.0) * 17.0) - 0.5;
    c += n * P_noise * 0.35;
    float streak = step(0.985 - tr * 0.3, hash12(vec2(floor(uv.x * 28.0 - t * 40.0), line))) * step(0.5, hash12(vec2(line, floor(t * 24.0))));
    c = mix(c, vec3(1.0), streak * (tr + bottom + P_noise * 0.15));
    c *= 1.0 - 0.12 * P_wobble * (0.5 + 0.5 * cos(uv.y * uRes.y * 1.57));
    c = c * 0.92 + 0.045;
    return mix(src, pm(c, src.a), P_amt);
#elif VARIANT == 3 // film grain
    vec2 g = floor(uv * uRes / max(P_size, 0.5));
    float f = floor(uTime * 30.0 * P_speed);
    float n = hash12(g + f * 61.7) - 0.5;
    vec3 cn = vec3(n, hash12(g + f * 17.3 + 5.0) - 0.5, hash12(g + f * 29.9 + 9.0) - 0.5);
    vec3 c = un(src); float l = luma(c);
    c += mix(vec3(n), cn, P_color) * P_amt * 0.55 * (1.0 - P_shadow * smoothstep(0.3, 1.0, l));
    return pm(c, src.a);
#elif VARIANT == 4 // old film
    float f = floor(uTime * 16.0 * P_speed);
    vec2 q = uv + (vec2(hash11(f), hash11(f + 1.0)) - 0.5) * P_jitter * 0.008;
    vec4 s = tex(q); vec3 c = un(s); float l = luma(c);
    c = mix(c, vec3(l * 1.08, l * 0.93, l * 0.72), P_sepia);
    c *= 1.0 + (hash11(f + 7.0) - 0.5) * P_flicker * 0.5;
    for (int i = 0; i < 3; i++) {
        float x = hash11(f * 1.3 + float(i) * 9.1);
        float on = step(1.0 - P_scratch, hash11(f + float(i) * 3.7));
        c += on * smoothstep(1.6 / uRes.x, 0.0, abs(uv.x - x - sin(uv.y * 7.0 + x * 40.0) * 0.003)) * 0.55;
    }
    vec2 dg = uv * asp() * 9.0; vec2 id = floor(dg);
    vec2 h = hash22(id + f * 5.0);
    float spot = smoothstep(0.09 * h.x, 0.0, length(fract(dg) - h) - 0.02) * step(1.0 - P_dust * 0.25, hash12(id + f));
    c = mix(c, vec3(0.03), spot);
    c *= 1.0 - smoothstep(0.4, 0.95, length(uv - 0.5) * 1.2) * 0.6;
    c += (hash12(floor(uv * uRes / 1.5) + f * 31.0) - 0.5) * 0.14;
    return mix(src, pm(c, s.a), P_amt);
#elif VARIANT == 5 // TV static
    float f = floor(uTime * 30.0 * P_speed);
    float n = hash12(floor(uv * uRes / max(P_size, 1.0)) + f * 43.0);
    float band = 0.85 + 0.15 * sin((uv.y + uTime * 0.6) * 21.0);
    return mix(src, vec4(vec3(n * band), 1.0), P_amt);
#elif VARIANT == 6 // 8-bit dither
    float s = max(P_pixel, 1.0);
    vec2 g = floor(uv * uRes / s); vec4 c4 = tex((g + 0.5) * s / uRes);
    ivec2 b = ivec2(mod(g, 4.0));
    float m[16] = float[16](0.0, 8.0, 2.0, 10.0, 12.0, 4.0, 14.0, 6.0, 3.0, 11.0, 1.0, 9.0, 15.0, 7.0, 13.0, 5.0);
    float d = (m[b.y * 4 + b.x] + 0.5) / 16.0 - 0.5;
    float n = max(2.0, floor(P_levels));
    vec3 c = floor(un(c4) * (n - 1.0) + 0.5 + d) / (n - 1.0);
    return mix(src, pm(c, c4.a), P_amt);
#elif VARIANT == 7 // handheld LCD
    float s = max(P_pixel, 1.0);
    vec2 g = floor(uv * uRes / s); vec4 c4 = tex((g + 0.5) * s / uRes);
    float l = clamp((luma(un(c4)) - 0.5) * P_contrast + 0.5, 0.0, 1.0);
    float t = floor(l * 3.999);
    vec3 pal = t < 0.5 ? vec3(0.06, 0.22, 0.06) : t < 1.5 ? vec3(0.19, 0.38, 0.19) : t < 2.5 ? vec3(0.55, 0.67, 0.06) : vec3(0.61, 0.74, 0.06);
    vec2 cell = fract(uv * uRes / s);
    float grid = 1.0 - P_grid * 0.4 * step(0.85, max(cell.x, cell.y));
    return mix(src, pm(pal * grid, c4.a), P_amt);
#elif VARIANT == 8 // camcorder
    vec3 c = un(tex(uv + vec2(sin(uv.y * 300.0 + uTime * 20.0) * 0.0006, 0.0)));
    c = (c - 0.5) * 1.12 + 0.52; c *= vec3(1.02, 1.0, 1.06);
    float roll = smoothstep(0.08, 0.0, abs(fract(uv.y * 0.8 - uTime * 0.23) - 0.5));
    c += roll * 0.06;
    c += (hash12(floor(uv * uRes / 2.0) + floor(uTime * 30.0)) - 0.5) * P_noise * 0.25;
    vec2 e = abs(uv - 0.5); float frame = 0.0;
    float th = 3.0 / uRes.y;
    if (P_frame > 0.5) {
        bool cx = abs(e.x - 0.43) < th / asp().x && e.y > 0.36 && e.y < 0.43 + th;
        bool cy = abs(e.y - 0.43) < th && e.x > 0.36 && e.x < 0.43;
        frame = (cx || cy) ? 1.0 : 0.0;
        vec2 r = (uv - vec2(0.12, 0.11)) * asp();
        if (length(r) < 0.016 && fract(uTime) < 0.55) return vec4(1.0, 0.15, 0.1, 1.0);
    }
    c = mix(c, vec3(1.0), frame);
    return mix(src, pm(c, max(src.a, frame)), P_amt);
#endif
}
